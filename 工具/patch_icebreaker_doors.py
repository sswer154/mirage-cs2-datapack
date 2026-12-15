"""为旧版 cs2ai 制作破冰船门面材质覆盖包。仅读取配置，不编辑地图。

    python patch_icebreaker_doors.py --source icebreaker_points.zip --list
    python patch_icebreaker_doors.py --source raid_v3.json --door 16 72 7 minecraft:waxed_copper_door --output doors.zip

示例使用未平移的坐标。部署时必须读取服务器实际生效的文件，使用平移后的世界坐标。
"""

from __future__ import annotations

import argparse
import copy
import io
import json
from pathlib import Path
import re
import zipfile

RAID = "data/cs2/icebreaker/raid_v3.json"
DOOR = re.compile(r"[a-z0-9_.-]+:[a-z0-9_./-]+_door")
Point = tuple[int, int, int]


def unique_object(pairs: list) -> dict:
    result = {}
    for key, value in pairs:
        if key in result:
            raise ValueError(f"JSON 重复字段 {key}，无法无损保留")
        result[key] = value
    return result


def read_source(source: Path) -> dict:
    if source.suffix.lower() == ".zip" or zipfile.is_zipfile(source):
        with zipfile.ZipFile(source) as pack:
            matches = [entry for entry in pack.infolist()
                       if not entry.is_dir() and entry.filename.rsplit("/", 1)[-1] == "raid_v3.json"]
            if len(matches) != 1:
                raise ValueError(f"ZIP 中需要唯一的 raid_v3.json，找到了 {len(matches)} 份")
            raw = pack.read(matches[0])
    else:
        raw = source.read_bytes()
    data = json.loads(raw.decode("utf-8-sig"), object_pairs_hook=unique_object)
    if not isinstance(data, dict) or not isinstance(data.get("gates"), list) or not data["gates"]:
        raise ValueError("找不到破冰船 gates 数组")
    return data


def xyz(value: object) -> Point:
    if not isinstance(value, list) or len(value) != 3 or not all(type(n) is int for n in value):
        raise ValueError(f"配置需要整数坐标 [X,Y,Z]，实际为 {value!r}")
    return tuple(value)


def index_gates(data: dict) -> tuple[dict, dict]:
    """Map each coordinate to its cell, and each safe door half to its two-cell pair."""
    cells, pairs = {}, {}
    for gate in data["gates"]:
        if not isinstance(gate, dict) or not isinstance(gate.get("blocks"), list):
            raise ValueError("门禁缺少 blocks 数组")
        name = f"{gate.get('id', '?')} {gate.get('name', '')}".rstrip()
        faces = gate.get("faces", [])
        if not isinstance(faces, list):
            raise ValueError(f"{name} 的 faces 应为数组")
        # Older files keep the first face in both face and faces. Never join adjacent boxes.
        boxes = set()
        for face in ([gate["face"]] if "face" in gate else []) + faces:
            if not isinstance(face, dict):
                raise ValueError(f"{name} 门面格式错误")
            low, high = xyz(face.get("min")), xyz(face.get("max"))
            if any(a > b for a, b in zip(low, high)):
                raise ValueError(f"{name} 门面边界反向")
            boxes.add((low, high))

        local = set()
        for cell in gate["blocks"]:
            if not isinstance(cell, dict) or not isinstance(cell.get("state"), str) or not cell["state"]:
                raise ValueError(f"{name} 的门面格缺少 state")
            point = xyz(cell.get("block"))
            if point in cells:
                raise ValueError(f"门面坐标重复 {point}，无法唯一定位")
            cells[point] = name, cell
            local.add(point)

        # Only the lowest two layers of one authored face may form a door.
        # A three-high column's top block is a lintel, even when the input points at the upper half.
        for lower in local:
            x, y, z = lower
            upper = (x, y + 1, z)
            if upper not in local:
                continue
            if not any(a <= x <= d and b == y and y + 1 <= e and c <= z <= f
                       for (a, b, c), (d, e, f) in boxes):
                continue
            if lower in pairs or upper in pairs:
                raise ValueError(f"{name} 在 {lower} 附近有重叠的门面，无法区分门扇与门楣")
            pairs[lower] = pairs[upper] = (lower, upper)
    return cells, pairs


