"""Four active quay cranes, rail yard, staging sheds and the gated evacuation pier."""

from facade import paint_sign
from kit import (
    CARGO,
    barricade,
    container,
    crate,
    drums,
    forklift,
    gate,
    hall,
    shelf,
    stripe,
    tent,
    truck,
    yard_fence,
)
from plan import BERTHS, QUAY_CRANES
from world import (
    AIR,
    BLUE,
    DARK,
    FRAME,
    GLASS,
    GOLD,
    GREEN,
    INK,
    IRON,
    LAMP,
    LETTERS,
    MIST,
    PALE,
    POST,
    RED,
    ROAD,
    RUST,
    TEAL,
    UNLIT,
    WARM,
    WHITE,
    WOOD,
    slab,
)


def wagon(b, x, z, mat):
    """Four high from axle to roof, with couplers inset under the end posts."""
    b.wagons.append((x, 65, z - 1))
    for i in (1, 2, 12, 13):
        for k in (-1, 1):
            b.put(x + i, 65, z + k, INK)
    b.fill(x, 66, z - 1, x + 14, 66, z + 1, DARK)
    b.fill(x, 67, z - 1, x + 14, 68, z + 1, mat)
    for i in range(0, 15, 2):
        for k in (z - 1, z + 1):
            b.put(x + i, 67, k, TEAL)
            if i in (0, 14):
                b.put(x + i, 68, k, PALE)
    b.fill(x + 1, 68, z, x + 13, 68, z, FRAME)
    b.put(x + 6, 67, z - 1, WHITE)


def tracks(b):
    for i, z in enumerate((343, 350, 357, 364)):
        for x in range(103, 829):
            if 560 <= x <= 568 or 651 <= x <= 654 and z == 350:
                continue
            if any(b.at(x, 65, z + d) != AIR for d in [-1, 0, 1]):
                continue
            for d in range(-1, 2):
                b.put(x, 64, z + d, WOOD if x % 3 == 1 else "gravel")
            b.put(x, 65, z, "rail[shape=east_west]")
        for j, x in enumerate(
            [
                (115, 132, 149, 254, 271, 288, 379, 396, 413, 430, 505, 522, 593, 610, 683, 766),
                (178, 195, 234, 251, 357, 374, 391, 466, 483, 589, 606, 699, 716),
                (117, 134, 151, 270, 287, 304, 445, 462, 594, 611, 628, 740, 757, 774),
                (173, 190, 305, 353, 370, 387, 490, 507, 524, 688, 705, 790),
            ][i]
        ):
            wagon(b, x, z, CARGO[(j + i) % len(CARGO)])
        for x in (103, 558, 571, 829):
            b.fill(x, 65, z - 1, x, 66, z + 1, FRAME)
            b.put(x, 66, z, RED)
    # Protected pedestrian track crossings, alternate flanks, working signal boxes.
    for x in (164, 216, 332, 422, 547, 670, 810):
        for z in (338, 368):
            b.fill(x, 65, z, x, 70, z, FRAME)
            b.fill(x, 69, z, x + 1, 71, z, INK)
            b.put(x + 1, 70, z, RED)
            b.put(x + 1, 69, z, GREEN)
    for x, z in ((296, 334), (496, 374), (695, 375)):
        crate(b, x, z, n=3)
    b.sample("rail-X", 219, 351)


