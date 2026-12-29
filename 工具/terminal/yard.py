"""Z08–10. Intermodal transfer, gantries, freight arbors and the last jetty."""

from kit import (
    CARGO,
    barricade,
    container,
    crate,
    desk,
    drums,
    forklift,
    gate,
    hall,
    railing,
    shelf,
    stripe,
    tent,
    truck,
    yard_fence,
)
from terrain import road_light
from world import (
    AIR,
    BLUE,
    CRATE,
    DARK,
    FRAME,
    GLASS,
    GOLD,
    INK,
    IRON,
    LAMP,
    PALE,
    PAVE,
    POST,
    RED,
    TEAL,
    UNLIT,
    WARM,
    WHITE,
    WOOD,
    slab,
)


def wagon(b, x, z, n, material, engine=False):
    b.fill(x, 66, z - 1, x + n - 1, 66, z + 1, DARK)
    for i in (1, 2, n - 3, n - 2):
        for k in (z - 1, z + 1):
            b.put(x + i, 65, k, INK)
    if engine:
        b.fill(x + 1, 67, z - 1, x + n - 2, 69, z + 1, RED)
        b.fill(x + 2, 70, z - 1, x + 5, 70, z + 1, GLASS)
        b.fill(x + 2, 71, z - 1, x + 5, 71, z + 1, PALE)
        b.fill(x + 8, 70, z - 1, x + n - 3, 70, z + 1, FRAME)
        b.fill(x + 9, 71, z, x + 9, 72, z, POST)
        for k in (z - 1, z + 1):
            b.put(x, 67, k, LAMP)
            b.fill(x + 1, 68, k, x + n - 2, 68, k, GOLD)
    else:
        b.fill(x + 1, 67, z - 1, x + n - 2, 70, z + 1, material)
        b.fill(x + 1, 71, z - 1, x + n - 2, 71, z + 1, slab("polished_deepslate"))
        for i in range(x + 2, x + n - 2, 4):
            for k in (z - 1, z + 1):
                b.fill(i, 67, k, i, 70, k, PAVE)


def tracks(b):
    for z in (228, 240, 266, 276):
        for x in range(145, 537):
            if any(
                s["min"][0] - 1 <= x <= s["max"][0] + 1 and s["min"][2] - 2 <= z <= s["max"][2] + 2
                for s in b.sites
            ):
                continue
            if b.at(x, 64, z) not in (PAVE, "smooth_stone", "gray_concrete", "white_concrete", GOLD):
                continue
            if b.at(x, 65, z) != AIR:
                continue
            for j in (-1, 0, 1):
                b.put(x, 64, z + j, WOOD if x % 3 == 1 else "gravel")
            b.put(x, 65, z, "rail[shape=east_west]")
    for x, z in ((195, 228), (318, 266), (428, 266)):
        for i in range(11):
            if b.at(x + i, 65, z + i + 1) != AIR:
                continue
            b.put(x + i, 64, z + i + 1, WOOD)
            b.put(x + i, 65, z + i + 1, "rail[shape=north_east]")
            b.put(x + i + 1, 65, z + i + 1, "rail[shape=south_west]")
    for x, z, n, i in (
        (166, 228, 17, 2),
        (184, 228, 17, 1),
        (202, 228, 15, 0),
        (293, 228, 21, 5),
        (258, 266, 17, 0),
        (276, 266, 19, 3),
        (332, 276, 15, 5),
        (348, 276, 18, 4),
        (187, 240, 17, 1),
        (473, 266, 20, 2),
        (493, 266, 18, 6),
        (450, 276, 15, 0),
    ):
        wagon(b, x, z, n, CARGO[i], engine=(x in (202, 258)))
    for x, z in ((161, 226), (215, 238), (312, 230), (329, 274), (368, 268), (470, 268)):
        b.fill(x, 65, z, x, 69, z, POST)
        b.put(x, 70, z, INK)
        b.put(x, 69, z, RED if x % 2 else "lime_concrete")
    b.sample("fork", 226, 268)


