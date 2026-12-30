#!/usr/bin/env python3
"""停服后检查主世界并按需添加终点站空白区域。默认只检查。Python 3.10+。"""

import argparse
import contextlib
import gzip
import hashlib
import json
import math
import os
import re
import shutil
import struct
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent


def require(ok, hint):
    if not ok:
        raise ValueError(hint)


def digest(p):
    return hashlib.sha256(p.read_bytes()).hexdigest()


def safe(p):
    if p.is_symlink() or (
        p.exists() and getattr(p.lstat(), "st_file_attributes", 0) & 0x400
    ):
        raise ValueError("发现链接或重解析点，请先核对路径。" + str(p))
    return p


@contextlib.contextmanager
def offline(world):
    # Java Edition uses an OS file lock, not the mere presence of session.lock.
    path = safe(world / "session.lock")
    require(
        path.is_file(), "未找到 session.lock。请确认这是已正常停服的现有主世界目录。"
    )
    with path.open("r+b") as f:
        try:
            if os.name == "nt":
                import msvcrt

                msvcrt.locking(f.fileno(), msvcrt.LK_NBLCK, 1)
            elif os.name == "posix":
                import fcntl

                fcntl.lockf(f, fcntl.LOCK_EX | fcntl.LOCK_NB)
            else:
                raise ValueError("当前系统不支持存档锁检查。")
        except OSError as exc:
            raise ValueError("存档仍在使用或无法获取锁。请先彻底停服。") from exc
        try:
            yield
        finally:
            if os.name == "nt":
                f.seek(0)
                msvcrt.locking(f.fileno(), msvcrt.LK_UNLCK, 1)
            else:
                fcntl.lockf(f, fcntl.LOCK_UN)


def check_world(world, folder, install):
    require(
        world.is_dir()
        and safe(world / "region").is_dir()
        and safe(world / "level.dat").is_file(),
        "目录不含 level.dat 和 region。请选择 server.properties 中 level-name 对应的存档。",
    )
    plan = json.loads((folder / "preset.json").read_text(encoding="utf8"))
    source = folder / "region"
    info = plan["regions"]
    require(
        info and source.is_dir() and info["chunks"] == 3036, "本位置仅有 WorldEdit 方案"
    )
    pack = folder / "terminal_relocated.zip"
    if not pack.exists():
        pack = ROOT / "server/world/datapacks/terminal_relocated.zip"
    require(digest(pack) == plan["zip"], "请使用同一预设生成的 terminal_relocated.zip")
    x, y, z = plan["anchor"]
    dx, dy, dz = x - 910, y - 65, z - 375
    require(
        [dx, dy, dz] == plan["translation"] and not any(v % 16 for v in (dx, dy, dz)),
        "偏移量校验失败",
    )
    require(
        plan["minimum"] == [dx, 52 + dy, dz]
        and plan["maximum"] == [dx + 1055, 145 + dy, dz + 735],
        "范围校验失败",
    )
    expected = {
        f"r.{a}.{b}.mca"
        for a in range(dx // 512, (dx + 1055) // 512 + 1)
        for b in range(dz // 512, (dz + 735) // 512 + 1)
    }
    require(
        expected == set(info["files"]) == {p.name for p in source.glob("*.mca")},
        "区域文件集合不匹配",
    )
    print("主世界", world)
    print(
        "脚位", *plan["anchor"], "。整块覆盖范围 X/Z", dx, dz, "至", dx + 1055, dz + 735
    )
    print("检查区域文件", ", ".join(sorted(expected)))
    # This reader only targets vanilla 1.21.1 double tags. Do not treat mod boundaries as vanilla borders.
    with gzip.open(world / "level.dat", "rb") as reader:
        data = reader.read(64 * 1024 * 1024 + 1)
    require(len(data) <= 64 * 1024 * 1024 and data[:1] == b"\x0a", "无法读取世界元数据")

    def scalar(key):
        token = b"\x06" + struct.pack(">H", len(key)) + key.encode()
        if data.count(token) == 1:
            return struct.unpack_from(">d", data, data.index(token) + len(token))[0]
        return None

    bx, bz, size = map(scalar, ["BorderCenterX", "BorderCenterZ", "BorderSize"])
    if None not in (bx, bz, size) and all(map(math.isfinite, [bx, bz, size])):
        require(
            dx >= bx - size / 2
            and dx + 1056 <= bx + size / 2
            and dz >= bz - size / 2
            and dz + 736 <= bz + size / 2,
            "地图超出存档内的世界边界，请换址。",
        )
        print("level.dat 原版世界边界检查通过。仍需核对插件、领地与自定义范围。")
    else:
        print("未能读出原版边界。请另行检查 /worldborder get 和自定义范围。")
    conflicts = []
    for k in ("region", "entities", "poi"):
        path = safe(world / k)
        if not path.exists():
            continue
        for leaf in path.iterdir():
            m = re.fullmatch(
                r"c\.(-?\d+)\.(-?\d+)\.mcc", leaf.name, flags=re.IGNORECASE
            )
            if (
                leaf.name.lower() in expected
                or leaf.name.lower().replace(".mcr", ".mca") in expected
                or (m and f"r.{int(m[1]) // 32}.{int(m[2]) // 32}.mca" in expected)
            ):
                conflicts.append(str(leaf))
    require(
        not conflicts,
        "已有区域、实体或兴趣点文件，不可覆盖。请换址，或在备份副本确认空地后改用分片。\n"
        + "\n".join(sorted(conflicts)[:12]),
    )
    total = 0
    for name in sorted(expected):
        entry = safe(source / name)
        require(digest(entry) == info["files"][name], "校验不符 " + name)
        total += entry.stat().st_size
        safe(world / "region" / name)
    require(shutil.disk_usage(world).free > total + 64 * 1024 * 1024, "空间不足")
    if not install:
        print("预检通过。未写入存档。确认完整备份后可加 --install 新增地图区域。")
        return
    # All targets are brand new. Never merge into, truncate or replace an existing region.
    made = []
    try:
        for name in sorted(expected):
            dest = world / "region" / name
            with dest.open("xb") as out:
                made.append((dest, os.fstat(out.fileno())))
                out.write((source / name).read_bytes())
                out.flush()
                os.fsync(out.fileno())
            require(digest(dest) == info["files"][name], "写入校验失败 " + name)
    except BaseException:
        for p, st in reversed(made):
            if (
                p.parent == world / "region"
                and p.name in expected
                and p.exists()
                and not p.is_symlink()
                and os.path.samestat(st, p.lstat())
            ):
                p.unlink()
        raise
    print(
        "已写入并复核",
        len(made),
        "个全新区域文件。未更改 level.dat、模组或数据包。启动前请按说明更新配套文件。",
    )


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("world", type=Path, help="目标主世界目录")
    parser.add_argument(
        "--map", type=Path, default=ROOT / "map", help="包含 preset.json 的目录"
    )
    parser.add_argument(
        "--install",
        action="store_true",
        help="仅新增不存在的空白区域，要求停服并已备份",
    )
    args = parser.parse_args()
    try:
        world = safe(args.world).resolve(strict=True)
        with offline(world):
            check_world(world, args.map.resolve(strict=True), args.install)
    except (ValueError, TypeError, KeyError, OSError, EOFError, struct.error) as exc:
        sys.exit("已停止。" + str(exc))
