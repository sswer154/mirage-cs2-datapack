"""只读检查 Sponge v3 .schem 与门禁配置。Python 3.10+，仅标准库。

python 工具/check_icebreaker_gates.py Icebreaker-V3-Doors.schem
python 工具/check_icebreaker_gates.py Icebreaker-V3-Doors-Sea.schem --source raid_v3.json --anchor X Y Z

--anchor 需与 --source 中配置的粘贴原点一致，默认原图 (0, 55, 0)。不支持旋转。
"""
import argparse
import gzip
import json
import struct
from pathlib import Path

from relocate_icebreaker import find_source_raid


def read_schematic(path):
    """Read compressed big-endian NBT and index only the gate cells requested by the caller."""
    with gzip.open(path, "rb") as f:
        def get(n):
            if n < 0 or n > 80_000_000:
                raise ValueError("NBT array too large")
            buf = f.read(n)
            if len(buf) != n:
                raise ValueError("truncated NBT")
            return buf

        def number(fmt):
            return struct.unpack(">" + fmt, get(struct.calcsize(">" + fmt)))[0]

        def string():
            return get(number("H")).decode("utf-8", "replace")

        def tag(t):
            if 1 <= t <= 6:
                return number("bhiqfd"[t - 1])
            if t == 7:
                return get(number("i"))
            if t == 8:
                return string()
            if t == 9:
                kind, size = number("B"), number("i")
                return [tag(kind) for _ in range(size)]
            if t == 10:
                out = {}
                while (kind := number("B")):
                    key = string()
                    out[key] = tag(kind)
                return out
            if t in (11, 12):
                fmt = "i" if t == 11 else "q"
                return [number(fmt) for _ in range(number("i"))]
            raise ValueError(f"unsupported NBT tag {t}")

        if number("B") != 10:
            raise ValueError("expected NBT compound")
        string()
        root = tag(10)
        doc = root.get("Schematic", root)
        if doc["Version"] != 3:
            raise ValueError("expected Sponge v3")
        return doc


def lookup(doc, anchor, positions):
    w, h, d = (doc[k] for k in ("Width", "Height", "Length"))
    origin = tuple(a + b for a, b in zip(anchor, doc["Offset"], strict=True))
    wanted = {}
    for pos in positions:
        x, y, z = (a - b for a, b in zip(pos, origin, strict=True))
        if not (0 <= x < w and 0 <= y < h and 0 <= z < d):
            raise ValueError(f"{pos} 超出蓝图范围，请检查 --anchor 和 --source")
        wanted[(y * d + z) * w + x] = pos
    palette = {v: k for k, v in doc["Blocks"]["Palette"].items()}
    result = {}
    index = shift = value = 0
    for byte in doc["Blocks"]["Data"]:
        value |= (byte & 127) << shift
        if byte & 128:
            shift += 7
            if shift > 28:
                raise ValueError("invalid VarInt")
            continue
        if index in wanted:
            result[wanted[index]] = palette[value]
        index += 1
        value = shift = 0
    if shift or index != w * h * d:
        raise ValueError("invalid block count")
    return result


def check(data, doc, anchor):
    coords = [tuple(cell["block"]) for gate in data["gates"] for cell in gate["blocks"]]
    if len(set(coords)) != len(coords):
        raise ValueError("门禁坐标重复")
    actual = lookup(doc, anchor, coords)
    entities = {tuple(i + j + k for i, j, k in zip(anchor, doc["Offset"], row["Pos"], strict=True))
                for row in doc["Blocks"].get("BlockEntities", [])}
    errors = []
    for gate in data["gates"]:
        cells = {tuple(c["block"]): c["state"] for c in gate["blocks"]}
        doors = set()
        for pos in sorted(cells):
            raw = actual[pos]
            kind, _, attrs = raw.partition("[")
            x, y, z = pos
            if pos in entities:
                ok = False
            elif kind.endswith("_door"):
                fields = dict(s.split("=", 1) for s in attrs.rstrip("]").split(","))
                half = fields.get("half")
                lower = y - (half == "upper")
                other = (x, lower + (half == "lower"), z)
                facing = fields.get("facing")
                axis = 0 if facing in ("west", "east") else 2
                faces = gate.get("faces", []) + ([gate["face"]] if "face" in gate else [])
                ok = (half in ("lower", "upper") and fields.get("powered") == "false"
                      and other in cells and actual[other] == raw.replace("half=" + half,
                              "half=" + ("upper" if half == "lower" else "lower"))
                      and any(f["min"][1] == lower < f["max"][1] and f["min"][axis] == f["max"][axis]
                              and all(lo <= v <= hi for lo, v, hi in zip(f["min"], pos, f["max"])) for f in faces))
                if ok:
                    doors.add((x, lower, z))
            else:
                ok = kind == cells[pos] or (kind == "minecraft:air" and (x, y - 2, z) in doors)
            if not ok:
                errors.append(f"{gate['id']} {pos} 配置 {cells[pos]}，现场 {raw}")
        print(f"{gate['id']:8}  {len(cells):3} 格  原生门 {len(doors)} 扇")
    if errors:
        raise ValueError("\n".join(errors))
    print(f"PASS  {len(data['gates'])} 组门禁，共 {len(actual)} 格")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("schematic", type=Path)
    parser.add_argument("--source")
    parser.add_argument("--anchor", nargs=3, type=int, default=(0, 55, 0))
    args = parser.parse_args()
    source = find_source_raid(Path(__file__).resolve().parent, args.source)
    try:
        check(json.loads(source.read_text(encoding="utf-8-sig")), read_schematic(args.schematic), args.anchor)
    except (KeyError, ValueError, OSError) as exc:
        raise SystemExit(f"检查未通过\n{exc}")
