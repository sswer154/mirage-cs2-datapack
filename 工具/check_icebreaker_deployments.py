"""核对破冰船 V3 投影内三个预设的站位、首段巡逻和事件设施。只读，使用 Python 标准库。"""
import argparse
from collections import deque
import json
from pathlib import Path

from check_icebreaker_gates import read_schematic, lookup

ROOT = Path(__file__).resolve().parents[1] / "数据包/cs2_bomb_datapack/data/cs2/icebreaker"
FLOORS = {
    "cyan_terracotta", "polished_andesite", "smooth_quartz", "smooth_stone",
    "waxed_oxidized_cut_copper", "waxed_cut_copper", "gray_concrete", "light_gray_concrete",
    "sea_lantern", "birch_planks", "cyan_wool", "blue_wool", "spruce_planks", "gray_wool",
    "stripped_oak_wood", "white_concrete", "gray_terracotta",
}


def check(doc, data, config, lighting=None):
    zones = {z["zoneId"]: z for z in data["botZones"]}
    points = set()
    for zone in zones.values():
        left, _, front = zone["aabb"]["min"]
        right, _, back = zone["aabb"]["max"]
        for y in {spawn["feet"][1] for spawn in zone["spawns"]}:
            points.update((x, h, z) for x in range(left, right + 1) for z in range(front, back + 1)
                          for h in range(y - 1, y + 2))
    fixtures = [(tuple(config["relay"]), "cartography_table")]
    fixtures.extend((tuple(t), "blast_furnace") for t in config["breakers"])
    outage = set(map(tuple, config["lamps"]))
    if len(outage) != len(config["lamps"]) or not 0 < len(outage) <= 384:
        raise ValueError("停电灯位重复或数量越界")
    lamps = set()
    if lighting and lighting["enabled"]:
        for area in ("engine", "deck", "bend"):
            for kind in ("Dim", "Beacons"):
                for p in map(tuple, lighting[area + kind]):
                    if p in lamps or (p in outage) != (area == "engine" and kind == "Dim"):
                        raise ValueError(f"常态与停电灯位冲突 {p}")
                    lamps.add(p)
    lamps.update(outage)
    points.update(lamps)
    points.update(cell for cell, _ in fixtures)
    states = lookup(doc, (0, 55, 0), points)
    cells = {p: block.split("[")[0].removeprefix("minecraft:") for p, block in states.items()}
    for pos in lamps:
        if cells.get(pos) not in {"sea_lantern", "ochre_froglight"} and not (
                cells.get(pos) == "waxed_copper_bulb" and "lit=true" in states[pos]):
            raise ValueError(f"灯具不符 {pos} 实际 {states.get(pos)}")
    for pos, block in fixtures:
        if cells.get(pos) != block:
            raise ValueError(f"事件设施不符 {pos} 预计 {block} 实际 {cells.get(pos)}")

    def clear(pos):
        x, y, z = pos
        return (cells.get((x, y - 1, z)) in FLOORS and cells.get(pos) == "air"
                and cells.get((x, y + 1, z)) == "air")

    for (x, y, z), block in fixtures:
        if not any(clear((x + i, y - h, z + k))
                for i, k in [(1, 0), (-1, 0), (0, 1), (0, -1)] for h in (0, 1)):
            raise ValueError(f"开关无法从相邻位置使用 {(x, y, z)}")

    def connected(a, b, sector, boss=False):
        (x0, _, z0), (x1, _, z1) = sector["aabb"]["min"], sector["aabb"]["max"]
        seen, queue = set(), deque([a])
        while queue:
            cell = x, y, z = queue.popleft()
            if cell in seen or not (x0 <= x <= x1 and z0 <= z <= z1) or not clear(cell):
                continue
            if boss and 80 <= y <= 83 and ((10 <= x <= 12 and 36 <= z <= 71)
                                           or (10 <= x <= 21 and 33 <= z <= 36)):
                continue
            if sector["zoneId"] == "BotZoneKorr_t2" and (y != 68 or z > -92):
                continue
            if cell == b:
                return
            seen.add(cell)
            queue.extend([(x + 1, y, z), (x - 1, y, z), (x, y, z - 1), (x, y, z + 1)])
        raise ValueError(f"{sector['zoneId']} 同层路径不通 {a} → {b}")

    total = 0
    for name, zone in zones.items():
        presets = config["zones"][name]
        if presets["original"] != [s["feet"] for s in zone["spawns"]]:
            raise ValueError(f"需更新原始点位 {name}")
        for key in ("forward", "deep", "cross"):
            for spawn, row in zip(zone["spawns"], presets[key], strict=True):
                pos = x, y, z = tuple(row[:3])
                wedge = spawn["role"] == "wedge"
                connected(tuple(spawn["feet"]), pos, zone, wedge)
                if len(row) == 6:
                    connected(pos, (row[4], y, row[5]), zone, wedge)
                total += 1
    bend = zones["BotZoneKorr_t2"]
    last = tuple(bend["spawns"][2]["feet"])
    for stop in config["convoyPath"]:
        connected(last, tuple(stop), bend)
        last = tuple(stop)
    print(f"通过 {len(zones)} 战区，{total} 个预设点位，{len(fixtures)} 个交互点、{len(lamps)} 个灯位及运输路线")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("schematic", type=Path)
    parser.add_argument("--data", type=Path, default=ROOT, help="原始坐标下的 icebreaker 配置目录")
    args = parser.parse_args()
    lighting = args.data / "lighting.json"
    check(read_schematic(args.schematic), json.loads((args.data / "raid_v3.json").read_text("utf-8-sig")),
          json.loads((args.data / "encounters.json").read_text("utf-8-sig")),
          json.loads(lighting.read_text("utf-8-sig")) if lighting.exists() else None)
