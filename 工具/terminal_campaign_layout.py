"""Changes to the 2.1 terrain that only exist while a Terminal campaign owns it."""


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

    # The fixed search belongs on the street side of the hedge. The mesh below
    # separates the cage from the outer office, including its one-block side gap.
    point("aid", 904, 369, dz=1)
    point("key1", 893, 373)
    point("key2", 843, 305)
    point("key3", 754, 260, dz=-1)
    point("body", 765, 265)
    point("cage", 758, 265, dx=1)
    point("cage_side", 758, 269, dx=1)
    change("table", 754, 65, 260)
    for y in (65, 66):
        for z in (265, 269):
            change("cage", 758, y, z)
    for y in range(65, 69):
        change("seal", 750, y, 261)

    # Ten personal locker faces. The original barrel in front of x=753 is untouched.
    for i, x in enumerate((751, 752, 754, 755, 756, 757), 1):
        point(f"locker{i}", x, 261, dz=1)
    for i, x in enumerate(range(750, 754), 7):
        point(f"locker{i}", x, 271, dz=-1)
    # A broken window leads to the public side of the D3 reader only.
    for x in (642, 643):
        for z in (369, 370, 371):
            for y in (65, 66, 67):
                if cell(x, y, z) != "air":
                    change("window", x, y, z)
    point("mesh", 606, 335, dx=1)
    for z in (334, 335, 336):
        for y in (65, 66, 67):
            change("mesh", 606, y, z)
    point("sz6", 563, 222, dz=1)
    point("kit2", 440, 272, dz=1)
    point("kit3", 466, 291, dz=1)
    point("diagram", 268, 148, dx=1)
    for x, z in ((563, 222), (466, 291)):
        change("crate", x, 65, z)
    return edits


def verify_routes(plan, walk, cell):
    """Conservative same-floor regression, in unlocking order, for the 2.1 survey."""
    from collections import deque

    points = {**plan["points"], **plan["approaches"]}

    def foot(name):
        x, _, z = points[name]
        return x, z

    def flood(mask):
        origin = foot("spawn")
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
    open_gate("armory_lock")
    street = flood(walk)
    require(street, ["aid", "body", "key1", "key2", "key3", "cage", "cage_side"])
    lockers = [f"locker{i}" for i in range(1, 11)]
    if any(foot(k) in street for k in lockers):
        raise ValueError("armory lock bypass")
    open_fixture("cage")
    require(flood(walk), lockers + ["alpha1"])
    open_gate("armory_rear")
    office = flood(walk)
    require(office, ["card", "d3"])
    if foot("second") in office or (642, 368) not in office:
        raise ValueError("D3 window or card lock")
    open_gate("d3")
    require(flood(walk), ["second", "mesh"])
    open_fixture("mesh")
    require(flood(walk), ["heavy"] + [f"sz{i}" for i in range(1, 7)])
    open_gate("heavy")
    open_gate("pump_gate")
    require(flood(walk), ["kit", "kit2", "kit3", "diagram", "drain"] + [f"ep{i}" for i in range(1, 11)])
    for x, y, z in plan["grilles"]:
        if cell(x, y, z + 1) != "stone_pressure_plate" or cell(x, y, z + 2) != "iron_door":
            raise ValueError(("sally gate", x, z))
        walk[z, x] = walk[z + 2, x] = True
    require(flood(walk), ["fork", "evac"])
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
