"""Validate a working tree, or export a release manifest for an immutable Git commit."""
from __future__ import annotations

import argparse
import hashlib
import io
import json
from pathlib import Path
import stat
import re
import struct
import subprocess
import sys
import tomllib
from urllib.parse import quote, unquote
from zipfile import BadZipFile, ZipFile, ZIP_DEFLATED


ROOT = Path(__file__).resolve().parents[1]
PREFIX = "https://github.com/sswer154/mirage-cs2-datapack/raw/"
PACK = "数据包/cs2_bomb_datapack"
RESOURCES = "资源包/cs2_bomb_resourcepack.zip"
RESOURCE_PACKS = [
    ("cs2_bomb_resourcepack", RESOURCES),
    ("icebreaker_voice_pack", "资源包/Icebreaker-Voice-Pack.zip"),
]
META = "src/main/resources/META-INF/neoforge.mods.toml"
UPDATER = "CS2模组更新器.exe"
UPDATER_ENGINE = "源码/cs2-mod-updater/GitHubSyncEngine.cs"
UPDATER_FILES = (UPDATER, "updater-version.json", "client-manifest.json")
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


def project_version(content, project):
    matches = re.findall(r"""(?m)^version\s*=\s*['"]([^'"]+)['"]""",
                         content.decode("utf-8-sig"))
    require(len(matches) == 1, f"{project} 的构建版本无法识别")
    version = matches[0]
    require(re.fullmatch(r"[0-9]+(?:\.[0-9]+)+(?:[-+][A-Za-z0-9.]+)?", version), f"{project} 的版本号无效")
    return version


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
        version = project_version(files[src + "build.gradle"], project)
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


