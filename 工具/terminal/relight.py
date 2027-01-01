#!/usr/bin/env python3
"""WorldEdit 升级终点站 2.2 后，在停服的主世界副本上检查光照。只向新目录输出。"""

import argparse
from collections import defaultdict
import io
from pathlib import Path
import shutil
import struct
import sys
import zlib

from upgrade_boxes import BOXES

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from terminal_import_region import offline, require, safe

# Static blocks changed in 2.2, including one in each of the three affected
# region files at both supported presets. These guard the anchor, not the
# contents of all 34 selections.
MARKS = (
    (901, 68, 369, b"cyan_terracotta"),
    (759, 65, 266, b"iron_block"),
    (676, 74, 364, b"blue_concrete"),
    (408, 65, 277, b"blue_concrete"),
    (308, 67, 676, b"clay"),
    (253, 61, 183, b"cyan_terracotta"),
    (69, 66, 584, b"stripped_spruce_log"),
)


def targets(anchor):
    dx, dy, dz = (a - b for a, b in zip(anchor, (910, 65, 375)))
    require(-64 <= dy + 52 and dy + 145 < 320, "入口高度不适用")
    chunks = {}
    # A change to a light source or occluder can also affect the next chunk.
    for x, _, z, u, _, w in BOXES:
        for a in range((x + dx) // 16 - 1, (u + dx) // 16 + 2):
            for b in range((z + dz) // 16 - 1, (w + dz) // 16 + 2):
                chunks.setdefault((a, b), [])
    for x, y, z, block in MARKS:
        chunks[(x + dx) // 16, (z + dz) // 16].append((x + dx, y + dy, z + dz, block))
    files = defaultdict(dict)
    for (a, b), markers in chunks.items():
        files[f"r.{a // 32}.{b // 32}.mca"][a, b] = markers
    return files


def block_at(sections, x, y, z):
    states = sections[y // 16][b"block_states"]
    palette = states[b"palette"]
    require(1 <= len(palette) <= 4096, "区段调色板长度异常")
    index = 0
    if len(palette) > 1:
        bits = max(4, (len(palette) - 1).bit_length())
        word, slot = divmod((y % 16) * 256 + (z % 16) * 16 + x % 16, 64 // bits)
        value, = struct.unpack_from(">Q", states[b"data"], word * 8)
        index = (value >> (bits * slot)) & ((1 << bits) - 1)
    return palette[index][b"Name"]


def without_light(raw, cx, cz, marks):
    """Cut only complete light tags. Do not re-encode opaque mod NBT or strings."""
    stream = io.BytesIO(raw)
    cuts = []

    def read(n):
        require(0 <= n <= len(raw) - stream.tell(), "区块 NBT 长度不符")
        return stream.read(n)

    def number(n):
        return int.from_bytes(read(n), "big", signed=True)

    def string():
        return read(int.from_bytes(read(2), "big"))

    def parse(kind, path):
        require(len(path) < 64, "区块 NBT 层次过深")
        if 1 <= kind <= 4:
            return number(1 << (kind - 1))
        if kind in (5, 6):
            return read(4 if kind == 5 else 8)
        if kind in (7, 11, 12):
            return read(number(4) * {7: 1, 11: 4, 12: 8}[kind])
        if kind == 8:
            return string()
        if kind == 9:
            item, count = number(1), number(4)
            require(0 <= count <= 200_000, "区块 NBT 列表长度不符")
            return [parse(item, path + (i,)) for i in range(count)]
        require(kind == 10, "未知的 NBT 类型")
        result = {}
        while True:
            start = stream.tell()
            tag = number(1)
            if not tag:
                return result
            key = string()
            require(key not in result, "重复的 NBT 字段")
            result[key] = parse(tag, path + (key,))
            if not path and key == b"isLightOn":
                require(tag == 1 and result[key] in (0, 1), "无法识别的光照标志")
                if result[key]:
                    cuts.append((start, stream.tell()))
            elif len(path) == 2 and path[0] == b"sections" and key in (b"BlockLight", b"SkyLight"):
                require(tag == 7 and len(result[key]) == 2048, "无法识别的光照数组")
                cuts.append((start, stream.tell()))

    require(read(3) == b"\x0a\0\0", "无效的区块 NBT")
    chunk = parse(10, ())
    require(stream.tell() == len(raw), "区块 NBT 尾部有额外数据")
    require(chunk[b"DataVersion"] == 3955 and chunk[b"Status"] == b"minecraft:full",
            "只支持 Java 版 1.21.1 完整区块")
    require((chunk[b"xPos"], chunk[b"zPos"]) == (cx, cz), "区块坐标不符")
    parts = chunk[b"sections"]
    require(isinstance(parts, list) and parts, "无法识别区段")
    sections = {s[b"Y"]: s for s in parts}
    require(len(parts) == len(sections), "区段重复")
    for x, y, z, name in marks:
        require(block_at(sections, x, y, z) == b"minecraft:" + name,
                f"入口或版本不符，请先核对 2.2 地形 {x} {y} {z}")
    out = bytearray()
    pos = 0
    for start, end in cuts:
        out.extend(raw[pos:start])
        pos = end
    out.extend(raw[pos:])
    return bytes(out)


def rebuild(path, chunks):
    size = safe(path).stat().st_size
    require(8192 <= size <= 128 << 20 and size % 4096 == 0, f"区域文件长度异常或超限 {path}")
    data = bytearray(path.read_bytes())
    used = {0, 1}
    for offset, in struct.iter_unpack(">I", data[:4096]):
        if not offset:
            continue
        first, count = offset >> 8, offset & 255
        pages = range(first, first + count)
        require(count and first + count <= size // 4096 and used.isdisjoint(pages),
                f"区域文件有越界或重叠区块 {path}")
        used.update(pages)

    changed = 0
    for (cx, cz), marks in chunks.items():
        offset, = struct.unpack_from(">I", data, 4 * (cx % 32 + 32 * (cz % 32)))
        require(offset, f"缺少区块 {cx} {cz}")
        pos, capacity = (offset >> 8) * 4096, (offset & 255) * 4096
        length, codec = struct.unpack_from(">IB", data, pos)
        require(codec == 2 and 1 < length <= capacity - 4,
                f"只支持内置 zlib 压缩区块，请核对 {cx} {cz}")
        reader = zlib.decompressobj()
        raw = reader.decompress(data[pos + 5:pos + 4 + length], 16 << 20)
        require(reader.eof and not reader.unused_data and not reader.unconsumed_tail,
                f"区块解压不完整或超限 {cx} {cz}")
        fixed = without_light(raw, cx, cz, marks)
        if fixed == raw:
            continue
        payload = zlib.compress(fixed)
        require(5 + len(payload) <= capacity, f"区块超出原分配空间 {cx} {cz}")
        data[pos:pos + capacity] = (struct.pack(">IB", 1 + len(payload), 2) + payload).ljust(capacity, b"\0")
        changed += 1
    return data, changed


def copy_world(world, output, regions):
    require(not output.exists() and not output.is_relative_to(world),
            "请在源世界目录外选择不存在的新目录")
    # Do not copy a live lock. Publish level.dat last so an interrupted copy
    # cannot be mistaken for a complete save.
    later = {"session.lock", "level.dat", "level.dat_old"}

    def skip(parent, names):
        for name in names:
            path = safe(Path(parent) / name)
            require(path.is_file() or path.is_dir(), f"存在非常规文件 {path}")
        return later if Path(parent) == world else set()

    def copy(src, dst):
        if Path(src) not in regions:
            return shutil.copy2(src, dst)
        with Path(dst).open("xb") as fp:
            fp.write(regions[Path(src)])
        require(Path(dst).read_bytes() == regions[Path(src)], f"回读不符 {dst}")

    shutil.copytree(world, output, ignore=skip, copy_function=copy)
    if (world / "level.dat_old").is_file():
        shutil.copy2(world / "level.dat_old", output / "level.dat_old")
    shutil.copy2(world / "level.dat", output / "level.dat")


def run(world, anchor, output=None):
    world = safe(world).resolve(strict=True)
    require(world.is_dir() and safe(world / "level.dat").is_file()
            and safe(world / "region").is_dir(), "请选择含 level.dat 和 region 的主世界目录")
    if output is not None:
        output = safe(output).resolve()
        require(output.parent.is_dir(), "输出目录的上级目录不存在")
    with offline(world):
        regions = {}
        total = 0
        for name, chunks in sorted(targets(anchor).items()):
            path = world / "region" / name
            data, n = rebuild(path, chunks)
            if n:
                regions[path] = data
            print(name, "核对区块", len(chunks), "有光照缓存", n)
            total += len(chunks)
        print("已检查", total, "个区块及", len(MARKS), "处地标。未检查选区内全部改动。")
        if output is None:
            print("仅检查，未写入。需重算光照时加 --out 指定完整副本的新目录。")
        else:
            copy_world(world, output, regions)
            print("新副本", output, "。原世界未改动。只在新副本启动后随区块加载重算光照。")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("world", type=Path, help="已贴完 34 片且已停服的主世界目录")
    parser.add_argument("--anchor", nargs=3, type=int, required=True, metavar=("X", "Y", "Z"))
    parser.add_argument("--out", type=Path, help="新建完整世界副本。省略时只做检查")
    args = parser.parse_args()
    try:
        run(args.world, args.anchor, args.out)
    except (OSError, ValueError, KeyError, TypeError, IndexError, struct.error, zlib.error) as exc:
        sys.exit(f"未完成，请勿使用未完成的副本。{exc}")