def patch(data: dict, changes: list) -> dict:
    result = copy.deepcopy(data)
    cells, pairs = index_gates(result)
    selected = {}
    for x, y, z, state in changes:
        if not all(re.fullmatch(r"[+-]?[0-9]+", str(n)) for n in (x, y, z)):
            raise ValueError("--door 需要整数世界坐标 X Y Z")
        point = int(x), int(y), int(z)
        if not DOOR.fullmatch(state):
            raise ValueError(f"请使用完整门方块 ID，如 minecraft:waxed_copper_door，实际为 {state!r}")
        if point not in cells:
            raise ValueError(f"{point} 不在 gates 中，请检查平移后坐标和 --source")
        if point not in pairs:
            raise ValueError(f"{point} 是门楣、单层横梁或缺少上下连续两格，拒绝修改")
        pair = pairs[point]
        if pair in selected and selected[pair] != state:
            raise ValueError(f"{pair} 的上下半扇指定了不同材质")
        selected[pair] = state
    for pair, state in selected.items():
        for point in pair:
            cells[point][1]["state"] = state
    return result


def write_override(output: Path, data: dict) -> None:
    if output.suffix.lower() != ".zip":
        raise ValueError("--output 应为新的 .zip 文件")
    meta = {"pack": {"pack_format": 48, "description": "破冰船 V3 · 门面材质覆盖"}}
    buffer = io.BytesIO()
    with zipfile.ZipFile(buffer, "w", compression=zipfile.ZIP_DEFLATED) as pack:
        for name, obj in (("pack.mcmeta", meta), (RAID, data)):
            pack.writestr(name, json.dumps(obj, ensure_ascii=False, allow_nan=False, indent=2) + "\n")
    output.parent.mkdir(parents=True, exist_ok=True)
    with output.open("xb") as stream:
        stream.write(buffer.getvalue())


def main(args=None) -> None:
    parser = argparse.ArgumentParser(description="生成旧版破冰船门面材质覆盖包，保留原坐标及其他配置")
    parser.add_argument("--source", required=True, type=Path, help="实际生效的 raid_v3.json 或包含它的 ZIP")
    parser.add_argument("--list", action="store_true", help="只读列出门禁坐标、可修改位置及当前配置材质")
    parser.add_argument("--door", nargs=4, action="append", metavar=("X", "Y", "Z", "ID"),
                        help="一扇门的下半格或上半格坐标与方块 ID，可重复指定。双开门需要分别指定两列")
    parser.add_argument("--output", type=Path, help="新建覆盖数据包 ZIP，不覆盖已有文件")
    options = parser.parse_args(args)
    if not options.list and not options.door:
        parser.error("请指定 --list，或使用 --door 和 --output 生成覆盖包")
    if bool(options.door) != bool(options.output):
        parser.error("--door 和 --output 必须一起使用")
    try:
        original = read_source(options.source)
        cells, pairs = index_gates(original)
        if any(g.get("id") == "locker" for g in original["gates"]):
            print("注意：此文件含新版 locker 门禁。0.5.2 服请使用原服实际生效的旧版配置，本工具不做版本转换。")
        if options.list:
            for point, (gate, cell) in cells.items():
                half = "保护" if point not in pairs else "下半" if point == pairs[point][0] else "上半"
                print(f"{gate}\t{' '.join(map(str, point))}\t{half}\t{cell['state']}")
        if not options.door:
            return
        changed = patch(original, options.door)
        updated, _ = index_gates(changed)
        write_override(options.output, changed)
        for point, (gate, cell) in cells.items():
            state = updated[point][1]["state"]
            if state != cell["state"]:
                print(f"{gate} {point}  {cell['state']} -> {state}")
        print(f"已生成 {options.output}，仅覆盖 {RAID}，不会放置或替换世界方块。")
        print("请在无对局时将 ZIP 放入世界的 datapacks 目录，确保它在原数据包及平移包之后生效。")
        print(f'/datapack enable "file/{options.output.name}" last')
        print("/reload")
    except FileExistsError:
        parser.error(f"拒绝覆盖已有文件，请指定新路径：{options.output}")
    except (ValueError, OSError, zipfile.BadZipFile, RuntimeError) as error:
        parser.error(str(error))


if __name__ == "__main__":
    main()
