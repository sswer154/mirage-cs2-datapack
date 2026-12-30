"""Bake the Terminal 2.1 construction survey into the campaign resource.

Pass a checkout containing the 2.1 map as the first argument. No server or
Minecraft installation is accessed. Coordinates remain in survey space.
"""

import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
MAPS = Path(sys.argv[1]) if len(sys.argv) > 1 else ROOT
BASE = MAPS / "地图/终点站"
OUTPUT = ROOT / "数据包/cs2_bomb_datapack/data/cs2/terminal/campaign.json"
sys.path.insert(0, str(MAPS / "工具/metro_zero"))
from metro_schem import read_schem


def generate():
    doc = json.loads((BASE / "Terminal-施工坐标.json").read_text(encoding="utf-8-sig"))
    blocks, palette, _, _ = read_schem(
        BASE / "Terminal-1.21.1.schem", return_metadata=True
    )
    assert blocks.shape == (94, 736, 1056)
    plan = doc["referenceOnly"]
    points = doc["points"]
    zones = {zone["id"]: zone["rectanglesXZ"] for zone in doc["zones"]}

    def cell(x, y, z):
        return palette[blocks[y - 52, z, x]].split("[", 1)[0].removeprefix("minecraft:")

    def zone_at(x, z):
        for key, rectangles in zones.items():
            if any(a <= x <= c and b <= z <= d for a, b, c, d in rectangles):
                return key
        return None

    occupied = []
    floors = {
        "andesite",
        "stone",
        "polished_andesite",
        "gray_concrete",
        "light_gray_concrete",
        "blue_concrete",
        "smooth_stone",
        "gray_terracotta",
        "gravel",
        "tuff",
        "moss_block",
        "yellow_concrete",
        "black_concrete",
        "red_concrete",
        "spruce_planks",
        "polished_deepslate",
        "brown_terracotta",
        "stone_bricks",
        "white_concrete",
    }

    def clear(x, y, z):
        return (
            cell(x, y - 1, z) in floors
            and cell(x, y, z) == "air"
            and cell(x, y + 1, z) == "air"
        )

    def place(x, y, z, count, zone):
        # No actor may start embedded in a container, on a handrail, or in front of a task prop.
        candidates = []
        for a in range(x - 19, x + 20):
            for b in range(z - 19, z + 20):
                if min((a - u) ** 2 + (b - w) ** 2 for u, _, w in points.values()) < 8:
                    continue
                for level in (y, y - 1, y + 1):
                    if not clear(a, level, b) or zone_at(a, b) != zone:
                        continue
                    if (
                        sum(
                            clear(a + i, level, b + j)
                            for i, j in ((1, 0), (-1, 0), (0, 1), (0, -1))
                        )
                        < 3
                    ):
                        continue
                    candidates.append(
                        ((a - x) ** 2 + (b - z) ** 2 + abs(level - y) * 6, a, level, b)
                    )
                    break
        result = []
        for _, a, level, b in sorted(candidates):
            if any((a - u) ** 2 + (b - w) ** 2 < 16 for u, _, w in occupied):
                continue
            result.append([a, level, b])
            occupied.append(result[-1])
            if len(result) == count:
                return result
        raise ValueError((x, y, z, zone, count, result))

    groups = []
    boss = plan["boss"]
    center = boss["standingPosition"]
    groups.append(
        {
            "id": "command",
            "faction": "boss",
            "zone": "Z08",
            "center": boss["anchor"],
            "spawn": place(*center, 7, "Z08"),
        }
    )
    for n, node in enumerate(plan["fox"]):
        center = [node[key] for key in "xyz"]
        groups.append(
            {
                "id": node["group"],
                "faction": "fox",
                "zone": node["zone"],
                "center": center,
                "spawn": place(*center, node["count"], node["zone"]),
            }
        )
    for name in ("garrison", "civilian", "scav"):
        for i, (x, z) in enumerate(plan[name], 1):
            zone = zone_at(x, z)
            center = [x, 65, z]
            groups.append(
                {
                    "id": f"{name}{i}",
                    "faction": name,
                    "zone": zone,
                    "center": center,
                    "spawn": place(*center, 1, zone),
                }
            )

    assert len(occupied) == 62
    assert sum(len(g["spawn"]) for g in groups if g["faction"] == "fox") == 36
    assert len({g["id"] for g in groups if g["faction"] == "fox"}) == 10
    return {
        "layout": "terminal-2.1",
        "anchor": points["spawn"],
        "minutes": 45,
        "boardingSeconds": 180,
        "actorCap": 26,
        "points": points,
        "approaches": doc["approaches"],
        "blocks": {k: cell(*v) for k, v in points.items()},
        "zones": zones,
        "gates": doc["gates"],
        "grilles": doc["security"]["sallyGrillesXYZ"],
        "curtains": doc["security"]["seaGateCurtains"],
        "pool": doc["pump"]["volume"],
        "access": doc["pump"]["access"],
        "wire": [doc["staircases"][i] for i in (1, 2)],
        "bosses": ["killa", "tagilla", "gluhar", "reshala", "sanitar"],
        "groups": groups,
    }


if __name__ == "__main__":
    generated = generate()
    # Compact number arrays while keeping each objective, zone and patrol separately reviewable.
    import re

    text = json.dumps(generated, ensure_ascii=False, indent=2)
    text = re.sub(
        r"\[\s*\d+(?:,\s*\d+)*\s*\]", lambda m: json.dumps(json.loads(m[0])), text
    )
    assert json.loads(text) == generated
    OUTPUT.parent.mkdir(exist_ok=True, parents=True)
    OUTPUT.write_text(text + "\n", encoding="utf-8", newline="\n")
