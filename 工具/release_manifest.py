"""Validate a working tree, or export a release manifest for an immutable Git commit."""
from __future__ import annotations

import argparse
import hashlib
import io
import json
from pathlib import Path
import re
import subprocess
import sys
import tomllib
from urllib.parse import quote, unquote
from zipfile import BadZipFile, ZipFile


ROOT = Path(__file__).resolve().parents[1]
PREFIX = "https://github.com/sswer154/mirage-cs2-datapack/raw/"
PACK = "数据包/cs2_bomb_datapack"
RESOURCES = "资源包/cs2_bomb_resourcepack.zip"
RESOURCE_PACKS = [
    ("cs2_bomb_resourcepack", RESOURCES),
    ("icebreaker_voice_pack", "资源包/Icebreaker-Voice-Pack.zip"),
]
META = "src/main/resources/META-INF/neoforge.mods.toml"
# Project -> (mod ID, distribution, artifact prefix). Read versions from the target tree.
MODULES = {
    "cs2ai": ("cs2ai", "SC", "cs2ai"),
    "cs2fairplay": ("cs2fairplay", "SC", "cs2fairplay"),
    "cs2pve": ("cs2pve", "SC", "cs2pve"),
    "cs2server": ("cs2server", "S", "cs2server"),
    "cs2footsteps": ("cs2footsteps", "C", "cs2footsteps"),
}
LEGACY_MODULES = {
    "cs2ai": ("cs2ai", "SC", "cs2ai"),
    "cs2fairplay": ("cs2fairplay", "SC", "cs2fairplay"),
    "cs2coopmodels": ("cs2coopmodels", "SC", "cs2coopmodels"),
    "cs2scorchwing": ("cs2scorchwing", "SC", "cs2scorchwing"),
    "cs2-team-radar": ("nearbyradar", "SC", "cs2-team-radar-1.21.1-neoforge"),
    "cs2shop": ("cs2shop", "S", "cs2shop"),
    "cs2grenade": ("cs2grenade", "S", "cs2grenade"),
    "cs2taczcompat": ("cs2taczcompat", "S", "cs2taczcompat"),
    "cs2footsteps": ("cs2footsteps", "C", "cs2footsteps"),
}
# The README still pins the pre-Rainport release, before the second resource pack.
PRE_RAINPORT = "ef7b04f03d771dd681ab566bd570f896ed8865c5"
BUNDLES = {
    "cs2pve": ({"cs2coopmodels", "cs2scorchwing"}, {"cs2coopmodels.mixins.json"}),
    "cs2server": ({"cs2shop", "cs2grenade", "cs2taczcompat"},
                  {"cs2shop.mixins.json", "cs2grenade.mixins.json", "cs2taczcompat.mixins.json"}),
}
SIDES = {"S": "服务端", "C": "客户端"}


def require(ok, message):
    if not ok:
        raise ValueError(message)


def git(*args):
    return subprocess.check_output(["git", "-C", str(ROOT), *args])


def commit_files(ref):
    # No checkout, no filters and no network. The working tree may contain a newer release.
    sha = git("rev-parse", "--verify", "--end-of-options", ref + "^{commit}").decode().strip()
    archive = git("archive", "--format=zip", "-0", sha, "源码", "模组/mods", "数据包", "资源包", "README.md")
    with ZipFile(io.BytesIO(archive)) as z:
        return sha, {p: z.read(p) for p in z.namelist() if not p.endswith("/")}


def local_files():
    paths = [ROOT / "README.md", *(ROOT / rp for _, rp in RESOURCE_PACKS), ROOT / (PACK + ".zip")]
    for project in MODULES:
        paths.extend(ROOT / "源码" / project / rel for rel in ("build.gradle", META))
    paths.extend((ROOT / PACK).rglob("*"))
    paths.extend((ROOT / "模组/mods").rglob("*.jar"))
    return {p.relative_to(ROOT).as_posix(): p.read_bytes() for p in paths if p.is_file()}


def metadata(content, project, key, version, bundled):
    data = tomllib.loads(content.decode("utf-8-sig"))
    ids = [(m["modId"], m["version"]) for m in data["mods"]]
    configs = [m["config"] for m in data.get("mixins", [])]
    children, required = BUNDLES.get(project, (set(), {key + ".mixins.json"}))
    require(len(ids) == len(children) + 1 and {k for k, _ in ids} == children | {key}
            and dict(ids)[key] == version and all(isinstance(v, str) and v.strip() for _, v in ids),
            f"{project} 的子模组、modId 或版本错误")
    if bundled:
        require(len(configs) == len(required) and set(configs) == required, f"{project} 缺失或重复 Mixin 注册")
    return sorted(ids), sorted(configs)


