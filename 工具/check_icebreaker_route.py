"""只读核对 V3-Doors 蓝图的 B1 U 形弯和 3F 后厨喷灯。Python 3.10+，仅标准库。

python 工具/check_icebreaker_route.py Icebreaker-V3-Copper.schem
python 工具/check_icebreaker_route.py Icebreaker-V3-Copper-Sea.schem --source raid_v3.json --anchor X Y Z
"""
import argparse
import json
from pathlib import Path

from check_icebreaker_gates import lookup, read_schematic
from relocate_icebreaker import find_source_raid


def check(data, doc, anchor):
    ax, ay, az = anchor
    y = ay + 13
    zone = next((z for z in data["botZones"] if z["zoneId"] == "BotZoneKorr_t2"), None)
    if zone is None:
        raise ValueError("找不到 U 形弯战区 BotZoneKorr_t2")
    left, low, north = zone["aabb"]["min"]
    right, high, south = zone["aabb"]["max"]
    if not low <= y <= high < y + 4 or zone["stage"] != 4:
        raise ValueError("第四阶段战区应包含 B1，避开上层平台")
    if zone["counts"] != [5, 6, 7, 8] or len(zone["spawns"]) != 8:
        raise ValueError("U 形弯应按人数选用前 5 至 8 个刷点")

    # 只在两侧楼梯下口至艉端的同层战区寻路，避免绕出边界或借道楼上。
    deck = {(x, z) for x in range(max(left, ax - 25), min(right, ax + 25) + 1)
            for z in range(max(north, az - 134), min(south, az - 92) + 1)}
    positions = {(x, h, z) for x, z in deck for h in range(y - 1, y + 3)}
    furnace = (ax, ay + 26, az + 73)
    positions.add(furnace)
    positions.update((ax, h, az + 72) for h in range(ay + 24, ay + 27))
    blocks = lookup(doc, anchor, positions)
    floor = {"minecraft:cyan_terracotta", "minecraft:polished_andesite"}
    walkable = {(x, z) for x, z in deck if blocks[x, y - 1, z] in floor
                and blocks[x, y, z] == blocks[x, y + 1, z] == "minecraft:air"}

    west, east, cross = (ax - 16, az - 92), (ax + 16, az - 92), (ax, az - 116)
    if not {west, east, cross} <= walkable:
        raise ValueError("B1 两侧楼梯下口或北侧横廊无法站立，检查战区范围和粘贴原点")
    reached = {west}
    pending = [west]
    while pending:
        x, z = pending.pop()
        for point in ((x - 1, z), (x + 1, z), (x, z - 1), (x, z + 1)):
            if point in walkable and point not in reached:
                reached.add(point)
                pending.append(point)
    if not {east, cross} <= reached:
        raise ValueError("B1 两侧下口与北侧横廊在战区内不连通")

    seen = set()
    for spawn in zone["spawns"]:
        x, h, z = spawn["feet"]
        if (spawn["role"] != "black_division" or h != y or spawn["pos"] != [x + .5, y, z + .5]
                or (x, z) in seen or (x, z) not in reached
                or blocks[x, y - 1, z] != "minecraft:cyan_terracotta" or blocks[x, y + 2, z] != "minecraft:air"):
            raise ValueError(f"{spawn['id']} {spawn['feet']} 刷点异常，检查坐标、重复、地面、净空与连通性")
        seen.add((x, z))

    kitchen = data["interactions"]["blowtorch_kitchen"]
    if (tuple(kitchen["block"]) != furnace or kitchen["stage"] != 5 or kitchen["itemId"] != "blowtorch"
            or blocks[furnace].partition("[")[0] != "minecraft:blast_furnace"
            or "facing=north" not in blocks[furnace]):
        raise ValueError(f"第五阶段喷灯应位于后厨朝北的高炉 {furnace}")
    if (blocks[ax, ay + 24, az + 72] != "minecraft:birch_planks"
            or any(blocks[ax, h, az + 72] != "minecraft:air" for h in (ay + 25, ay + 26))):
        raise ValueError("后厨高炉北侧站位的地面或净空异常")
    print(f"PASS  B1 两侧下口、北侧横廊和 {len(seen)} 个黑狐刷点连通。后厨高炉及站位符合配置。")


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
