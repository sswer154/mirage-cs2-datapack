"""Centre lines of the oil sidings, crane runs and four-track rail throat."""

import itertools

from world import AIR, DARK, FRAME, GOLD, INK, IRON, PALE, RED, TEAL, TRIM, WATER, WHITE, WOOD, slab, stair, state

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


def oil_train(b):
    """Five cars along the 15-degree rack siding behind the one-way gates."""
    # Surveyed extents of the two Vagon_tank and the three tank containers.
    # The base mesh fuses the cylindrical sides, undercarriages and cargo
    # into one wall. Preserve the loading rack behind the train and the
    # separate pile of drums on the access side of the third gate.
    for start, end, tanker in ((387, 401, False), (401, 415, False), (415, 430, True),
                               (430, 443, False), (443, 458, True)):
        for x in range(start, end):
            z = int(303.8 + (x + .5 - 422) * .267949)
            inset = min(x - start, end - 1 - x)
            middle = x - (start + end) // 2
            # Cut back only the overhang on the old hull, including the
            # stepped edge of the diagonal. Keep supports, pipes and wires.
            for side in (-2, 2):
                for y in range(65, 71):
                    if b.at(x, y, z + side) in (PALE, TRIM, "green_terracotta", "white_terracotta", INK):
                        b.put(x, y, z + side, AIR)
            b.fill(x, 65, z - 1, x, 70, z + 1, AIR)
            b.put(x, 65, z, FRAME)
            b.fill(x, 66, z - 1, x, 66, z + 1, DARK if tanker else TEAL)
            if inset == 0:
                # Leave the coupling below window height.
                b.put(x, 66, z, INK)
                for side in (-1, 1):
                    b.put(x, 66, z + side, slab("polished_blackstone", top=True))
                continue
            for side, face in ((-1, "south"), (1, "north")):
                w = z + side
                if inset in (1, 3):
                    b.put(x, 65, w, INK)
                elif inset == 2:
                    b.put(x, 65, w, slab("polished_blackstone", top=True))
                rib = inset in (1, 4)
                if tanker:
                    b.put(x, 67, w, stair("polished_deepslate", face, top=True))
                    b.put(x, 68, w, FRAME if rib else "gray_concrete")
                    b.put(x, 69, w, stair("polished_deepslate", face))
                    if inset in (2, 3):
                        b.put(x, 68, w, "yellow_terracotta")
                    if not middle:
                        b.fill(x, 67, w, x, 69, w, FRAME)
                        b.put(x, 70, w, "iron_bars")
                else:
                    b.put(x, 67, w, GOLD if inset == 1 else stair("smooth_quartz", face, top=True))
                    b.put(x, 68, w, GOLD if inset == 1 else PALE if rib else WHITE)
                    b.put(x, 69, w, GOLD if inset == 1 else stair("smooth_quartz", face))
                    if middle == -2:
                        b.put(x, 68, w, "orange_terracotta")
            b.fill(x, 67, z, x, 69, z, TEAL if tanker else IRON)
            if tanker and not middle:
                b.put(x, 70, z, slab("polished_blackstone"))
            if tanker and middle == 2:
                b.put(x, 67, z - 1, RED)
    for x in (418, 419):
        b.put(x, 65, 299, "oxidized_copper")
        b.put(x, 66, 299, "waxed_weathered_cut_copper" if x == 418 else slab("waxed_weathered_cut_copper"))


def tracks(b):
    oil_train(b)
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
