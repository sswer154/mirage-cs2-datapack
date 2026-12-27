"""Navigation checks for Metro Zero's 400×240 five-act layout.

The terrain is the authority for collision and stairs. These functions describe
the contractual destinations and temporary gates, never a synthetic floor.
"""

from __future__ import annotations

import argparse
import json
import math
from itertools import pairwise
from pathlib import Path

VECTORS = {"e": (1, 0, 0), "w": (-1, 0, 0), "n": (0, 0, -1), "s": (0, 0, 1)}


def _gate(name, bounds, direction):
    a, b = bounds
    lo = list(map(min, a, b))
    hi = list(map(max, a, b))
    step = VECTORS[direction]
    axis = 0 if step[0] else 2
    if lo[axis] != hi[axis] or hi[1] <= lo[1]:
        raise ValueError(f"{name} needs a thin vertical portal perpendicular to {direction}")
    width = hi[2 - axis] - lo[2 - axis] + 1
    if not 3 <= width <= 64:
        raise ValueError(f"{name} has width {width}")
    centre = [(x + y) // 2 for x, y in zip(lo, hi)]
    centre[1] = lo[1]
    return ([x - d for x, d in zip(centre, step)], [x + d for x, d in zip(centre, step)], width)


def make_plan(source):
    points = dict(source["points"])
    points.update({"spawn_" + k: v for k, v in source["spawn"].items()})
    gates = source["gates"]
    directions = source["gateDirections"]
    portal = {k: _gate(k, v, directions[k]) for k, v in gates.items()}
    all_closed = list(portal)
    cases = []
    minimum = source["origin"]
    maximum = [v + n - 1 for v, n in zip(minimum, source["size"])]
    if list(source["max"]) != maximum:
        raise ValueError("plan maximum does not match origin and dimensions")
    for name, value in points.items():
        if len(value) != 3 or not all(
            type(q) is int and lo <= q <= hi for lo, q, hi in zip(minimum, value, maximum)
        ):
            raise ValueError(f"invalid {name}: {value}")

    def check(key, start, end, width=1, **extra):
        cases.append({"id": key, "start": start, "end": end, "width": width, **extra})

    # Independent paths in both directions. The wide route must not require
    # walking out of a section and re-entering it elsewhere.
    check("campaign.main", "start", "archon", 3)
    check("campaign.reverse", "archon", "start", 3)
    prev, entry = "start", "start"
    for key, (before, after, width) in portal.items():
        check(f"sector.{prev}.{key}", entry, before, 3)
        check("gate." + key + ".open", before, after, width, max=2, air_box=key, strict_air=True)
        prev, entry = key, after
    check(f"sector.{prev}.archon", entry, "archon", 3)

    # Nominal stair widths and slopes in each direction; do not accept a
    # longer detour around a reversed or broken staircase.
    for key, (a, b) in source["landings"].items():
        width = source["stairWidths"][key]
        for label, lo, hi in (("forward", a, b), ("reverse", b, a)):
            x, y, z = lo
            u, v, w = hi
            check(
                f"stairs.{key}.{label}",
                lo,
                hi,
                width,
                max=abs(x - u) + abs(z - w),
                rise=max(v - y, 0),
                descent=max(y - v, 0),
            )
    # The planned links have broad mouths but may contain rails at the
    # sides. Require three clear lanes and report their nominal width too.
    for key, x, z, u, w, y, _ in source["links"]:
        vertical = key in {"yard", "dam", "tunnel"} or key.startswith("service_")
        a, b = [(x + u) // 2, y, z], [(x + u) // 2, y, w]
        nominal = u - x + 1
        if not vertical:
            a, b = [x, y, (z + w) // 2], [u, y, (z + w) // 2]
            nominal = w - z + 1
        if a == b:
            continue
        check(f"link.{key}", a, b, 3, max=abs(u - x) if not vertical else abs(w - z), audit_width=nominal)

    # At all gates the two local sides, and the global campaign, must be
    # separated by a single runtime plug. Check near/far are not destroyed.
    for key, (before, after, _) in portal.items():
        close = [key]
        check(f"gate.{key}.near", "start", before, 3, closed=close, audit_width=0)
        check(f"gate.{key}.far", after, "archon", 3, closed=close, audit_width=0)
        check(f"gate.{key}.sealed", before, after, closed=close, expect=False, audit_width=0)
        check(f"gate.{key}.global", "start", "archon", closed=close, expect=False, audit_width=0)

    # Keep every gate closed for local checks so an accidentally isolated
    # spawn or object cannot pass via another phase. Solid objectives may
    # be reachable at hand distance. Entity spawns must be exact positions.
    groups = [
        ("start", "street road_barrel"),
        ("G01", "square plaza_nest"),
        ("G02", "ticket barrel breach"),
        ("G03", "local_shop mall mall_nest"),
        ("G04", "split platform maintenance nest join"),
        ("G05", "grid power defend"),
        ("G06", "s2 turn siding yard_barrel"),
        ("G07", "freight freight_n freight_s"),
        ("G08", "pitSafe"),
        ("IN09", "butcher"),
        ("G09", "pump pumpNest"),
        ("G10", "filter filterNest"),
        ("G11", "locks lockGrid lockSwitch"),
        ("G12", "drainSafe"),
        ("IN13", "drainIn chill purge valve drainOut quarantine"),
        ("G13", "ward wardCryo"),
        ("G14", "incubator hatch_n hatch_s"),
        ("G15", "s3 heavy"),
        ("IN16", "archon pylonN pylonS"),
    ]
    props = set(
        (
            "road_barrel plaza_nest ticket barrel local_shop mall_nest nest power grid "
            "yard_barrel freight_n freight_s pumpNest filterNest lockGrid lockSwitch "
            "chill purge valve wardCryo hatch_n hatch_s heavy pylonN pylonS"
        ).split()
    )
    checked = {"clock", "start"}  # clock is a high ornamental landmark, never a foot position.
    for group, targets in groups:
        start = "start" if group == "start" else portal[group][1]
        for target in targets.split():
            if target not in points:
                raise ValueError("point missing: " + target)
            checked.add(target)
            check(
                "reach." + target,
                start,
                target,
                closed=all_closed,
                end_radius=2.5 if target in props else 0,
                audit_width=0,
            )
    if checked != set(source["points"]):
        raise ValueError("unmapped landmarks: " + str(checked ^ set(source["points"])))
    anchors = {
        "hall": "breach",
        "service": "maintenance",
        "power": "defend",
        "depot": "butcher",
        "archon": "archon",
        "vent": "drainOut",
    }
    for name in source["spawn"]:
        zone = name.rsplit("_", 1)[0]
        target = anchors.get(zone, zone)
        if target not in points:
            raise ValueError(f"no target for spawn {name}")
        check("spawn." + name, "spawn_" + name, target, closed=all_closed, audit_width=0)

    # Disjoint alternatives on the platform and the lower service floor.
    sx, sy, sz = points["split"]
    jx, jy, jz = points["join"]
    mx, my, mz = points["maintenance"]
    land = source["landings"]["serviceIn"]
    neck = (land[0][2] + land[1][2]) // 2
    block_service = [[sx - 6, my - 1, neck], [jx + 6, sy + 1, neck]]
    block_platform = [[mx, my - 1, minimum[2]], [mx, sy + 1, neck - 1]]
    check(
        "branch.platform",
        "split",
        "join",
        3,
        avoid=[block_service],
        min=abs(jx - sx),
        max=abs(jx - sx) + 38,
        rise=0,
        descent=0,
    )
    check(
        "branch.service",
        "split",
        "join",
        3,
        avoid=[block_platform],
        min=abs(jx - sx) + 2 * (neck - sz),
        max=abs(jx - sx) + 76,
        rise=sy - my,
        descent=sy - my,
    )
    check("branch.service.access", "split", "maintenance", 3, avoid=[block_platform])
    check("branch.service.escape", "maintenance", "join", 3, avoid=[block_platform])
    check("branch.no_third_route", "split", "join", avoid=[block_service, block_platform], expect=False)

    # The first leg travels south, then the long canal runs east. All four
    # bridges cross N/S. Keep the dry fork/merge areas open at both ends.
    drain = source["drain"]
    height = drain["y"]
    extent = math.ceil(drain["radius"]) + 5
    span = drain["walk"]
    bridge_width = drain.get("bridgeWidth", 5)

    def box(x0, z0, x1, z1):
        return [[x0, height - 1, max(minimum[2], z0)], [x1, height + 1, min(maximum[2], z1)]]

    keep_north, keep_south, full_cuts = [], [], []
    for i, (x, z) in enumerate(drain["bridges"], 1):
        low, high = [x, height, z - span], [x, height, z + span]
        check(f"bridge.{i}.cross", low, high, bridge_width, max=2 * span, rise=0, descent=0)
        keep_north.append(box(x, z, x, z + extent))
        keep_south.append(box(x, z - extent, x, z))
        full_cuts.append(box(x, z - extent, x, z + extent))
    stripe = []
    dx = points["drainOut"][0] - points["drainIn"][0]
    dz = points["drainOut"][2] - points["drainIn"][2]
    for (x0, z0), (x1, z1) in pairwise(drain["spine"]):
        if x0 >= x1:
            continue
        for x in range(x0, x1):
            if points["drainIn"][0] + 6 <= x <= points["drainOut"][0] - 6:
                z = round(z0 + (z1 - z0) * (x - x0) / (x1 - x0))
                stripe.append(box(x, z, x, z))
    for side, avoid in (("north", keep_north), ("south", keep_south)):
        check(
            f"bank.{side}",
            "drainIn",
            "drainOut",
            3,
            avoid=avoid + stripe,
            min=abs(dx) + abs(dz),
            max=abs(dx) + abs(dz) + 115,
            rise=0,
            descent=0,
        )
    for i, cut in enumerate(full_cuts, 1):
        check(f"drain.no_skip.{i}", "drainIn", "drainOut", avoid=[cut], expect=False, audit_width=0)

    # Three-wide flanks outside a temporary central boss footprint.
    for actor, room, offset in (("butcher", "depot", 12), ("archon", "reactor", 15)):
        x, y, z = points[actor]
        _, low, _, high, _ = source["rooms"][room]
        for side, a, b in (("north", z - 4, high + 2), ("south", low - 2, z + 4)):
            check(
                f"flank.{actor}.{side}",
                [x - offset, y, z],
                [x + offset, y, z],
                3,
                avoid=[[[x - 4, y - 3, a], [x + 4, y + 5, b]]],
                max=2 * offset + 42,
            )

    return {
        "origin": source["origin"],
        "size": source["size"],
        "points": points,
        "gates": gates,
        "cases": cases,
        "layout": "plan02",
        "boundary_origin": "start",
    }


HERE = Path(__file__).parent


def main():
    p = argparse.ArgumentParser()
    p.add_argument(
        "source", nargs="?", default=HERE.parents[1] / "地图" / "0号封锁线" / "MetroZero-施工坐标.json"
    )
    p.add_argument("--out", default=Path("metro03_checks.json"))
    args = p.parse_args()
    config = make_plan(json.loads(Path(args.source).read_text(encoding="utf-8-sig")))
    Path(args.out).write_text(json.dumps(config, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    print(f"{len(config['cases'])} navigation checks generated.")


if __name__ == "__main__":
    main()