def gantry(b, x):
    """Twin overhung Warren trusses. Each trolley clears a loaded ship."""
    b.cranes.append({"type": "quay", "center": (x, 64, 447), "boom": (x, 88, 505), "top": 96})
    hook = 485 if x < 300 else 492 if x < 400 else 497
    for side in (-1, 1):
        for z in (437, 457):
            k = x + side * 7
            b.fill(k - 2, 65, z - 2, k + 2, 66, z + 2, FRAME)
            b.fill(k - 2, 67, z - 2, k + 2, 68, z + 2, RED)
            for y in range(69, 89):
                a = x + side * (7 - (y - 69) // 5)
                b.fill(a - 1, y, z - 1, a + 1, y, z + 1, WHITE if 74 <= y <= 76 else RED)
            b.fill(x - 4, 87, z - 1, x + 4, 88, z + 1, RED)
        for z in range(409, 505, 8):
            a = x + side * 2
            b.line((a, 88, z), (a, 91, z + 4), WHITE)
            b.line((a, 91, z + 4), (a, 88, z + 8), WHITE)
        for y in (88, 91):
            b.fill(x + side * 2, y, 409, x + side * 2, y, 505, RED)
        for z in (437, 457):
            a = x + side * 2
            b.fill(a, 92, z, a, 95, z, RED)
            b.put(a, 96, z, WARM)
            b.line((a, 95, z), (a, 91, 411 if z == 437 else 504), DARK)
        b.line((x + side * 7, 68, 437), (x + side * 4, 86, 457), RED)
        b.line((x + side * 7, 68, 457), (x + side * 4, 86, 437), RED)
        b.fill(x + side * 7, 64, 433, x + side * 7, 64, 460, IRON)
    b.fill(x - 1, 88, 409, x + 1, 88, 505, FRAME)
    b.fill(x - 2, 89, 409, x + 2, 92, 417, RED)
    b.fill(x - 2, 90, 409, x + 2, 91, 409, WHITE)
    b.fill(x - 2, 85, 462, x + 2, 87, 466, GOLD)
    b.fill(x - 2, 86, 462, x + 2, 86, 466, GLASS)
    b.put(x, 85, 464, LAMP)
    b.fill(x - 2, 87, hook - 3, x + 2, 87, hook + 3, TEAL)
    for i in (-1, 1):
        for j in (-2, 2):
            b.fill(x + i, 81, hook + j, x + i, 86, hook + j, "chain")
    b.fill(x - 1, 80, hook - 3, x + 1, 80, hook + 3, GOLD)
    if x != 354:
        b.fill(x - 1, 77, hook - 5, x + 1, 79, hook + 6, BLUE)
        b.fill(x - 1, 77, hook - 5, x + 1, 79, hook - 5, FRAME)
    for z in (418, 437, 458, 503):
        b.put(x, 87, z, LAMP)
    for i in (-10, 10):
        stripe(b, x + i, 434, x + i, 459)
    b.sample("quay-" + str(x), x, 447)


def jib(b, x, z):
    b.cranes.append({"type": "jib", "center": (x, 64, z), "boom": (x + 16, 77, z - 8), "top": 81})
    b.circle(x, z, 3, 54, 64, DARK)
    b.circle(x, z, 2.5, 65, 67, GOLD)
    b.circle(x, z, 1.5, 68, 73, FRAME)
    b.fill(x - 3, 73, z - 2, x + 3, 74, z + 2, GOLD)
    b.fill(x - 3, 75, z - 1, x - 1, 76, z + 1, TEAL)
    b.put(x - 1, 76, z, GLASS)
    b.put(x - 2, 77, z, LAMP)
    b.fill(x, 75, z, x, 80, z, GOLD)
    b.put(x, 81, z, RED)
    b.line((x, 74, z), (x + 16, 77, z - 8), GOLD)
    b.line((x, 80, z), (x + 16, 77, z - 8), FRAME)
    b.line((x + 16, 76, z - 8), (x + 16, 71, z - 8), "chain")
    # A suspended hook must not drop when a neighbour updates.
    b.put(x + 16, 70, z - 8, DARK)
    b.put(x + 17, 70, z - 8, slab("polished_blackstone"))


def yard_rows(b):
    # The cross-aisles in each bank align with a different wagon gap.
    for j, (z, segments) in enumerate(
        (
            (300, [(175, 207), (251, 278), (351, 390)]),
            (307, [(186, 215), (237, 279), (348, 399)]),
            (319, [(170, 203), (240, 260), (298, 325), (352, 387)]),
            (328, [(172, 207), (241, 278), (359, 387), (436, 473)]),
            (374, [(264, 297), (350, 400), (440, 474)]),
            (394, [(229, 272), (299, 327), (361, 387), (416, 474), (501, 537)]),
            (401, [(247, 274), (312, 342), (352, 381), (403, 434), (497, 536)]),
            (415, [(234, 263), (306, 333), (371, 398), (421, 474)]),
            (424, [(170, 196), (238, 275), (301, 332), (365, 401), (444, 479)]),
            (438, [(177, 197), (226, 258), (303, 331), (377, 418), (430, 468)]),
        )
    ):
        for start, end in segments:
            for x in range(start, end - 10, 14):
                n = b.rng.randrange(len(CARGO))
                container(b, x, z, CARGO[n], opened=(x + j) % 5 == 1)
                if (x + z) % 4 in (0, 3):
                    container(b, x, z, CARGO[(n + 3) % len(CARGO)], y=68)
    for i, (x, z) in enumerate(
        (
            (193, 368),
            (239, 368),
            (274, 399),
            (344, 393),
            (388, 400),
            (475, 398),
            (202, 400),
            (293, 310),
            (346, 316),
            (427, 312),
            (397, 312),
        )
    ):
        container(b, x, z, CARGO[(i + 1) % 8], vertical=True, opened=i % 3 == 1)
    # Cover waist lines, pallet lanes, field workshop and loading docks.
    for x, z in [
        (214, 379),
        (233, 388),
        (268, 316),
        (311, 307),
        (384, 389),
        (427, 434),
        (318, 386),
        (523, 382),
        (318, 277),
        (388, 278),
        (144, 312),
        (145, 365),
    ]:
        crate(b, x, z, n=3, height=2)
        drums(b, x + 4, z + 1)
    for i, (x, z) in enumerate(
        (
            (188, 287),
            (253, 288),
            (269, 331),
            (297, 371),
            (317, 431),
            (398, 404),
            (417, 329),
            (459, 385),
            (518, 412),
            (411, 279),
            (102, 325),
            (90, 399),
            (108, 453),
        )
    ):
        truck(b, x, z, body=CARGO[i % 8], cab=PALE if i % 3 else RED, flat=i % 2 == 1, left=i % 3 != 1)
    for x, z in ((222, 370), (299, 416), (410, 314), (477, 427)):
        forklift(b, x, z)
    b.sample("boss-yard", 222, 367)
    # Field encampment, with a blast apron and two static mortar tubes.
    for x in (273, 287):
        tent(b, x, 304, w=10, d=11)
    for x in (280, 292):
        barricade(b, x - 1, 325, 7)
        b.fill(x, 65, 321, x + 2, 65, 323, TEAL)
        b.line((x + 1, 65, 322), (x + 2, 68, 324), DARK)
        b.put(x + 2, 68, 324, INK)
    tent(b, 450, 306)
    tent(b, 468, 312, w=12)
    crate(b, 515, 329, n=4)
    for x, z in ((433, 348), (534, 406), (240, 291), (405, 368)):
        if b.at(x, 65, z) == AIR:
            drums(b, x, z)


def wharf(b):
    # Concrete bays and rail-side warehouses on either bank. Each arch has a distinct use.
    for i, (x, z, w, d) in enumerate(((101, 389, 55, 19), (83, 422, 65, 21)), 1):
        hall(b, f"CANOPY-{i}", x, z, w, d, 75, wall=WHITE, band=PALE, vault=True)
        for a, f in ((x, "west"), (x + w - 1, "east")):
            gate(b, a, z + d // 2, f, 7, 5, trim=TEAL)
        gate(b, x + w // 2, z + d - 1, "south", 4, 4)
        for a in range(x + 6, x + w - 6, 13):
            crate(b, a, z + 3, n=3, height=3)
            crate(b, min(a + 4, x + w - 5), z + d - 7, n=3)
        truck(b, x + 12, z + 8, cab=WHITE, flat=i == 1)
        b.sample("COVER-" + str(i), x + w - 10, z + 10)
    truck(b, 135, 415, cab=WHITE, body=BLUE)
    truck(b, 79, 414, cab=PALE, flat=True)
    x, z, w, d = 83, 295, 47, 23
    hall(b, "M-STORE", x, z, w, d, 75, wall=TEAL, band=RUST)
    gate(b, 83, 308, "west", 5, 5)
    gate(b, 112, 317, "south", 4, 5)
    shelf(b, 89, 298, 34)
    shelf(b, 88, 314, 15)
    truck(b, 112, 305, flat=True)
    for x, z in ((53, 278), (53, 315), (53, 378), (53, 448)):
        jib(b, x, z)
    for i, x in enumerate((78, 84, 90)):
        for z in (333, 350, 367):
            container(b, x, z, CARGO[(x + z) % 8], vertical=True)
            if i != 1:
                container(b, x, z, CARGO[i], y=68, vertical=True)
    for x, z in ((78, 285), (82, 382), (113, 376), (168, 409), (99, 453), (201, 451), (283, 449)):
        crate(b, x, z, n=3, height=2)
        drums(b, x + 4, z + 4)
    barricade(b, 78, 445, 6)
    b.sample("shed-courtyard", 130, 411)


def berth_number(b, berth):
    """Non-luminous deck stencils, read on approach before each bollard or turn."""
    x, z = BERTHS[berth]
    dx, dz = (0, 1) if berth == "T5" else (1, 0)
    for ahead in range(-3, 4):
        for side in range(-3, 4):
            u = x + (ahead - 8) * dx - side * dz
            w = z + (ahead - 8) * dz + side * dx
            assert b.at(u, 65, w) == AIR, ("covered marker", berth, u, w)
            paint = ROAD
            if abs(ahead) < 3 and side:
                letter = berth[int(side > 0)]
                if int(LETTERS[letter][2 - ahead]) & (4 >> ((side + 3) % 4)):
                    paint = WHITE if side < 0 else GOLD
            b.put(u, 64, w, paint)


def evacuation(b):
    # Shore-to-shore ticket fence, full-height posts and a box with a blue portal.
    yard_fence(b, 46, 477, 85, 477, h=6)
    b.fill(58, 65, 474, 80, 72, 480, BLUE)
    b.fill(59, 65, 475, 79, 70, 479, AIR)
    b.fill(58, 65, 477, 80, 71, 477, FRAME)
    b.fill(58, 65, 474, 80, 65, 474, DARK)
    for x in (61, 64, 74, 77):
        b.fill(x - 1, 66, 474, x, 68, 474, MIST)
        b.fill(x - 1, 66, 480, x, 68, 480, MIST)
        b.put(x, 66, 476, TEAL)
    gate(b, 69, 474, "north", 3, 4)
    gate(b, 69, 480, "south", 3, 4)
    gate(b, 69, 477, "south", 1, 2, trim=WHITE)
    b.door(69, 65, 477, "south")
    b.put(68, 66, 476, RED)
    b.fill(59, 72, 473, 79, 72, 476, BLUE)
    paint_sign(b, "EVAC", 76, 70, 473, "north", BLUE, WHITE)
    for x in (60, 78):
        b.fill(x, 65, 472, x, 74, 472, FRAME)
        b.fill(x, 74, 470, x, 74, 474, FRAME)
        b.put(x, 73, 470, LAMP)
    b.site("EVAC", 58, 474, 23, 7, 72)
    b.sample("EVAC", 69, 471)
    stripe(b, 61, 468, 77, 468)
    # Gantry wheel marks and furniture frame the long dark stretch after the gate.
    for i, z in enumerate(range(489, 546, 12)):
        x = 57 if i % 2 == 0 else 75
        crate(b, x, z, n=3, height=2)
        drums(b, x + 4, z + 3)
    for i, x in enumerate(range(82, 268, 14)):
        z = 551 if i % 2 else 565
        crate(b, x, z, n=3, height=2 if i % 3 == 0 else 3)
        drums(b, x + 4, z + 1, color=TEAL if i % 3 else BLUE)
        if i % 3 == 1:
            barricade(b, x - 1, z - 1 if z > 562 else z + 4, 7)
    for x, z in ((77, 548), (116, 558), (159, 550), (200, 568), (216, 549), (232, 566)):
        container(b, x, z, CARGO[x % 8], opened=x in (159, 216))
    for x in (65, 135, 211, 250, 301):
        b.fill(x - 2, 64, 571, x + 2, 64, 571, INK)
        b.fill(x - 2, 65, 571, x + 2, 65, 571, DARK)
        b.fill(x, 66, 571, x, 70, 571, POST)
        b.put(x, 71, 571, WARM if x in (135, 301) else UNLIT)
    for name, x in (("T5", 69), ("T6", 140), ("T7", 211), ("T8", 247), ("T9-approach", 282)):
        b.sample(name, x, 562)
        berth_number(b, name[:2])
        b.fill(x - 2, 64, 558, x + 2, 64, 558, GOLD)
        b.fill(x - 2, 64, 566, x + 2, 64, 566, GOLD)
    for x in (59, 113, 184, 271, 294):
        b.fill(x, 53, 573, x + 1, 65, 574, DARK)
        b.put(x, 66, 573, IRON)
    b.sample("quay-corner", 69, 545)


def intermodal(b):
    tracks(b)
    yard_rows(b)
    wharf(b)
    for x in QUAY_CRANES:
        gantry(b, x)
    evacuation(b)