def regular_tree(folder):
    """Refuse links and junctions before traversing any directory used by sync."""
    def visit(path):
        info = path.lstat()
        require(not stat.S_ISLNK(info.st_mode)
                and not getattr(info, "st_file_attributes", 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT,
                f"拒绝同步链接或联接目录 {path}")
        if stat.S_ISDIR(info.st_mode):
            for child in path.iterdir():
                yield from visit(child)
        else:
            require(stat.S_ISREG(info.st_mode), f"不是常规文件 {path}")
            yield path
    return list(visit(folder))


def sync_plan(server, client, temporary_zip):
    """Validate a prospective distribution in memory before any tracked path changes."""
    files = {}
    sources = {}
    for project, (_, sides, base) in MODULES.items():
        for rel in ("build.gradle", META):
            path = f"源码/{project}/{rel}"
            files[path] = (ROOT / path).read_bytes()
        version = project_version(files[f"源码/{project}/build.gradle"], project)
        jar = f"{base}-{version}.jar"
        for side in sides:
            source = server if side == "S" else client
            sources[f"模组/mods/{SIDES[side]}模组/{jar}"] = source / "mods" / jar
    for _, path in RESOURCE_PACKS:
        sources[path] = client / "resourcepacks" / Path(path).name
    pack = server / "world/datapacks" / Path(PACK).name
    for source in regular_tree(pack):
        sources[PACK + "/" + source.relative_to(pack).as_posix()] = source
    require(any(path.startswith(PACK + "/data/cs2/") for path in sources), "拒绝同步空的 CS2 数据包")
    for path, source in sources.items():
        require(source.is_file() and not source.is_symlink(), f"缺少同步源文件或指向链接 {source}")
        files[path] = source.read_bytes()
    # Preserve an unchanged archive byte for byte, including its original timestamps.
    existing = {}
    for folder in [PACK, "模组/mods", "资源包", "更新器"]:
        if (ROOT / folder).exists():
            for item in regular_tree(ROOT / folder):
                existing[item.relative_to(ROOT).as_posix()] = item
    obsolete = []
    managed = {base for _, _, base in (*MODULES.values(), *LEGACY_MODULES.values())}
    for path, item in existing.items():
        if path in sources:
            continue
        if path.startswith(PACK + "/"):
            obsolete.append(path)
        elif path.startswith("模组/mods/") and path.endswith(".jar"):
            require(any(re.fullmatch(re.escape(base) + r"-[0-9]+\.[0-9]+\.[0-9]+\.jar", item.name)
                        for base in managed), f"请手动核对未知 JAR {path}")
            obsolete.append(path)
    changed = [path for path in sources if path not in existing or existing[path].read_bytes() != files[path]]
    archive = PACK + ".zip"
    repack = not (ROOT / archive).is_file() or any(p.startswith(PACK + "/") for p in changed + obsolete)
    if repack:
        stream = io.BytesIO()
        with ZipFile(stream, "w", compression=ZIP_DEFLATED) as output:
            for path in sorted(sources):
                if path.startswith(PACK + "/"):
                    output.writestr(path[len(PACK) + 1:], files[path])
        files[archive] = stream.getvalue()
    else:
        files[archive] = (ROOT / archive).read_bytes()
    report = validate(files)
    snapshot = client_manifest(report, files).encode("utf-8")
    try:
        artifacts = {name: (ROOT / "更新器" / name).read_bytes() for name in UPDATER_FILES}
        verify_updater(snapshot, (ROOT / UPDATER_ENGINE).read_bytes(), artifacts)
        rebuild = False
    except (OSError, ValueError):
        rebuild = True
    if repack:
        with temporary_zip.open("xb") as output:
            output.write(files[archive])
    return {"copy": [{"source": str(sources[p].resolve()), "target": p} for p in changed],
            "remove": sorted(obsolete), "archive": archive if repack else None, "rebuild": rebuild,
            "updater": UPDATER_FILES}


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


def embedded_listing(exe, version):
    """Read the sole managed resource produced by build.ps1. Never execute the candidate."""
    def number(offset, fmt="<I"):
        require(0 <= offset <= len(exe) - struct.calcsize(fmt), "更新器 EXE 结构被截断")
        return struct.unpack_from(fmt, exe, offset)[0]

    pe = number(60)
    require(exe[:2] == b"MZ" and exe[pe:pe+4] == b"PE\0\0", "更新器不是 PE 文件")
    optional = pe + 24
    sections = optional + number(pe + 20, "<H")
    count = number(pe + 6, "<H")
    directory = {0x10b: 96, 0x20b: 112}.get(number(optional, "<H"))
    require(directory and 0 < count < 100 and optional + directory + 15 * 8 <= sections,
            "更新器 PE 目录无效")

    def locate(rva, size):
        for index in range(count):
            section = sections + 40 * index
            offset = rva - number(section + 12)
            start = number(section + 20) + offset
            if 0 <= offset and offset + size <= number(section + 16) and start + size <= len(exe):
                return start
        raise ValueError("更新器托管资源地址无效")

    clr = locate(number(optional + directory + 14 * 8), 72)
    metadata_size = number(clr + 12)
    metadata = locate(number(clr + 8), metadata_size)
    names = exe[metadata:metadata + metadata_size]
    require(names.startswith(b"BSJB") and b"client-manifest.json\0" in names,
            "更新器缺少 client-manifest.json 内嵌资源")
    require(version.encode("utf-16le") in names, "更新器 EXE 内的版本与源码不一致")
    size = number(clr + 28)
    start = locate(number(clr + 24), size)
    require(size >= 4 and number(start) == size - 4, "更新器内嵌清单大小错误")
    return exe[start + 4:start + size]


def verify_updater(snapshot, engine, files):
    """Check source version, published hashes and embedded bytes as one release."""
    exe = files[UPDATER]
    meta = json.loads(files["updater-version.json"].decode("utf-8-sig"))
    versions = re.findall(r'\bconst string AppVersion\s*=\s*"([0-9]+\.[0-9]+\.[0-9]+)"',
                          engine.decode("utf-8-sig"))
    require(len(versions) == 1 and isinstance(meta, dict), "无法确定更新器源码版本或版本清单无效")
    require(16384 <= len(exe) <= 64 * 1024 * 1024, "更新器 EXE 大小无效")
    header = f"blob {len(exe)}\0".encode("ascii")
    expected = {"version": versions[0], "file": "更新器/" + UPDATER, "size": len(exe),
                "sha256": hashlib.sha256(exe).hexdigest(),
                "git_blob_sha1": hashlib.sha1(header + exe).hexdigest()}
    for key, value in expected.items():
        require(type(meta.get(key)) is type(value) and meta[key] == value,
                f"更新器 updater-version.json 的 {key} 与源码或 EXE 不一致")
    require(files["client-manifest.json"].replace(b"\r\n", b"\n") == snapshot,
            "更新器客户端清单与分发文件不一致，请重新构建更新器")
    require(embedded_listing(exe, versions[0]) == snapshot,
            "更新器 EXE 内嵌清单与分发文件不一致，请重新构建更新器")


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
    parser.add_argument("--check-client", action="store_true", help="校验客户端清单、更新器版本、EXE 摘要及内嵌清单")
    parser.add_argument("--updater-dir", type=Path, help="改为校验指定构建目录下的三个更新器文件")
    parser.add_argument("--sync-plan", nargs=3, type=Path, metavar=("SERVER", "CLIENT", "ZIP"),
                        help="供 sync.ps1 预检分发文件并按需生成临时数据包")
    args = parser.parse_args()
    if args.sync_plan:
        print(json.dumps(sync_plan(*args.sync_plan)))
        return
    if args.manifest and not args.ref:
        parser.error("导出清单必须用 --ref 指定已提交的版本")
    if args.ref and args.updater_dir:
        parser.error("--ref 与 --updater-dir 不能混用")
    sha, files = commit_files(args.ref) if args.ref else (None, local_files())
    report = validate(files, sha)
    snapshot = client_manifest(report, files).encode("utf-8")
    # Building a new EXE must work before the old one is replaced. Historical
    # releases may predate the updater, so --ref only checks it on request.
    if args.check_client or args.updater_dir or (not sha and not args.client_manifest):
        if sha:
            engine = files[UPDATER_ENGINE]
            artifacts = {name: git("show", f"{sha}:更新器/{name}") for name in UPDATER_FILES}
        else:
            engine = (ROOT / UPDATER_ENGINE).read_bytes()
            folder = args.updater_dir or ROOT / "更新器"
            artifacts = {name: (folder / name).read_bytes() for name in UPDATER_FILES}
        verify_updater(snapshot, engine, artifacts)
    if args.client_manifest:
        args.client_manifest.write_bytes(snapshot)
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