def gantry(b, x):
    b.cranes.append({"type": "quay", "center": (x, 64, 285), "boom": (x, 86, 334), "top": 92})
    # Four bogies, a broad A-frame and two projecting truss girders.
    for side in (-1, 1):
        for z in (277, 295):
            k = x + side * 7
            b.fill(k - 2, 65, z - 2, k + 2, 66, z + 2, FRAME)
            b.fill(k - 2, 67, z - 2, k + 2, 68, z + 2, RED)
            for y in range(69, 85):
                c = x + side * (7 - (y - 69) // 4)
                b.fill(c - 1, y, z - 1, c + 1, y, z + 1, WHITE if 73 <= y <= 75 else RED)
            b.fill(x - 4, 84, z - 1, x + 4, 85, z + 1, RED)
        for z in range(256, 333, 7):
            b.line((x + side * 2, 84, z), (x + side * 2, 87, min(z + 4, 334)), WHITE)
            b.line((x + side * 2, 87, min(z + 4, 334)), (x + side * 2, 84, min(z + 7, 334)), WHITE)
        for y in (84, 87):
            b.fill(x + side * 2, y, 256, x + side * 2, y, 334, RED)
        for z in (278, 294):
            b.fill(x + side * 2, 88, z, x + side * 2, 91, z, RED)
            b.put(x + side * 2, 92, z, WARM)
            b.line((x + side * 2, 91, z), (x + side * 2, 87, 257 if z < 290 else 332), DARK)
        b.line((x + side * 7, 68, 277), (x + side * 4, 83, 295), RED)
        b.line((x + side * 7, 68, 295), (x + side * 4, 83, 277), RED)
    b.fill(x - 1, 84, 256, x + 1, 84, 334, FRAME)
    b.fill(x - 2, 85, 256, x + 2, 88, 262, RED)
    b.fill(x - 2, 86, 256, x + 2, 87, 256, WHITE)
    b.fill(x - 2, 81, 302, x + 2, 83, 306, GOLD)
    b.fill(x - 2, 82, 302, x + 2, 82, 306, GLASS)
    b.put(x, 81, 304, LAMP)
    b.fill(x - 2, 83, 314, x + 2, 83, 319, TEAL)
    for i in (-1, 1):
        for j in (315, 318):
            b.fill(x + i, 77, j, x + i, 82, j, "chain")
    b.fill(x - 1, 76, 314, x + 1, 76, 319, GOLD)
    b.fill(x - 1, 73, 314, x + 1, 75, 319, BLUE)
    for z in (264, 281, 297, 332):
        b.put(x, 83, z, LAMP)
    # Keep the working lane in shadow. Mark clearance with paint.
    for side in (-1, 1):
        k = x + side * 7
        for z in range(272, 305):
            if b.at(k, 65, z) == AIR:
                b.put(k, 64, z, GOLD if z % 5 < 4 else INK)
    for z in (275, 285, 296):
        b.put(x, 64, z, WHITE)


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


def freight(b):
    for i, (x, z, w, d) in enumerate(((256, 232, 34, 24), (300, 232, 22, 18), (334, 238, 28, 20)), 1):
        hall(
            b,
            f"FREIGHT-{i}",
            x,
            z,
            w,
            d,
            74,
            wall=TEAL if i != 2 else PALE,
            band=GOLD,
            vault=True,
            trim=DARK,
            windows=False,
        )
        gate(b, x, z + d // 2, "west", 4)
        gate(b, x + w - 1, z + d // 2, "east", 4)
        gate(b, x + w // 2, z + d - 1, "south", 5)
        shelf(b, x + 3, z + 3, w - 6)
        crate(b, x + 3, z + d - 6, n=3, height=3)
        desk(b, x + w - 8, z + d - 4, south=False)
    for i, (x, z, w, d) in enumerate(((114, 250, 52, 30), (114, 282, 46, 28)), 1):
        hall(b, f"CANOPY-{i}", x, z, w, d, 77, wall=WHITE, band=BLUE, windows=False, vault=True, trim=PALE)
        for k in (x, x + w - 1):
            gate(b, k, z + d // 2, "east", 11, 6)
        gate(b, x + 15, z, "north", 6, 4)
        gate(b, x + 15, z + d - 1, "south", 6, 4)
        for a in (x + 3, x + w - 16):
            container(b, a, z + 3, CARGO[(i + a) % len(CARGO)], opened=True)
            for k in range(0, 12, 4):
                crate(b, a + k, z + d - 7, n=3, height=2 + k % 3)
        for a in (x + 8, x + 25, x + w - 5):
            b.fill(a, 65, z + 8, a, 72, z + 8, DARK)
            b.fill(a, 65, z + d - 9, a, 72, z + d - 9, DARK)
            b.fill(a, 72, z + 8, a, 72, z + d - 9, IRON)
            b.put(a, 71, z + 15, LAMP if a == x + 8 else UNLIT)
        truck(b, x + 20, z + 18, cab=TEAL, flat=True)
        desk(b, x + 20, z + 7)
    tracks(b)
    # Staggered lanes with two long east-west sight lines and several cross-aisles.
    for i, (x, z, n) in enumerate(
        (
            (174, 245, 3),
            (178, 251, 3),
            (211, 243, 2),
            (215, 250, 2),
            (235, 232, 1),
            (236, 253, 1),
            (177, 270, 2),
            (212, 278, 2),
            (220, 288, 1),
            (268, 278, 4),
            (266, 289, 3),
            (350, 286, 2),
            (125, 225, 2),
            (114, 232, 2),
            (133, 239, 2),
            (302, 296, 2),
            (452, 246, 2),
            (548, 261, 2),
            (488, 276, 2),
        )
    ):
        for j in range(n):
            a = x + 13 * j
            color = CARGO[(i * 5 + j) % len(CARGO)]
            container(b, a, z, color, opened=(i + j) % 4 == 1)
            if (j + i) % 3 == 0:
                container(b, a, z, CARGO[(i + j + 3) % len(CARGO)], y=69)
    for x in (184, 250, 336):
        gantry(b, x)
    for x, z in ((146, 214), (202, 214), (104, 304), (104, 340)):
        jib(b, x, z)
    for x in (190, 216, 278, 302, 323, 366):
        road_light(b, x, 301, lit=x in (190, 302))
    truck(b, 160, 292)
    forklift(b, 222, 266)
    tent(b, 363, 234, 9, 14)
    for x, z in ((201, 263), (234, 280), (219, 232), (238, 265), (301, 254), (112, 245), (142, 319)):
        barricade(b, x, z, 7)
    for x, z in ((419, 288), (434, 296), (465, 284), (521, 279)):
        crate(b, x, z, n=3)
        drums(b, x + 4, z)
    # Mark the field camp with a low sandbag arc and an inert spotting tube.
    for x in range(373, 380):
        b.put(x, 65, 242, "sandstone")
    for z in range(243, 247):
        b.put(379, 65, z, "sandstone")
    b.fill(375, 65, 244, 377, 65, 246, TEAL)
    b.put(376, 66, 245, DARK)
    b.put(376, 67, 245, POST)
    b.put(376, 68, 245, "cauldron")
    crate(b, 373, 245, height=1)
    b.sample("L2", 252, 302)


def evac(b):
    # The pass-through container straddles the head of the long pier.
    b.fill(95, 63, 314, 118, 64, 323, PAVE)
    for x in (96, 117):
        for z in (315, 322):
            b.fill(x, 54, z, x, 64, z, DARK)
    hall(b, "EVAC", 96, 315, 22, 8, 75, wall=BLUE, band=BLUE, trim=DARK, windows=False)
    gate(b, 108, 315, "north", 5, 4, trim=WHITE)
    gate(b, 108, 322, "south", 5, 4, trim=WHITE)
    b.fill(97, 65, 318, 116, 70, 318, BLUE)
    b.door(108, 65, 318, "south")
    b.put(108, 67, 318, LAMP)
    b.fill(98, 69, 314, 115, 73, 314, BLUE)
    b.letters("EVAC", 114, 69, 313, "north")
    desk(b, 99, 316, width=4)
    b.fill(110, 65, 320, 111, 65, 321, CRATE)
    for x in (97, 116):
        b.fill(x, 70, 315, x, 76, 315, DARK)
        b.fill(x, 76, 313, x, 76, 315, WHITE)
        b.put(x, 75, 313, LAMP)
    for x in (95, 117):
        for z in range(327, 352, 6):
            b.fill(x, 64, z, x, 64, z + 3, GOLD)
    # Close both shoulders. Otherwise the quay provides a dry bypass one block east of the gate.
    yard_fence(b, 118, 315, 118, 325, h=3)
    yard_fence(b, 95, 315, 95, 323, h=3)
    yard_fence(b, 96, 324, 96, 351, h=2)
    railing(b, 117, 325, 117, 352)
    crate(b, 111, 331, n=3)
    drums(b, 108, 346, n=3)
    for x, z in ((122, 359), (154, 366), (185, 359), (216, 366)):
        container(b, x, z, CARGO[x % len(CARGO)], opened=True)
        stripe(b, x, z - 1, x + 10, z - 1)
    for x in range(113, 249, 13):
        z = 370 if x % 2 else 355
        crate(b, x, z, n=3, height=2 + x % 3)
        drums(b, x + 4, z, n=2)
    truck(b, 200, 360, flat=True)
    for x in (98, 135, 174, 221, 270):
        b.fill(x, 65, 373, x, 68, 373, DARK)
        b.put(x, 69, 373, WARM if x in (98, 174, 270) else UNLIT)
    for x in range(120, 270, 12):
        b.fill(x, 64, 364, x + 5, 64, 364, WHITE)
    for x in (105, 111):
        b.fill(x, 64, 307, x, 64, 314, WHITE)
    stripe(b, 106, 313, 110, 314)
    b.sample("T5", 107, 359)
    b.sample("T8", 218, 363)
    b.sample("rail-yard", 308, 300)
    b.sample("jetty-west", 148, 365)


def intermodal(b):
    freight(b)
    evac(b)
