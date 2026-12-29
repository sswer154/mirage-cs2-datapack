"""Build and verify the standalone Terminal harbor for Java Edition 1.21.1."""

import argparse
import hashlib
import json
import sys
from pathlib import Path

import numpy as np
from east import eastern_quarter
from plan import BERTHS, CIVILIANS, FOX, GARRISON, GATES, POINTS, SCAV, SHAFT, ZONES
from plant import industrial_quarter
from terrain import landscape
from vessels import vessels
from walk import TOUCH, audit
from world import ANCHOR, LOW, Port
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
    return b


def make_plan(b, meta, sha):
    return {
        "format": "terminal-layout-v1",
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
        "zones": [
            {"id": key, "name": name, "min": (x, y, z), "max": (u, v, w)}
            for key, name, x, z, u, w, y, v in ZONES
        ],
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
            "access": [[180, 60, 136], [180, 62, 138]],
        },
        "referenceOnly": {
            "enabled": False,
            "declaredFoxes": 34,
            "listedFoxes": sum(row[3] for row in FOX),
            "note": "原表十组。双仓库分列两处。保留图上标记，数量待确认。位置供布防参考，未作实体出生点使用。",
            "fox": [{"zone": k, "x": x, "z": z, "count": n} for k, x, z, n in FOX],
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
        write_schem(path, fresh.blocks, fresh.palette, offset, anchor=ANCHOR, name="Terminal | Port 02")
    vol, palette, origin, meta = read_schem(path, return_metadata=True)
    assert origin == offset and meta["minimum"] == (0, LOW, 0) and meta["maximum"] == (639, 92, 399)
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
