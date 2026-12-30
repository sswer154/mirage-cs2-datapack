"""Plan foot patrols on the 2.1 survey. No server-side map scan or path flood."""

from collections import deque
from functools import lru_cache

import numpy as np


def encounters(blocks, palette, zones, points, edits):
    sector = np.zeros(blocks.shape[1:], dtype=np.uint8)
    for key, rectangles in reversed(zones.items()):
        for x, z, u, v in rectangles:
            sector[z:v + 1, x:u + 1] = int(key[1:])
    names = [s.split("[")[0].removeprefix("minecraft:") for s in palette]
    clear = np.array([n in {"air", "rail", "short_grass", "white_carpet",
                            "heavy_weighted_pressure_plate", "stone_pressure_plate"} for n in names])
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

    groups = []
    occupied = []

    def neighbors(x, z):
        return (x + 1, z), (x - 1, z), (x, z + 1), (x, z - 1)

    def wave(name, side, phase, area, size, source, contact, radius=62, delay=0, y=65):
        # Start at a lane, never at the prospective spawn. Standing clearance
        # alone admitted enclosed stalls and the wrong side of locked doors.
        walk = floor(y)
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
            paths.append(route[9:-1:10] + [route[-1]])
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
    wave("scav2", "scav", "KEY", 1, 2, (835, 299), (848, 307))
    wave("garrison2", "garrison", "KEY", 2, 2, (777, 281), (768, 279))
    wave("scav3", "scav", "KEY", 2, 2, (757, 286), (768, 279))
    wave("armory", "fox", "CARD", 2, 4, (730, 245), (742, 250))
    wave("armory_east", "fox", "CARD", 2, 4, (770, 245), (761, 251), delay=75)
    wave("screening", "fox", "CARD", 3, 4, (768, 194), (770, 203), 48)
    wave("scav4", "scav", "CARD", 3, 2, (781, 220), (769, 225))
    wave("scav5", "scav", "OFFICE", 4, 3, (727, 335), (746, 330))
    wave("siding", "fox", "OFFICE", 4, 2, (719, 371), (713, 351))
    wave("garrison3", "garrison", "OFFICE", 4, 2, (697, 371), (694, 352))
    wave("sniper", "scav", "OFFICE", 4, 1, (760, 346), (757, 344), 76, y=77)
    wave("scav6", "scav", "OFFICE", 4, 3, (681, 348), (672, 352), delay=80)
    wave("admin", "fox", "OFFICE", 4, 2, (662, 358), (651, 361))
    # Civilians flee once. Their radius is measured from the spawn, not the
    # shelter at the far end, so the run is visible as players reach the area.
    wave("civilian1", "civilian", "OFFICE", 4, 1, (626, 357), (610, 336), 16)
    wave("scav7", "scav", "CHARGE", 5, 3, (576, 302), (561, 314))
    wave("depots", "fox", "CHARGE", 5, 2, (556, 245), (541, 257))
    wave("scav8", "scav", "CHARGE", 5, 3, (524, 231), (539, 226))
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
    wave("west", "fox", "YARD", 8, 2, (264, 338), (269, 320), 49)
    wave("north", "fox", "EVAC", 9, 2, (100, 389), (94, 410))
    wave("sheds", "fox", "EVAC", 9, 4, (145, 472), (107, 450))
    wave("pier", "fox", "RAMP", 10, 2, (84, 625), (78, 605))
    wave("pier_end", "fox", "RAMP", 10, 1, (241, 644), (239, 648), y=64)
    wave("garrison7", "garrison", "RAMP", 10, 3, (295, 649), (256, 648), 80, y=64)
    assert len({g["id"] for g in groups}) == len(groups)
    assert sum(len(g["spawn"]) for g in groups if g["faction"] == "fox") == 36
    return groups, floor(65).copy()
