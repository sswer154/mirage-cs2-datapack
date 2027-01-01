"""Export complete Sponge v3 tiles, or small replacement regions for Terminal 2.1."""

import argparse
import gzip
import hashlib
import json
from pathlib import Path
from struct import pack

import numpy as np
from build import COORDS, DEST, SCHEM, read_schem, write_schem
from save import compound, fields, sign_fields, structs, tag, text
from world import ANCHOR, D, HIGH, LOW, W


def block_entity(position, kind, data):
    return fields(Id=text("minecraft:" + kind), Pos=(11, pack(">4i", 3, *position)), Data=compound(**data))


def whole_map():
    for z in range(0, D, 192):
        for x in range(0, W, 128):
            yield x, LOW, z, min(W - 1, x + 127), HIGH, min(D - 1, z + 191)


def write_tile(out, part, palette, minimum, signs, entity):
    x, y, z = minimum
    origin = tuple(p - a for p, a in zip(minimum, ANCHOR))
    write_schem(out, part, palette, origin, anchor=ANCHOR)
    rows = []
    for v, w, u in np.argwhere(entity[part]):
        pos = u, v, w
        if palette[part[v, w, u]].partition("[")[0] == "minecraft:barrel":
            rows.append(block_entity(pos, "barrel", dict(Items=structs([]))))
        else:
            label = signs.pop((u + x, v + y, w + z))
            rows.append(block_entity(pos, "sign", sign_fields(label)))
    if rows:
        # metro_schem writes an empty BlockEntities list followed by the
        # Blocks, Schematic and root compound end tags.
        tail = tag(9, "BlockEntities", structs([])[1]) + b"\0\0\0"
        raw = gzip.decompress(out.read_bytes())
        if not raw.endswith(tail):
            raise ValueError("结构图格式已变化，无法定位方块实体表")
        raw = raw[:-len(tail)] + tag(9, "BlockEntities", structs(rows)[1]) + b"\0\0\0"
        out.write_bytes(gzip.compress(raw, compresslevel=6, mtime=0))
    return len(rows)


def export(source, folder, upgrade_from=None):
    path = source / SCHEM
    plan = json.loads((source / COORDS).read_text(encoding="utf-8"))
    if hashlib.sha256(path.read_bytes()).hexdigest() != plan["schematic"]["sha256"]:
        raise ValueError("结构图与施工坐标不配套")
    volume, palette, offset = read_schem(path)
    if volume.shape != (HIGH - LOW + 1, D, W) or offset != (-ANCHOR[0], LOW - ANCHOR[1], -ANCHOR[2]):
        raise ValueError("终点站整图尺寸或锚点不匹配")
    signs = {tuple(item["position"]): item["lines"] for item in plan["signs"]}
    boxes, prefix = list(whole_map()), "tp22"
    if upgrade_from is not None:
        from upgrade import replacements

        boxes = replacements(upgrade_from, volume, palette, offset, signs)
        prefix = "tp21to22"
    states = [state.partition("[")[0] for state in palette]
    entity = np.array([s in ("minecraft:barrel", "minecraft:birch_wall_sign") for s in states])
    folder.mkdir(parents=True, exist_ok=True)
    entities = cells = 0
    for number, (x, y, z, u, v, w) in enumerate(boxes, 1):
        part = volume[y - LOW:v - LOW + 1, z:w + 1, x:u + 1]
        out = folder / f"{prefix}_{number:02d}.schem"
        entities += write_tile(out, part, palette, (x, y, z), signs, entity)
        cells += part.size
    count = len(plan["signs"]) - len(signs)
    if upgrade_from is None and (signs or len(boxes) != 36 or entities != plan["blockEntityCount"]):
        raise ValueError("分片数量、标牌或容器数量不匹配")
    print(f"终点站 2.2 · {len(boxes)} 片，{cells:,} 格，{entities - count} 个桶，{count} 块标牌")
    return boxes


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", type=Path, default=DEST)
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--upgrade-from", type=Path, help="原版 2.1 整图 .schem，仅导出差异所在选区")
    parser.add_argument("--anchor", nargs=3, type=int, help="为升级分片生成此入口的指令")
    args = parser.parse_args()
    if args.anchor and args.upgrade_from is None:
        parser.error("--anchor 仅用于 --upgrade-from")
    boxes = export(args.source, args.out, args.upgrade_from)
    if args.anchor:
        from upgrade import instructions

        (args.out / "worldedit-upgrade.txt").write_text(instructions(boxes, args.anchor), encoding="utf-8-sig")
