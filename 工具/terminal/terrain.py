"""Sea, quay, approaches and unplayable passenger/oil piers, drawn on the v2 plan."""

import numpy as np
from bounds import X, Z, edge, land
from world import (
    AIR,
    COPPER,
    DARK,
    FRAME,
    GOLD,
    INK,
    IRON,
    LAMP,
    LOW,
    PAVE,
    POST,
    ROAD,
    TEAL,
    TRIM,
    UNLIT,
    WATER,
    WHITE,
    WOOD,
    between,
)


def sea(b):
    apron = land()
    edge_in = edge(apron)
    b.fill(0, 52, 0, 927, 52, 639, "deepslate")
    b.fill(1, 53, 1, 926, 62, 638, WATER)
    b.rim(0, 53, 0, 927, 62, 639, "barrier")
    for y in range(53, 65):
        floor = b.blocks[y - LOW]
        floor[apron] = b.code(PAVE if y == 64 else "stone" if y < 63 else DARK)
        floor[edge_in] = b.code(DARK if y < 62 else FRAME if y == 62 else TRIM if y == 64 else TEAL)
    # Herringbone drains divide the concrete pours, inlaid rather than raised.
    deck = b.blocks[64 - LOW]
    deck[apron & ((X % 32 == 3) | (Z % 32 == 3))] = b.code("andesite")
    deck[apron & ((Z % 48 == 31) & (X % 6 < 5))] = b.code("polished_tuff")
    deck[edge_in] = b.code(TRIM)
    coast = edge(apron & ~edge_in)
    deck[coast & (((X + Z) // 4) % 4 == 0)] = b.code(GOLD)
    # Fender cleats, ladders capped at the rim, and low mooring lights.
    for z, x in zip(*np.where(edge_in & ((X + Z) % 13 == 0))):
        x, z = int(x), int(z)
        if x < 90 and 470 <= z <= 485 or x > 255 and z > 563:
            continue
        if x > 200 and z < 210:
            continue
        b.put(x, 65, z, DARK)
        b.put(x, 66, z, IRON if (x + z) % 65 else UNLIT)
    for x in range(94, 501, 9):
        b.fill(x, 60, 462, x + 1, 63, 462, INK)
        b.put(x, 64, 462, FRAME)
        if x % 3 == 1:
            b.put(x, 64, 461, IRON)
    # Worker catwalks outside the playable boundary. Passenger fingers are paired
    # around the ferry slips. Service pipes run between the two fuel berths.
    for start, end, width, fuel in [
        ((635, 148), (655, 62), 7, False),
        ((702, 147), (722, 60), 7, False),
        ((226, 145), (99, 113), 4, True),
        ((218, 159), (122, 162), 3, True),
    ]:
        for n, (x, z) in enumerate(between(start, end)):
            for d in range(-width, width + 1):
                a, c = (x, z + d) if fuel else (x + d, z)
                if apron[c, a]:
                    continue
                b.fill(a, 63, c, a, 64, c, TRIM if abs(d) == width else WOOD if fuel else PAVE)
                if abs(d) == width:
                    b.put(a, 65, c, COPPER if fuel else POST)
                    if n % 12 == 0:
                        b.fill(a, 53, c, a, 64, c, DARK)
                        b.put(a, 66, c, LAMP if n % 48 == 0 else IRON)
                elif d == 0 and fuel:
                    b.put(a, 65, c, TEAL)
        b.fill(end[0] - 2, 53, end[1] - 2, end[0] + 2, 64, end[1] + 2, FRAME)
    # Stock an unlit customs booth at each passenger dock.
    for x, z in [(646, 101), (709, 112)]:
        b.fill(x - 3, 64, z - 4, x + 3, 64, z + 4, TRIM)
        b.rim(x - 3, 65, z - 3, x + 3, 67, z + 3, "gray_stained_glass")
        b.fill(x - 4, 68, z - 4, x + 4, 68, z + 4, TEAL)


def road_light(b, x, z, along=1, h=7, *, lit=True):
    b.put(x, 65, z, DARK)
    b.fill(x, 66, z, x, 64 + h, z, POST)
    b.fill(min(x, x + along * 2), 65 + h, z, max(x, x + along * 2), 65 + h, z, DARK)
    b.put(x + along * 2, 64 + h, z, LAMP if lit else UNLIT)


def road(b, start, end, half=4, mark=True):
    along_x = abs(end[0] - start[0]) >= abs(end[1] - start[1])
    for x, z in between(start, end):
        for c in range(-half, half + 1):
            u, w = (x, z + c) if along_x else (x + c, z)
            if b.at(u, 64, w) in (AIR, FRAME, TRIM):
                continue
            material = GOLD if abs(c) == half else WHITE if mark and c == 0 and (x + z) % 10 < 5 else ROAD
            b.put(u, 64, w, material)


def landscape(b):
    sea(b)
    for start, end, r in [
        ((780, 322), (707, 305), 5),
        ((710, 304), (722, 244), 4),
        ((722, 246), (615, 219), 4),
        ((615, 218), (640, 149), 4),
        ((592, 333), (619, 225), 5),
        ((571, 317), (798, 370), 4),
        ((584, 391), (817, 391), 5),
        ((560, 311), (497, 295), 4),
        ((496, 295), (441, 250), 4),
        ((439, 236), (394, 225), 4),
        ((413, 217), (246, 175), 3),
        ((400, 225), (392, 251), 4),
        ((321, 255), (425, 255), 4),
        ((60, 283), (305, 283), 4),
        ((63, 383), (537, 383), 4),
        ((65, 452), (496, 452), 4),
        ((69, 290), (69, 554), 5),
        ((160, 294), (160, 453), 4),
        ((222, 296), (222, 453), 5),
        ((335, 268), (335, 444), 4),
        ((487, 333), (487, 433), 4),
    ]:
        road(b, start, end, r)
    for x in range(69, 289):
        for z in (555, 569):
            b.put(x, 64, z, GOLD if x % 10 < 8 else PAVE)
        if x % 8 < 5:
            b.put(x, 64, 562, WHITE)
    for x, z, s, lit in [
        (785, 330, 1, False),
        (733, 300, -1, True),
        (697, 206, 1, False),
        (581, 344, 1, False),
        (633, 385, 1, True),
        (773, 381, -1, False),
        (509, 291, 1, False),
        (432, 247, -1, True),
        (314, 255, -1, False),
        (350, 275, 1, True),
        (396, 300, 1, False),
        (290, 291, 1, False),
        (139, 284, 1, False),
        (61, 375, 1, True),
        (226, 396, 1, True),
        (303, 385, -1, False),
        (409, 380, 1, False),
        (105, 436, 1, False),
        (78, 470, -1, True),
        (77, 520, -1, False),
    ]:
        road_light(b, x, z, s, lit=lit)
