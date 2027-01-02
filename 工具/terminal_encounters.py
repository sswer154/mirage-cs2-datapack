"""Plan foot patrols on the 2.2 survey. No server-side map scan or path flood."""

from collections import deque
from functools import lru_cache

import numpy as np
from bounds import warehouse_mask
from walk import Walking


def encounters(blocks, palette, zones, points, edits):
    sector = np.zeros(blocks.shape[1:], dtype=np.uint8)
    for key, rectangles in reversed(zones.items()):
        for x, z, u, v in rectangles:
            sector[z:v + 1, x:u + 1] = int(key[1:])
    names = [s.split("[")[0].removeprefix("minecraft:") for s in palette]
    clear = np.array([n in {"air", "rail", "short_grass", "white_carpet",
                            "spruce_door", "heavy_weighted_pressure_plate", "stone_pressure_plate"} for n in names])
    ground = np.array([
        n not in {"air", "barrier", "water", "rail", "iron_bars", "cobweb", "lantern",
                  "ladder", "chain", "short_grass", "lightning_rod"}
        and not n.endswith(("_slab", "_stairs", "_wall", "_door", "_leaves", "_fence"))
        for n in names
    ])

    @lru_cache
    def floor(y):
        walk = clear[blocks[y - 52]] & clear[blocks[y - 51]] & ground[blocks[y - 53]] & (sector > 0)
        for cells in edits.values():
            for change in cells:
                x, h, z = change["at"]
                if y <= h <= y + 1:
                    walk[z, x] = False
        return walk

    # Do not seed a flood inside a large closed building: a perfectly
    # connected set of 90 floor cells can still be on the wrong side.
    outside = ~warehouse_mask(sector.shape)
    groups = []
    occupied = []

    def neighbors(x, z):
        return (x + 1, z), (x - 1, z), (x, z + 1), (x, z - 1)

    def wave(name, side, phase, area, size, source, contact, radius=62, delay=0, y=65):
        # Start at a lane, never at the prospective spawn. Standing clearance
        # alone admitted enclosed stalls and the wrong side of locked doors.
        walk = floor(y)
        if y == 65:
            walk = walk & outside
        if name == "screening":
            indoor = np.zeros_like(walk)
            indoor[182:199, 765:792] = True
            walk &= indoor
        cx, cz = contact
        sx, sz = source
        options = sorted(((x - cx)**2 + (z - cz)**2, x, z)
                         for x in range(cx - 10, cx + 11) for z in range(cz - 10, cz + 11)
                         if walk[z, x] and sector[z, x] == area)
        seen = set()
        for _, x0, z0 in options:
            if (x0, z0) in seen:
                continue
            q = deque([(x0, z0, 0)])
            parent = {(x0, z0): None}
            while q:
                x, z, d = q.popleft()
                if d == 56:
                    continue
                for a, b in neighbors(x, z):
                    if (a, b) not in parent and walk[b, a] and sector[b, a] == area:
                        parent[a, b] = (x, z)
                        q.append((a, b, d + 1))
            if len(parent) >= 90:
                break
            seen.update(parent)
        else:
            raise ValueError(("no contact lane", name, area, contact))

        slots, paths = [], []
        for _, x, z in sorted(((x - sx)**2 + (z - sz)**2, x, z) for x, z in parent):
            if (x, z) == (x0, z0) or sum(walk[b, a] for a, b in neighbors(x, z)) < 3:
                continue
            if names[blocks[y - 52, z, x]] != "air" or names[blocks[y - 51, z, x]] != "air":
                continue
            if any((x - a)**2 + (z - b)**2 < 9 for a, _, b in points.values()):
                continue
            if any((x - a)**2 + (z - b)**2 < 16 for a, _, b in occupied):
                continue
            route = []
            pos = parent[x, z]
            while pos:
                route.append([pos[0], y, pos[1]])
                pos = parent[pos]
            slots.append([x, y, z])
            occupied.append(slots[-1])
            paths.append(route[7:-1:8] + [route[-1]])
            if len(slots) == size:
                break
        if len(slots) != size:
            raise ValueError(("invalid squad", name, slots))
        groups.append(dict(id=name, faction=side, phase=phase, zone=f"Z{area:02}",
                           center=[x0, y, z0], radius=radius, delay=delay, spawn=slots, paths=paths))

    # Mission phase is a lower bound. The squad clock starts at first proximity.
    wave("command", "boss", "YARD", 8, 7, (256, 432), (266, 418), 36)
    wave("garrison1", "garrison", "KEY", 1, 4, (887, 366), (876, 368))
    wave("scav1", "scav", "KEY", 1, 3, (866, 356), (876, 368))
    wave("scav1b", "scav", "KEY", 1, 3, (857, 342), (870, 361), delay=100)
    wave("garrison2", "garrison", "KEY", 2, 2, (777, 281), (768, 279))
    wave("armory", "fox", "CARD", 2, 4, (714, 208), (739, 235), 52, delay=30)
    wave("armory_east", "fox", "CARD", 2, 4, (728, 210), (749, 235), 52, delay=155)
    wave("screening", "fox", "CARD", 3, 4, (771, 188), (768, 195), 48)
    wave("scav5", "scav", "OFFICE", 4, 3, (727, 335), (746, 330))
    wave("siding", "fox", "OFFICE", 4, 2, (806, 459), (818, 432))
    wave("garrison3", "garrison", "OFFICE", 4, 2, (685, 380), (695, 390))
    wave("sniper", "scav", "OFFICE", 4, 1, (760, 346), (757, 344), 76, y=77)
    wave("scav6", "scav", "OFFICE", 4, 3, (666, 339), (665, 361), delay=80)
    wave("admin", "fox", "OFFICE", 4, 2, (662, 358), (651, 361))
    # Civilians flee once. Their radius is measured from the spawn, not the
    # shelter at the far end, so the run is visible as players reach the area.
    wave("civilian1", "civilian", "OFFICE", 4, 1, (622, 360), (607, 339), 16)
    wave("scav7", "scav", "CHARGE", 5, 3, (576, 330), (561, 325))
    wave("depots", "fox", "CHARGE", 5, 2, (532, 318), (501, 304))
    wave("scav8", "scav", "CHARGE", 5, 3, (512, 220), (538, 215))
    wave("depots_west", "fox", "CHARGE", 5, 2, (516, 211), (509, 226))
    wave("scav9", "scav", "TOOLS", 6, 3, (455, 231), (449, 246))
    wave("scav10", "scav", "TOOLS", 6, 2, (405, 261), (401, 234))
    wave("fuel", "fox", "TOOLS", 6, 2, (350, 211), (364, 223))
    wave("scav11", "scav", "TOOLS", 6, 3, (332, 212), (319, 210), delay=65)
    wave("garrison5", "garrison", "TOOLS", 7, 2, (264, 168), (275, 173))
    wave("civilian2", "civilian", "TOOLS", 7, 1, (271, 168), (266, 191), 22)
    wave("scav12", "scav", "YARD", 8, 3, (315, 334), (313, 315))
    wave("scav13", "scav", "YARD", 8, 3, (323, 464), (305, 477))
    wave("fork", "fox", "YARD", 8, 3, (278, 423), (267, 418), 38)
    wave("scav14", "scav", "YARD", 8, 3, (179, 373), (176, 389))
    # Keep 36 Fox slots. Restore the two former Z08 flank slots to the
    # container group; it and the gate group have separate patrols.
    wave("north", "fox", "EVAC", 9, 4, (100, 389), (98, 435), 68, delay=100)
    wave("sheds", "fox", "EVAC", 9, 4, (142, 487), (145, 509), 76, delay=160)
    wave("pier", "fox", "RAMP", 10, 3, (84, 621), (78, 605), 86)
    wave("garrison7", "garrison", "RAMP", 10, 3, (295, 649), (256, 648), 80, y=64)
    # Reserve the fixed posts first. These are separate finite pools, not
    # the number deployed each run. Spare positions at the bends let squads
    # use cover when players watch the road. The barracks stay at 3 + 3.
    wave("scav2", "scav", "KEY", 1, 9, (816, 302), (848, 307), 43)
    wave("scav2b", "scav", "KEY", 1, 7, (805, 305), (840, 305), 43, delay=220)
    # West yard, the back street, then two flanks on the east road.
    wave("scav3", "scav", "KEY", 2, 7, (730, 279), (763, 276), 47)
    wave("scav3b", "scav", "KEY", 2, 7, (741, 236), (765, 261), 47, delay=380)
    wave("scav3c", "scav", "KEY", 2, 7, (792, 238), (768, 266), 47, delay=860)
    wave("scav3d", "scav", "KEY", 2, 7, (793, 273), (769, 262), 47, delay=1160)
    # Cross the west street at the break in the wall, then approach
    # the front and west doors. Keep all spawn points outside the station.
    wave("scav4", "scav", "CARD", 3, 5, (752, 212), (767, 204), 46)
    wave("scav4b", "scav", "CARD", 3, 5, (800, 220), (781, 200), 46, delay=400)
    wave("scav4c", "scav", "CARD", 3, 5, (745, 225), (767, 199), 46, delay=900)
    wave("scav4d", "scav", "CARD", 3, 5, (804, 204), (775, 199), 46, delay=1180)
    assign_routes(groups, sector, blocks, palette, outside)
    assert len({g["id"] for g in groups}) == len(groups)
    assert sum(len(g["spawn"]) for g in groups if g["faction"] == "fox") == 36
    return groups, floor(65).copy()


