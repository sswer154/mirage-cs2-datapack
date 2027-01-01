"""Changes to the 2.2 terrain that only exist while a Terminal campaign owns it."""

import numpy as np
from bounds import warehouse_mask
from plan import LOCKERS, MESH, SIDE_GATE


def fixtures(points, approaches, cell):
    edits = {}
    used = set()

    def change(kind, x, y, z):
        p = (x, y, z)
        if p in used:
            raise ValueError(p)
        used.add(p)
        edits.setdefault(kind, []).append({"at": list(p), "from": cell(*p)})

    def point(name, x, z, dx=0, dz=0, y=65):
        points[name] = [x, y, z]
        approaches[name] = [x + dx, y, z + dz]

    point("aid", 905, 374, dz=-1)
    point("key1", 893, 373)
    point("key2", 843, 305)
    point("key3", 754, 260, dz=1)
    point("body", 765, 261)
    point("start", 898, 371, dx=1)
    point("reader", 641, 362, dx=-1)
    for i, (x, z) in enumerate(((908, 374), (755, 268), (635, 354), (77, 549)), 1):
        point(f"note{i}", x, z, dz=1 if i == 3 else -1)
    # Keep a snapshot of both halves of every moving leaf. The D3
    # inner doors can close separately; neither opens the card reader.
    for y in (65, 66):
        change("start", 898, y, 371)
        for x in (627, 628):
            change("lobby", x, y, 358)
    x, y, z = SIDE_GATE
    for h in (y, y + 1):
        if cell(x, h, z) != "waxed_weathered_copper_door":
            raise ValueError("missing side gate beside shed 1")
        change("side", x, h, z)
    change("signal", 898, 67, 371)
    for i, (x, z, dx, dz) in enumerate(LOCKERS, 1):
        point(f"locker{i}", x, z, dx=dx, dz=dz)
    # A broken window leads to the public side of the D3 reader only.
    for x in (642, 643):
        for z in (369, 370, 371):
            for y in (65, 66, 67):
                if cell(x, y, z) != "air":
                    change("window", x, y, z)
    mx, my, mz = MESH
    point("mesh", mx, mz, dz=1, y=my)
    for x in range(mx - 1, mx + 2):
        for y in range(my, my + 3):
            if not cell(x, y, mz).startswith("iron_bars"):
                raise ValueError(("mesh panel", x, y, mz))
            change("mesh", x, y, mz)
    point("kit2", 440, 272, dz=1)
    point("kit3", 466, 291, dz=1)
    point("diagram", 269, 149, dz=-1)
    point("workshop", 270, 150, dz=1)
    change("crate", 466, 65, 291)
    return edits


