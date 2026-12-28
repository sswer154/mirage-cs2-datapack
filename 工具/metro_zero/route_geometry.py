# Static collision sanity check of the generated map. This deliberately does not simulate the MC runtime.
import hashlib
import itertools
import json
import sys
from collections import deque
from pathlib import Path

import numpy as np

work = Path.cwd()
source = work / "metro03.npz"
data = Path(sys.argv[1])
m = json.loads(data.read_text(encoding="utf8"))
v = np.load(source)
raw = v["voxels"]
x0, y0, z0 = map(int, v["origin"])
pal = v["palette"]
transparent = np.array(
    [str(i).split("[")[0] in ("minecraft:air", "minecraft:light", "minecraft:lever") for i in pal]
)
air = transparent[raw]
solid = ~air & ~np.array(["water[" in str(i) for i in pal])[raw]
landing = air & np.roll(air, -1, axis=0) & np.roll(solid, 1, axis=0)


def at(x, y, z):
    return int(raw[y - y0, z - z0, x - x0])


# Resolve click targets against the final voxel palette, not just the planned safehouse positions.
targets = set()
for point in m["interactions"]:
    x1, y1, z1, x2, y2, z2 = point["area"]
    found = set()
    for cell in itertools.product(range(x1, x2 + 1), range(y1, y2 + 1), range(z1, z2 + 1)):
        if str(pal[at(*cell)]).split("[")[0] in point["blocks"]:
            found.add(cell)
    assert found and not (targets & found), point
    targets.update(found)
print("Interaction zones", len(m["interactions"]), "clickable blocks", len(targets))


pts = {(int(x + x0), int(y + y0), int(z + z0)) for y, z, x in np.argwhere(landing) if -15 <= y + y0 <= 8}
g = {}
for x, y, z in pts:
    g[(x, y, z)] = [
        (x + dx, y + dy, z + dz)
        for dx, dz in ((1, 0), (-1, 0), (0, 1), (0, -1))
        for dy in (0, 1, -1)
        if (x + dx, y + dy, z + dz) in pts
    ]


def cells(box):
    return set(itertools.product(*(range(a, b + 1) for a, b in zip(box[:3], box[3:]))))


def flood(blocked, start=tuple(m["spawnOffset"])):
    seen = {start}
    q = deque([start])
    while q:
        p = q.popleft()
        for nxt in g[p]:
            if nxt in seen or nxt in blocked:
                continue
            seen.add(nxt)
            q.append(nxt)
    return seen


def square(p):
    return {(p[0] + dx, p[1], p[2] + dz) for dx in (-1, 0, 1) for dz in (-1, 0, 1)}


def center(box):
    return ((box[0] + box[3]) // 2, box[1], (box[2] + box[5]) // 2)


def gates(s, kind):
    return set().union(*(cells(b) for b in s.get(kind, [])))


stages = m["stages"]
closed = set()
obj = {d["id"]: d for d in m["destructibles"]}
for stage in stages:
    for b in stage.get("gates", []) + stage.get("entryGates", []):
        blocks = cells(b)
        assert not closed & blocks
        assert all(at(*p) == 0 for p in blocks)
        closed |= blocks
out = {
    "source": source.name,
    "geometry_sha256": hashlib.sha256(source.read_bytes()).hexdigest(),
    "config_sha256": hashlib.sha256(data.read_bytes()).hexdigest(),
    "gate_cells": len(closed),
    "rounds": [],
}
for ix, s in enumerate(stages):
    pre = flood(closed)
    arrival = cells(s["arrival"])
    ent = gates(s, "entryGates")
    barriers = set().union(
        *(
            cells(obj[key]["boxMin"] + obj[key]["boxMax"])
            for key in s.get("destructibleIds", [])
            if obj[key]["kind"] == "BARRICADE"
        )
    )
    target = tuple(s["teleportOffset"])
    if "arena" in s:
        assert target not in pre
        active = flood(closed | barriers, target)
        assert not active & arrival, "boss can reach corridor"
        assert not active & pre
    else:
        closed -= ent
        active = flood(closed | barriers)
    closed -= ent
    spawn = [tuple(k["pos"]) for k in s.get("portals", [])]
    wrong = [p for p in spawn if p not in active]
    shared = (
        [stages[ix + 1]["id"]]
        if s["type"] == "ESCAPE_RUN" and tuple(s["objectivePos"]) in cells(stages[ix + 1]["arrival"])
        else []
    )
    prior = [k["id"] for k in stages[ix + 1 :] if cells(k["arrival"]) & active and k["id"] not in shared]
    if shared:
        assert not any(tuple(p["pos"]) in active for p in stages[ix + 1]["portals"])
    arena = s.get("arena")
    trip = tuple(s["objectivePos"]) in active
    out["rounds"].append(
        {
            "stage": s["id"],
            "arrival_tiles": len(arrival & pre),
            "pads": len(active & square(target)),
            "waitpads": len(pre & square(center(s["arrival"]))) if arena else None,
            "objective": trip,
            "spawn_count": len(spawn),
            "missing_spawns": wrong,
            "premature": prior,
            "shared_exit_room": shared,
            "sealed_boss": bool(arena),
        }
    )
    print(
        ix + 1,
        s["id"],
        len(pre & arrival),
        len(square(target) & active),
        len(pre & square(center(s["arrival"]))) if arena else "-",
        trip,
        wrong,
        prior,
    )
    closed -= gates(s, "gates")
(work / "route_geometry.json").write_text(json.dumps(out, ensure_ascii=False, indent=2), encoding="utf8")
assert not closed
print("Total gate cells", out["gate_cells"], "spawns", sum(a["spawn_count"] for a in out["rounds"]))
assert all(
    a["arrival_tiles"] >= 4
    and a["pads"] >= 4
    and not a["missing_spawns"]
    and not a["premature"]
    and a["objective"]
    and a["waitpads"] in (None, 9)
    for a in out["rounds"]
)
