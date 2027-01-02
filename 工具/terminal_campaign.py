"""Bake the Terminal 2.2 construction survey into the campaign resource.

Pass a checkout containing the 2.2 map as the first argument. No server or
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
sys.path.insert(0, str(MAPS / "工具/terminal"))
from metro_schem import read_schem
from fittings import fittings
from terminal_campaign_layout import fixtures, verify_routes
from terminal_encounters import encounters


def generate():
    doc = json.loads((BASE / "Terminal-施工坐标.json").read_text(encoding="utf-8-sig"))
    blocks, palette, _, _ = read_schem(
        BASE / "Terminal-1.21.1.schem", return_metadata=True
    )
    assert blocks.shape == (94, 736, 1056)
    points = doc["points"]
    zones = {zone["id"]: zone["rectanglesXZ"] for zone in doc["zones"]}

    def cell(x, y, z):
        return palette[blocks[y - 52, z, x]].split("[", 1)[0].removeprefix("minecraft:")

    edits = fixtures(points, doc["approaches"], cell)
    groups, walk = encounters(blocks, palette, zones, points, edits)
    plan = {
        "layout": "terminal-2.2",
        "anchor": points["spawn"],
        "minutes": 45,
        "boardingSeconds": 180,
        "actorCap": 26,
        # Independently rolled once per sector, shared by the party.
        "scavSurgePercent": 20,
        # One optional pocket per run. Project tuning, not the reference loot weight.
        "armoryCardPercent": 25,
        "points": points,
        "approaches": doc["approaches"],
        "blocks": {k: cell(*v) for k, v in points.items()},
        "zones": zones,
        "gates": doc["gates"],
        "grilles": doc["security"]["sallyGrillesXYZ"],
        "curtains": doc["security"]["seaGateCurtains"],
        "pool": doc["pump"]["volume"],
        "access": doc["pump"]["access"],
        "bundStairs": [
            leg for leg in doc["staircases"]
            if leg["width"] == 1 and leg["start"][1] == 65 and leg["end"][1] == 68
        ],
        "wire": [
            leg for leg in doc["staircases"]
            if leg["start"][0] == 365 and leg["end"][1] == 70
        ],
        "bosses": ["killa", "tagilla", "gluhar", "reshala", "sanitar"],
        "fixtures": edits,
        "fittings": fittings(campaign=True),
        "groups": groups,
    }
    verify_routes(plan, walk, cell)
    return plan


if __name__ == "__main__":
    generated = generate()
    # Compact number arrays while keeping each objective, zone and patrol separately reviewable.
    import re

    text = json.dumps(generated, ensure_ascii=False, indent=2)
    text = re.sub(
        r"\[\s*\d+(?:,\s*\d+)*\s*\]", lambda m: json.dumps(json.loads(m[0])), text
    )
    text = re.sub(
        r'\[\s*"[a-z_]+"(?:,\s*-?\d+){6}\s*\]', lambda m: json.dumps(json.loads(m[0])), text
    )
    assert json.loads(text) == generated
    OUTPUT.parent.mkdir(exist_ok=True, parents=True)
    OUTPUT.write_text(text + "\n", encoding="utf-8", newline="\n")