def verify_routes(plan, walk, cell):
    """Conservative same-floor regression, in unlocking order, for the 2.2 survey."""
    from collections import deque

    points = {**plan["points"], **plan["approaches"]}

    def foot(name):
        x, _, z = points[name]
        return x, z

    def flood(mask, origin=None):
        if origin is None:
            origin = foot("spawn")
        if not mask[origin[1], origin[0]]:
            raise ValueError(("blocked start", origin))
        queue = deque([origin])
        seen = {origin}
        while queue:
            x, z = queue.popleft()
            for a, b in ((x + 1, z), (x - 1, z), (x, z + 1), (x, z - 1)):
                if (a, b) not in seen and mask[b, a]:
                    seen.add((a, b))
                    queue.append((a, b))
        return seen

    def require(seen, names):
        missing = [k for k in names if foot(k) not in seen]
        if missing:
            raise ValueError(("unreachable interactions", missing))

    def open_fixture(key):
        for row in plan["fixtures"][key]:
            x, y, z = row["at"]
            if y == 65:
                walk[z, x] = True

    def open_gate(key):
        (x, _, z), (u, _, v) = plan["gates"][key]
        walk[z:v + 1, x:u + 1] = True

    open_fixture("window")
    sealed = flood(walk)
    require(sealed, ["rations", "aid", "start", "note1"])
    if foot("key1") in sealed or foot("body") in sealed:
        raise ValueError("checkpoint bypass")
    open_fixture("start")
    street = flood(walk)
    require(street, ["body", "key1", "key2", "key3", "armory_a", "armory_c",
                     "armory_lock", "card", "reader", "d3"])
    lockers = [f"locker{i}" for i in range(1, 11)] + ["alpha1", "note2"]
    if any(foot(k) in street for k in lockers):
        raise ValueError("armory lock bypass")
    open_gate("armory_lock")
    office = flood(walk)
    require(office, lockers)
    if foot("second") in office or (642, 368) not in office:
        raise ValueError("D3 window or card lock")
    open_gate("d3")
    lobby = flood(walk)
    require(lobby, ["second", "note3"])
    if foot("mesh") in lobby:
        raise ValueError("exit hall bypass")
    open_fixture("lobby")
    # The unlocked pedestrian leaf at the first shed is a separate choice.
    # It must never be the only way to reach the charge or heavy gate.
    closed = flood(walk & ~warehouse_mask(walk.shape, margin=1), foot("second"))
    require(closed, ["heavy", *(f"sz{i}" for i in range(1, 7))])
    open_fixture("side")
    # Prove both outside routes including the return to the unopened
    # heavy door, even after expanding the three shed footprints by 1 m.
    charges = ["heavy", "mesh"] + [f"sz{i}" for i in range(1, 7)]
    tools = ["kit", "kit2", "kit3"]
    exterior = ~warehouse_mask(walk.shape, margin=1)
    for cut in (False, True):
        if cut:
            open_fixture("mesh")
        outside = flood(walk & exterior, foot("second"))
        require(outside, charges)
        civilian = next(g for g in plan["groups"] if g["id"] == "civilian1")
        route = [*civilian["spawn"], *civilian["paths"][0]]
        if any((x, z) not in outside for x, _, z in route):
            raise ValueError("office escape leads into an enclosed room")
        if any(foot(k) in outside for k in tools):
            raise ValueError("heavy bypass")
        # Adjacent 2x2 squares in the vehicle lane allow a pair to pass.
        feet = walk & exterior
        wide = feet & np.roll(feet, -1, 0) & np.roll(feet, -1, 1) & np.roll(feet, (-1, -1), (0, 1))
        if (499, 270) not in flood(wide, (614, 358)):
            raise ValueError(("single file freight road", cut))
    walk[270, 494] = True
    require(flood(walk), tools)
    open_gate("heavy")
    open_gate("pump_gate")
    require(flood(walk), tools + ["diagram", "workshop", "drain"] + [f"ep{i}" for i in range(1, 11)])
    for x, y, z in plan["grilles"]:
        if cell(x, y, z + 1) != "stone_pressure_plate" or cell(x, y, z + 2) != "iron_door":
            raise ValueError(("sally gate", x, z))
        walk[z, x] = walk[z + 2, x] = True
    yard = flood(walk & ~warehouse_mask(walk.shape))
    require(yard, ["fork", "evac", "note4"])
    # An apparently valid patrol can be generated in an enclosed room.
    # Check every ground-level post against the actual playable component.
    for group in plan["groups"]:
        if group["zone"] == "Z10":
            continue  # The pier uses its own lower apron beyond the ticket booth.
        for route in [group["spawn"], *group["paths"]]:
            for x, y, z in route:
                if y == 65 and (x, z) not in yard:
                    raise ValueError(("unreachable patrol", group["id"], x, y, z))
    # Cut the yard at the forklift, leaving just one lane open at a time.
    # Both bypasses must work without entering either central trigger sphere.
    for lo, hi in ((307, 350), (399, 439), (457, 532)):
        lane = walk.copy()
        lane[307:533, 265:268] = False
        lane[lo:hi + 1, 265:268] = walk[lo:hi + 1, 265:268]
        if lo != 399:
            for group in plan["groups"]:
                if group["id"] not in ("fork", "command"):
                    continue
                x, _, z = group["center"]
                r = group["radius"]
                for j in range(-r, r + 1):
                    width = int((r*r - j*j)**.5)
                    lane[z + j, x - width:x + width + 1] = False
        require(flood(lane), ["evac"])