def validate(files, sha=None):
    rows = []
    modules = MODULES
    packs = RESOURCE_PACKS
    if sha and "源码/cs2shop/build.gradle" in files and "源码/cs2pve/build.gradle" not in files:
        modules = LEGACY_MODULES.copy()
        if sha == PRE_RAINPORT:
            del modules["cs2scorchwing"]
            packs = packs[:1]
    bundled = modules is MODULES

    def record(path, side, key, version=None):
        require(path in files, f"缺少 {path}")
        blob = files[path]
        row = dict(path=path, side=SIDES[side], id=key, version=version,
                   size=len(blob), sha256=hashlib.sha256(blob).hexdigest())
        if sha:
            row["url"] = PREFIX + sha + "/" + quote(path)
        rows.append(row)
        return ZipFile(io.BytesIO(blob))

    for project, (key, sides, base) in modules.items():
        src = f"源码/{project}/"
        matches = re.findall(r"""(?m)^version\s*=\s*['"]([^'"]+)['"]""",
                             files[src + "build.gradle"].decode("utf-8-sig"))
        require(len(matches) == 1, f"{project} 的构建版本无法识别")
        version = matches[0]
        expected_meta = metadata(files[src + META], project, key, version, bundled)
        hashes = set()
        for side in sides:
            path = f"模组/mods/{SIDES[side]}模组/{base}-{version}.jar"
            with record(path, side, key, version) as jar:
                require(jar.testzip() is None, f"{path} 损坏")
                actual = metadata(jar.read("META-INF/neoforge.mods.toml"), project, key, version, bundled)
                require(actual == expected_meta, f"{path} 的模组或 Mixin 与源码不符")
                for config in actual[1]:
                    require(config in jar.namelist() and json.loads(jar.read(config)), f"{path} 缺少 {config}")
            hashes.add(rows[-1]["sha256"])
        require(len(hashes) == 1, f"{project} 双端 JAR 摘要不同")
    extra = sorted({p for p in files if p.startswith("模组/mods/") and p.endswith(".jar")}
                   - {r["path"] for r in rows})
    require(not extra, f"多余、旧版或放错目录的 JAR {extra}")
    with record(PACK + ".zip", "S", "cs2_bomb_datapack") as z:
        names = [p for p in z.namelist() if not p.endswith("/")]
        expected = {p[len(PACK)+1:] for p in files if p.startswith(PACK + "/")}
        require("pack.mcmeta" in expected and len(set(names)) == len(names), "数据包无元数据或有重名文件")
        diff = sorted(expected ^ set(names))
        require(not diff, f"数据包目录与 ZIP 清单不同 {diff[:6]}")
        for name in names:
            require(z.read(name) == files[PACK + "/" + name], f"数据包源文件与 ZIP 不一致 {name}")
    for pack_id, pack_path in packs:
        with record(pack_path, "C", pack_id) as z:
            require("pack.mcmeta" in z.namelist() and z.testzip() is None, f"{pack_path} 缺失元数据或损坏")
    return {"commit": sha, "files": rows}


def client_manifest(report, files):
    """Keep only validated client assets. Never publish a server path or a caller-supplied URL."""
    entries = []
    for row in sorted(report["files"], key=lambda item: item["path"]):
        if row["side"] != SIDES["C"]:
            continue
        path = row["path"]
        data = files[path]
        header = f"blob {len(data)}\0".encode("ascii")
        entries.append(dict(path=path, size=row["size"], version=row["version"],
                            sha=hashlib.sha1(header + data).hexdigest(), sha256=row["sha256"]))
    return json.dumps({"schema": 1, "files": entries}, ensure_ascii=False, indent=2) + "\n"


def verify_links(readme, manifest):
    # Validate against the deployed snapshot, not the versions on the development branch.
    links = re.findall(r"\]\(([^)]+\.(?:jar|zip))\)", readme)
    expected = [r["url"] for r in manifest["files"]]
    require(sorted(map(unquote, links)) == sorted(map(unquote, expected)),
            f"README 安装链接数量或目标不符，缺少 {sorted(set(expected)-set(links))[:3]}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ref", help="在本地 Git 对象库中读取该提交，不使用工作区文件")
    parser.add_argument("--manifest", type=Path, help="输出固定到 --ref 提交的 JSON 文件")
    parser.add_argument("--check-readme", action="store_true", help="按 README 固定的正式部署提交复核下载目标")
    parser.add_argument("--client-manifest", type=Path, help="生成更新器使用的纯客户端清单")
    parser.add_argument("--check-client", action="store_true", help="校验工作区更新器清单与待发布文件一致")
    args = parser.parse_args()
    if args.manifest and not args.ref:
        parser.error("导出清单必须用 --ref 指定已提交的版本")
    sha, files = commit_files(args.ref) if args.ref else (None, local_files())
    report = validate(files, sha)
    if args.client_manifest or args.check_client:
        text = client_manifest(report, files)
        if args.check_client:
            snapshot = (git("show", f"{sha}:更新器/client-manifest.json").decode("utf-8") if sha
                        else (ROOT / "更新器/client-manifest.json").read_text(encoding="utf-8"))
            require(snapshot.replace("\r\n", "\n") == text,
                    "客户端清单与分发文件不一致，请用 --client-manifest 更新器/client-manifest.json 重新生成")
        if args.client_manifest:
            args.client_manifest.write_bytes(text.encode("utf-8"))
    if args.check_readme:
        doc = files["README.md"].decode("utf-8-sig")
        refs = set(re.findall(re.escape(PREFIX) + r"([a-f0-9]{40})/", doc))
        require(len(refs) == 1, "安装表须固定到同一个正式部署提交")
        deployed = refs.pop()
        if deployed == sha:
            published = report
        else:
            _, baseline = commit_files(deployed)
            published = validate(baseline, deployed)
        verify_links(doc, published)
        print(f"安装链接通过，正式基线 {deployed}")
    if args.manifest:
        args.manifest.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"通过 {sha or '工作区'}，{len({r['id'] for r in report['files'] if r['version']})} 个模组，{len(report['files'])} 个分发文件")


if __name__ == "__main__":
    try:
        main()
    except (KeyError, ValueError, IndexError, OSError, BadZipFile, subprocess.CalledProcessError) as e:
        sys.exit(f"发布检查失败，{e}")