def assign_routes(groups, sector, blocks, palette, outside):
    """Bake actual stair and lane transitions, separately from a group's trigger.
    No runtime flood, map scan, or assumption that a squad must finish in a pile.
    """
    g = Walking(blocks[:78 - 52], palette)
    g.stand[:, ~outside] = False
    physical = g.stand.copy()
    by_id = {q["id"]: q for q in groups}

    def patrol(key, routes, areas, bound=None):
        group = by_id[key]
        allowed = np.isin(sector, areas)
        if bound:
            x, z, u, w = bound
            allowed[:z] = allowed[w + 1:] = False
            allowed[:, :x] = allowed[:, u + 1:] = False
        g.stand[:] = physical
        g.stand[:, ~allowed] = False
        for i, start in enumerate(group["spawn"]):
            prev = tuple(start)
            path = []
            for destination in routes[i]:
                target = tuple(destination)
                if len(target) == 2:
                    target = target[0], 65, target[1]
                part = g.route(prev, target)
                if not part:
                    raise ValueError(("disconnected patrol", key, i, prev, target))
                # Keep each height transition and both landings. Sample flat
                # legs every six feet positions, including the final cover.
                last = 0
                for j in range(1, len(part)):
                    if (j == len(part) - 1 or j - last == 6
                            or part[j][1] != part[j + 1][1] or part[j][1] != part[j - 1][1]):
                        path.append(list(part[j]))
                        last = j
                prev = target
            if not path or len(path) > 96:
                raise ValueError(("patrol length", key, i, len(path)))
            group["paths"][i] = path

    # Press the two public thresholds, never spawn inside the locked room.
    # The rear pair runs along the street. The lead pair uses the
    # opening between the broken pillars and the two office thresholds.
    # Give the rear pair separate exits off the raised slab. Sharing the
    # same drop made the second fighter abandon the next two waypoints.
    rear = [(724, 230), (724, 236), (716, 246), (730, 256), (734, 257)]
    street = [(734, 229), (747, 235), (756, 244)]
    patrol("armory", [
        [*rear, (752, 252), (756, 66, 253), (757, 253), (758, 259), (757, 261)],
        [*street, (758, 259), (753, 266)],
        [*rear, (752, 251), (756, 66, 251), (759, 251), (759, 256), (758, 258)],
        [*street, (758, 259), (756, 262)],
    ], [2])
    # All eight approach from the assembly road. The long flank passes
    # the parked vehicles, turns behind the short wall and enters at C.
    # Spawning this squad near C let it bypass the exposed crossing at A.
    flank = [(736, 225), (738, 233), (758, 234), (769, 244), (769, 255),
             (766, 267), (760, 276)]
    # The lead fighter passes the doorway. The other steps aside into
    # cover, keeping the entrance clear while the rest of the team arrives.
    patrol("armory_east", [
        [*flank, (752, 271), (751, 268)], [*flank, (752, 270)],
        [*flank, (752, 274)], [*flank, (752, 271), (752, 266)],
    ], [2])
    rear_paths = by_id["armory"]["paths"]
    landings = [{z for x, y, z in rear_paths[i] if x == 756 and y == 66} for i in (0, 2)]
    if not all(landings) or not landings[0].isdisjoint(landings[1]):
        raise ValueError("armory A needs two separate exits from the slab")
    posts = [path[-1] for path in by_id["armory_east"]["paths"]]
    for i, (x, _, z) in enumerate(posts):
        if any((x - u)**2 + (z - v)**2 < 4 for u, _, v in posts[:i]):
            raise ValueError("armory C guards crowd the doorway")

    by_id["screening"]["spawn"][2:] = [[782, 65, 191], [787, 65, 189]]
    patrol("screening", [
        [(768, 195)], [(770, 195)], [(781, 198)], [(780, 195)],
    ], [3], (765, 182, 791, 198))
    # The second fighter approaches from below the pipe bridge. Both end
    # at exterior cover. The door is closed during routing, even in POWER.
    by_id["fuel"]["spawn"][1] = [366, 65, 273]
    patrol("fuel", [
        [(301, 205), (280, 192), (264, 145)],
        [(366, 70, 267), (366, 70, 257), (366, 251), (272, 147)],
    ], [6, 7])
    patrol("north", [
        [(98, 435)], [(105, 455)], [(99, 421)], [(98, 435), (105, 455)],
    ], [9])
    patrol("sheds", [
        [(146, 495), (145, 509), (147, 529)],
        [(145, 509), (156, 514)],
        [(146, 495), (82, 530)], [(145, 509), (79, 529)],
    ], [9])
    # One squad and one set of casualty slots, including after migration.
    # All three waiting posts and their short patrols sit in chunk
    # Z=38, in simulation range even at the first T5 footstep (Z=554).
    by_id["pier"]["spawn"] = [[84, 65, 621], [79, 65, 622], [87, 65, 620]]
    patrol("pier", [
        [(82, 621), (239, 64, 648)], [(78, 620), (234, 64, 647)],
        [(85, 622), (241, 64, 644)],
    ], [10])
    used = set()
    for q in groups:
        for p in q["spawn"]:
            if tuple(p) in used:
                raise ValueError(("duplicate actor", q["id"], p))
            used.add(tuple(p))
