"""Build and verify the standalone Terminal harbor for Java Edition 1.21.1."""

import argparse
import hashlib
import json
import re
import sys
from pathlib import Path

import numpy as np
from bounds import CURTAINS, partition, seal, zone_records
from east import eastern_quarter
from facade import placards
from plan import (
    ACCESS,
    BERTHS,
    BOSS_STAND,
    CIVILIANS,
    CONTACTS,
    FAILURE,
    FOX,
    GARRISON,
    GATES,
    PERIMETER,
    POINTS,
    PUMP_DRIVES,
    SALLY,
    SCAV,
    SHAFT,
    pavement,
)
from plant import industrial_quarter
from rail import LINES
from support import detached
from survey import foundation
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
    for draw in (foundation, partition, eastern_quarter, industrial_quarter, intermodal, placards):
        draw(b)
    # Discard isolated fragments of the static underlay trimmed out by doors or passages.
    # Gameplay blocks must have support of their own.
    fragments, _groups = detached(b.blocks, b.palette)
    if len(fragments):
        types = {b.palette[int(k)] for k in b.blocks[59 - LOW :].ravel()[fragments]}
        if any(s not in b.base_palette for s in types):
            raise ValueError(("unsupported fixture", len(fragments), types - b.base_palette))
        b.blocks[59 - LOW :].ravel()[fragments] = 0
    seal(b)
    # Roof flashings and angled corners must not overwrite or hide painted lettering.
    for label, point, front, ink in b.sign_pixels:
        assert b.at(*point) == ink and b.at(*front) in ("air", "barrier"), ("hidden sign", label, point)
    return b


def make_plan(b, meta, sha):
    return {
        "format": "terminal-layout-v2.2",
        "survey": {
            "revision": "2.2",
            "sourcePixels": [2000, 1372],
            "legacyBlueprintPixelsPerBlock": 2.16,
            "legacyFit": "仅旧纸图按 2.16 像素/格估读。施工采用米制模型，旧图只供辨认地标。",
            "metresPerBlock": 1,
            "drawing": "1:1 港区方块底板，施工图上为 -Z，右为 +X",
            "worldSize": [W, D],
            "chunkGrid": [W // 16, D // 16],
            "northQuayDegrees": 15,
            "pumpDatum": [268, 65, 151],
            "pumpShellCenterXZ": [260, 171],
            "stationing": "保留模型泵站位置及排水面板。长槽、室内净空和坡道按玩家碰撞箱调整。",
        },
        "security": {
            "outlineXZ": PERIMETER,
            "seaGateCurtains": CURTAINS,
            "sallyGrillesXYZ": [(x, y, z - 2) for x, y, z in SALLY],
            "slotHeight": [65, 66],
            "pumpRelay": FAILURE,
            "zoneRule": "各区由闭区间 [x0,z0,x1,z1] 的并集定义。无重叠，港外与装饰船不分区。轮廓在 T9 收窄至实际坡道和甲板。",
        },
        "freight": {
            "containerColumns": ["centerX", "baseY", "centerZ", "length", "angleDegrees", "closed"],
            "containers": b.containers,
            "railcarTypes": ["tank", "gondola-long", "gondola-short", "hopper", "box", "sliding-door"],
            "railcarColumns": ["centerX", "baseY", "centerZ", "typeIndex"],
            "railcars": b.wagons,
            "loadersXYZ": b.loaders,
            "trackPolylinesXZ": LINES,
        },
        "schematic": {**meta, "file": SCHEM, "sha256": sha},
        "axes": {
            "order": "X,Y,Z",
            "horizontal": "X,Z",
            "north": "+X",
            "west": "-Z",
            "deckBlockY": 64,
            "lowerPier": {"boundsXZ": [126, 636, 349, 659], "deckBlockY": 63},
            "spawnFeet": ANCHOR,
            "seaBlockY": 59,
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
        "blockEntityCount": sum(int(np.count_nonzero(b.blocks == i)) for i, material in enumerate(b.palette)
                                if material.startswith("minecraft:barrel[")) + len(b.placards),
        "signs": [{"position": pos, "lines": lines} for pos, lines in b.placards.items()],
        "oneWayDoors": b.gates,
        "staircases": b.steps,
        "lightSamples": b.lighting,
        "gates": GATES,
        "pump": {
            "volume": SHAFT,
            "drivesXZ": PUMP_DRIVES,
            "drainLayers": [64, 63],
            "wetGratesY62": 31,
            "waterBlocks": 538,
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
            "fox": [
                {"group": g, "zone": k, "x": x, "y": pavement(x, z) + 1, "z": z, "count": n}
                for g, k, x, z, n in FOX
            ],
            "boss": {
                "zone": "Z08",
                "anchor": POINTS["fork"],
                "standingPosition": BOSS_STAND,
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
                "repairsTeam": [1, 1, 2],
                "repairPanels": [1, 2, 3, 4, 5],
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
        write_schem(
            path, fresh.blocks, fresh.palette, offset, anchor=ANCHOR, name="Terminal | Harbor v2.2"
        )
    vol, palette, origin, meta = read_schem(path, return_metadata=True)
    assert origin == offset and meta["minimum"] == (0, LOW, 0) and meta["maximum"] == (W - 1, HIGH, D - 1)
    assert palette == fresh.palette and np.array_equal(vol, fresh.blocks), "committed geometry differs"
    data = make_plan(fresh, meta, hashlib.sha256(path.read_bytes()).hexdigest())
    data["route"] = audit(vol, palette, data, detail=trace)
    text = json.dumps(data, indent=2, ensure_ascii=False) + "\n"
    # Keep each position on its own line, including the freight register.
    text = re.sub(r"\[\s*-?\d+(?:,\s*-?\d+)+\s*\]", lambda m: json.dumps(json.loads(m[0])), text)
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
