"""Centre lines of the oil sidings, crane runs and four-track rail throat."""

import itertools

from world import AIR, IRON, WATER, WOOD, state

LINES = {
    "M1-a": [(124, 313), (367, 313), (384, 316), (425, 329), (535, 359), (560, 374), (588, 402)],
    "M1-b": [(124, 318), (366, 318), (393, 319)],
    "rack-north": [(368, 289), (509, 327), (529, 337), (553, 361), (573, 381), (594, 402)],
    "rack-south": [(366, 297), (514, 336), (537, 350), (550, 363)],
    "yard-1": [(124, 391), (458, 391), (489, 397)],
    "yard-2": [(124, 397), (488, 397), (516, 402)],
    "yard-3": [(124, 402), (678, 402), (702, 408), (724, 413), (965, 413)],
    "yard-4": [(124, 408), (600, 408), (630, 405), (644, 402)],
    "S2-1": [(637, 402), (674, 407), (715, 421), (958, 421)],
    "S2-2": [(654, 404), (710, 431), (920, 431)],
    "S2-3": [(655, 451), (904, 451), (918, 445), (950, 421)],
    "S2-4": [(655, 461), (890, 461), (907, 451)],
    "S2-5": [(655, 466), (868, 466), (890, 461)],
    "S2-6": [(819, 451), (844, 439), (865, 431)],
}


def trace(nodes):
    """Each rail has two cardinal faces, including at a diagonal step."""
    points = [nodes[0]]
    for (x, z), (u, v) in itertools.pairwise(nodes):
        assert u > x and abs(v - z) <= u - x
        for a in range(x + 1, u + 1):
            c = z + round((a - x) * (v - z) / (u - x))
            before = points[-1][1]
            points.append((a, before))
            if before != c:
                points.append((a, c))
    return points


def tracks(b):
    center = {}
    for nodes in LINES.values():
        cells = trace(nodes)
        for i, (x, z) in enumerate(cells):
            shape = "east_west"
            if 0 < i < len(cells) - 1:
                px, pz = cells[i - 1]
                _nx, nz = cells[i + 1]
                if pz != nz:
                    shape = ("north" if min(pz, nz) < z else "south") + ("_east" if px == x else "_west")
            center[x, z] = shape
    for (x, z), shape in center.items():
        if b.at(x, 64, z) in (AIR, WATER):
            continue
        for c in (z - 1, z, z + 1):
            # Continue the ballast and sleepers under the wheels, too.
            if b.at(x, 64, c) not in (AIR, WATER) and b.at(x, 63, c) not in (AIR, WATER):
                b.put(x, 64, c, WOOD if x % 3 == 1 else "gravel")
        if b.at(x, 65, z) == AIR:
            b.put(x, 65, z, state("rail", shape=shape))

    for start, end, rows in ((122, 330, (310, 323)), (125, 467, (386, 414)), (734, 925, (458, 471))):
        for z in rows:
            for x in range(start, end + 1):
                if b.at(x, 65, z) == AIR and b.at(x, 64, z) not in (AIR, WATER):
                    b.put(x, 64, z, IRON)
