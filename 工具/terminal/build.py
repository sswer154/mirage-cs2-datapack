"""Build and verify the standalone Terminal harbor for Java Edition 1.21.1."""

import argparse
import hashlib
import json
import sys
from pathlib import Path

import numpy as np
from bounds import CURTAINS, seal, zone_records
from east import eastern_quarter
from plan import (
    ACCESS,
    BERTHS,
    CIVILIANS,
    CONTACTS,
    FAILURE,
    FOX,
    GARRISON,
    GATES,
    PERIMETER,
    POINTS,
    SALLY_Z,
    SCAV,
    SHAFT,
)
from plant import industrial_quarter
from terrain import landscape
from vessels import vessels
from walk import TOUCH, audit
from world import ANCHOR, HIGH, LOW, D, Port, W
from yard import intermodal

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
DEST = ROOT / "地图/终点站"
SCHEM = "Terminal-1.21.1.schem"
COORDS = "Terminal-施工坐标.json"
# Use the project's existing Sponge v3 implementation without forking the codec.
sys.path.insert(0, str(HERE.parent / "metro_zero"))
from metro_schem import read_schem, write_schem


def harbor():
    b = Port()
    for draw in (landscape, eastern_quarter, industrial_quarter, intermodal, vessels):
        draw(b)
    seal(b)
    # Roof flashings and angled corners must not overwrite or hide painted lettering.
    for label, point, front, ink in b.sign_pixels:
        assert b.at(*point) == ink and b.at(*front) in ("air", "barrier"), ("hidden sign", label, point)
    return b


def make_plan(b, meta, sha):
    return {
        "format": "terminal-layout-v2",
        "survey": {
            "sourcePixels": [2000, 1372],
            "pixelsPerBlock": 2.16,
            "worldSize": [W, D],
            "chunkGrid": [W // 16, D // 16],
            "northQuarterRunRise": [4, 1],
            "pumpDatum": [234, 65, 153],
            "pumpShellCenterXZ": [234, 151],
            "stationing": "测点位于泵池 X=234 一侧的栏杆，外墙中心向 -Z 调整 2 格以容纳开关和楼梯。",
        },
        "security": {
            "outlineXZ": PERIMETER,
            "seaGateCurtains": CURTAINS,
            "sallyGrilleZ": SALLY_Z - 2,
            "slotHeight": [65, 66],
            "pumpRelay": FAILURE,
            "zoneRule": "各区由闭区间 [x0,z0,x1,z1] 的并集定义。无重叠，港外与装饰船不分区。轮廓在 T9 收窄至实际坡道和甲板。",
        },
        "freight": {
            "containerLWH": [12, 3, 3],
            "containerBasesXYZAxis": b.containers,
            "railcarLWH": [15, 3, 4],
            "railcarBasesXYZ": b.wagons,
            "tracksZ": [343, 350, 357, 364],
        },
        "schematic": {**meta, "file": SCHEM, "sha256": sha},
        "axes": {
            "order": "X,Y,Z",
            "horizontal": "X,Z",
            "north": "+X",
            "west": "-Z",
            "deckBlockY": 64,
            "spawnFeet": ANCHOR,
            "seaBlockY": 62,
        },
        "zones": zone_records(),
        "buildings": b.sites,
        "berths": BERTHS,
        "ships": b.ships,
        "cranes": b.cranes,
        "tanks": b.tanks,
        "points": POINTS,
        "approaches": TOUCH,
        "doors": b.doors,
        "oneWayDoors": b.gates,
        "staircases": b.steps,
        "lightSamples": b.lighting,
        "gates": GATES,
        "pump": {
            "volume": SHAFT,
            "drainLayers": [63, 62, 61, 60],
            "access": ACCESS,
        },
        "referenceOnly": {
            "enabled": False,
            "campaignVersion": "1.0",
            "encounterNotes": CONTACTS,
            "declaredFoxes": 34,
            "listedFoxes": sum(row[-1] for row in FOX),
            "plannedFoxes": sum(row[-1] for row in FOX),
            "note": "按 v1.0 的十组明细合计 36 人。双仓 2+2，T5/T7 为同组 2+1。保留战役布防，不在独立存档刷怪。",
            "fox": [{"group": g, "zone": k, "x": x, "z": z, "count": n} for g, k, x, z, n in FOX],
            "boss": {
                "zone": "Z08",
                "anchor": POINTS["fork"],
                "poolSize": 5,
                "groups": 1,
                "weights": [1, 1, 1, 1, 1],
                "candidates": ["Killa", "Tagilla", "Glukhar", "Reshala", "Sanitar"],
            },
            "rules": {
                "party": [1, 3],
                "singleLife": True,
                "revive": False,
                "keepEvidence": True,
                "evacSeconds": 180,
                "heavy": ["SZ-1", "strength", "pair"],
                "repairsSolo": 1,
                "repairsTeam": [1, 3],
                "doorCard": "BD",
                "evidenceAtExit": "Alpha-1",
                "shareKeyItems": True,
                "onDeath": "spectate-or-leave",
                "squadWipe": "fail",
                "onEnd": "restore-loadout",
                "unassistedRepair": {"success": 0.1, "failureDamagePerArm": 10},
                "activeZoneRadius": 1,
                "activeAiTarget": [20, 30],
                "mortarWarningSeconds": [1.5, 2],
                "friendlyFire": "RUAF and civilian provoke RUAF in their zone",
                "weather": "midnight rain",
                "ambient": ["mortar", "wire", "out-of-bounds"],
            },
            "garrison": GARRISON,
            "civilian": CIVILIANS,
            "scav": SCAV,
        },
    }


def build(folder, check=False, trace=None):
    fresh = harbor()
    offset = tuple(v - w for v, w in zip((0, LOW, 0), ANCHOR))
    path = folder / SCHEM
    if not check:
        write_schem(path, fresh.blocks, fresh.palette, offset, anchor=ANCHOR, name="Terminal | Harbor v2")
    vol, palette, origin, meta = read_schem(path, return_metadata=True)
    assert origin == offset and meta["minimum"] == (0, LOW, 0) and meta["maximum"] == (W - 1, HIGH, D - 1)
    assert palette == fresh.palette and np.array_equal(vol, fresh.blocks), "committed geometry differs"
    data = make_plan(fresh, meta, hashlib.sha256(path.read_bytes()).hexdigest())
    data["route"] = audit(vol, palette, data, detail=trace)
    text = json.dumps(data, indent=2, ensure_ascii=False) + "\n"
    if check:
        assert json.loads(text) == json.loads((folder / COORDS).read_text("utf-8")), "coordinates differ"
    else:
        (folder / COORDS).write_text(text, encoding="utf-8", newline="\n")
    print(path, data["schematic"]["sha256"])
    print(f"{vol.size:,} cells, {np.count_nonzero(vol):,} non-air, {len(palette)} block states")
    print("route", [(row["step"], row["blocks"]) for row in data["route"]])
    return data


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", type=Path, default=DEST)
    parser.add_argument("--check", action="store_true", help="read-only comparison to the frozen files")
    parser.add_argument("--trace", type=Path, help="write a separate walk log for the local test server")
    args = parser.parse_args()
    build(args.out, args.check, args.trace)
