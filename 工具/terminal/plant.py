"""Freight stores, blast line, industrial tanks and the pump intake below the quay."""

import math

from bounds import depot_line
from facade import paint_sign, tilted
from kit import (
    CARGO,
    awning,
    container,
    crate,
    desk,
    drums,
    gate,
    railing,
    shelf,
    stripe,
    tent,
    truck,
    yard_fence,
)
from plan import ACCESS, FAILURE, GATES, POINTS, SALLY_X, SALLY_Z, SHAFT, TANKS
from world import (
    AIR,
    BLUE,
    BOX,
    COPPER,
    DARK,
    FRAME,
    GOLD,
    GREEN,
    INK,
    IRON,
    LAMP,
    PALE,
    PAVE,
    RED,
    RUST,
    TEAL,
    TRIM,
    UNLIT,
    WATER,
    WHITE,
    state,
)


def warehouses(b):
    for i, (x, z) in enumerate(((469, 235), (508, 250)), 1):
        store = tilted(b, "FREIGHT-" + str(i), x, z, 26, 67, 78, wall=PALE, band=RUST if i == 1 else TEAL)
        store.entrance(b, "south", x - 7, 6, 6)
        store.entrance(b, "north", x + 7, 5, 6)
        store.entrance(b, "east", z + 4, 4, 5)
        store.entrance(b, "west", z - 5, 4, 5)
        for j in range(-2, 3):
            w = z + j * 11
            a = x - 3 * j
            if j not in (0,):
                shelf(b, a - 9, w - 2, 7, tall=5)
                shelf(b, a + 4, w + 3, 6, tall=5)
                crate(b, a - 7, w + 1, n=3, height=3 if j % 2 else 2)
            b.fill(a - 10, 75, w, a + 10, 76, w, FRAME)
            for c in (a - 10, a + 10):
                b.fill(c, 65, w, c, 77, w, IRON)
                b.put(c, 66, w, GOLD)
            if j == 1 and i == 2:
                b.ceiling(a, 71, w, chain=3)
        desk(b, x - 2, z + 7)
        truck(b, x - 5, z - 7, flat=True)
        b.mezzanine(x - 11, 71, z + 11, x + 1, z + 23, PAVE)
        b.posts([(x - 10, z + 12), (x, z + 22)], 65, 70, TEAL)
        b.stairs(x + 3, 64, z + 4, "south", 7, width=2)
        # Landing extension joins the open side of the loading platform.
        b.fill(x + 1, 71, z + 11, x + 5, 71, z + 13, PAVE)
        b.fill(x + 4, 65, z + 12, x + 4, 70, z + 12, FRAME)
        railing(b, x - 11, z + 11, x + 1, z + 11, h=72)
        desk(b, x - 6, z + 17, y=72)
        crate(b, x - 10, z + 19, y=72, height=1)
        b.sample("FREIGHT-landing-" + str(i), x - 2, z + 14, 73)
    # The bent northern fence gives the two western supply positions a service lane.
    yard_fence(b, 406, 145, 406, 190, h=5)
    yard_fence(b, 406, 190, 434, 190, h=5)
    tent(b, 410, 151, w=11, d=13)
    tent(b, 439, 157, w=11, d=11)
    for x, z in ((411, 171), (422, 161), (445, 177), (459, 190), (484, 188), (490, 196)):
        crate(b, x, z, n=3, height=2)
    desk(b, 470, 183)
    truck(b, 454, 176, flat=True)
    truck(b, 490, 205, body=BLUE)
    drums(b, 427, 166)
    for x, z in ((469, 196), (522, 281), (441, 264), (492, 275)):
        crate(b, x, z, n=3)
    # Diagonal precast blast wall to the south of the ramps and behind D3.
    for x in range(434, 565):
        z = depot_line(x)
        b.fill(x, 65, z - 1, x, 69, z, PALE if x % 7 else FRAME)
        b.fill(x, 69, z - 1, x, 70, z, TEAL)
        if x % 7 == 0:
            b.put(x, 66, z - 1, GOLD)
    truck(b, 488, 289, flat=True)
    container(b, 513, 297, CARGO[2])
    container(b, 513, 297, CARGO[4], y=68)
    crate(b, 542, 276, n=3)
    # Heavy gate and rear tool shelter. The door leaves retract across the full 7 × 5 sill.
    yard_fence(b, 434, 190, 434, 284, h=6)
    b.fill(434, 65, 228, 434, 73, 244, FRAME)
    b.fill(432, 71, 228, 436, 72, 244, TEAL)
    for j in (230, 242):
        b.fill(433, 65, j, 435, 72, j, IRON)
        b.fill(435, 66, j, 435, 69, j, GOLD)
        b.put(435, 70, j, LAMP)
    b.fill(*GATES["heavy"][0], *GATES["heavy"][1], IRON)
    for j in range(233, 240):
        b.put(434, 65, j, INK if j % 2 else GOLD)
        b.put(434, 69, j, GOLD if j % 2 else INK)
    stripe(b, 436, 231, 436, 241)
    stripe(b, 432, 231, 432, 241)
    b.fill(415, 65, 224, 425, 68, 224, TEAL)
    awning(b, 415, 224, 11)
    desk(b, 421, 226)
    b.sample("SZ-1", 436, 236)


def tank(b, x, z, diameter, h, index):
    """Diameters, not radii. Even sizes have a half-cell center. Ladders stop two blocks short."""
    d = diameter
    r = d / 2
    k = int(r)
    shift = 0.5 if d % 2 == 0 else 0
    ox, oz = x - shift, z - shift
    b.tanks.append({"id": index, "center": [x, 65, z], "diameter": d, "roof": h})
    for i in range(x - k, x - k + d):
        for j in range(z - k, z - k + d):
            u, w = i - ox, j - oz
            dist = math.hypot(u, w)
            if dist > r:
                continue
            if dist > r - 1.4:
                b.fill(i, 65, j, i, h - 1, j, WHITE if d == 32 else PALE)
                b.put(i, 65, j, DARK)
                for y in range(68, h - 1, 4):
                    b.put(i, y, j, "smooth_quartz")
                b.put(i, h - 2, j, RED if d == 32 else TEAL if d == 21 else GOLD)
                if d >= 21 and (i + j) % 4 == 0:
                    b.put(i, h - 1, j, IRON)
            b.put(i, h, j, IRON if dist > r - 1.4 else TRIM)
    b.circle(x, z, 2, h, h, TEAL)
    b.put(x, h, z, INK)
    # A ladder placed on the southern tangent. A continuous collar covers the hatch.
    tangent = z - k + d
    b.fill(x, 65, tangent - 1, x, h, tangent - 1, TRIM)
    b.fill(x, 67, tangent, x, h - 1, tangent, state("ladder", facing="south"))
    b.put(x, h, tangent, FRAME)
    if d == 32:
        # A single weathered band, a flanged downpipe and an inspection hatch.
        b.fill(x - 3, 65, tangent - 1, x - 3, h - 2, tangent - 1, COPPER)
        b.fill(x - 3, 65, tangent, x - 3, 66, tangent, IRON)
        b.put(x - 3, h - 1, tangent - 1, UNLIT)


def fuel(b):
    for i, spec in enumerate(TANKS, 1):
        tank(b, *spec, i)
    # Transfer line parallel to the large tanks, crossing the maintenance lane on trestles.
    for x in range(249, 345):
        z = 172 + (x - 248) // 4
        for j in (0, 2):
            b.fill(x, 70, z + j, x, 70, z + j + 1, COPPER if j else TEAL)
        if (x - 249) % 12 == 0:
            b.fill(x, 69, z - 1, x, 69, z + 4, FRAME)
            for w in (z - 1, z + 4):
                b.fill(x, 53 if b.at(x, 64, w) == AIR else 65, w, x, 68, w, IRON)
                b.put(x, 66, w, GOLD)
    # A non-climbable service loop. Stairs stay away from tank ladders.
    b.fill(372, 69, 249, 400, 69, 252, FRAME)
    b.posts([(x, z) for x in (373, 385, 399) for z in (249, 252)], 65, 68, TEAL)
    railing(b, 372, 249, 400, 249, h=70)
    railing(b, 372, 252, 400, 252, h=70)
    b.stairs(367, 64, 250, "east", 5, width=2)
    b.stairs(405, 64, 250, "west", 5, width=2)
    for x in (373, 385, 399):
        b.put(x, 68, 251, UNLIT)
        b.put(x, 70, 249, "cobweb")
    b.sample("catwalk", 382, 250, 71)
    truck(b, 406, 205, cab=TEAL, flat=True)
    crate(b, 422, 211, n=3)
    drums(b, 411, 235, n=5)
    truck(b, 385, 230, body=TEAL)
    b.fill(323, 65, 218, 323, 68, 227, BLUE)
    b.fill(323, 68, 218, 331, 69, 227, DARK)
    b.posts([(331, 218), (331, 227)], 65, 68, IRON)
    crate(b, 325, 221, n=3, height=1)
    # Only the plant side has plates. A key-controlled inner grille prevents a premature
    # crossing which would strand the last player on the wrong side of the tank farm.
    z = SALLY_Z
    yard_fence(b, 307, z, 434, z, h=5)
    for x in SALLY_X:
        gate(b, x, z, "south", 1, 2, trim=TEAL)
        b.door(x, 65, z, "south")
        b.gates.append((x, 65, z))
        b.put(x, 65, z - 1, "stone_pressure_plate")
        for i in (x - 1, x + 1):
            b.fill(i, 65, z - 2, i, 68, z, FRAME)
            b.put(i, 66, z - 2, GOLD)
        b.fill(x, 67, z - 2, x, 68, z - 1, TEAL)
        b.fill(x, 65, z - 2, x, 66, z - 2, IRON)
        b.put(x, 64, z + 1, WHITE)
    b.sample("oil-exit", 351, 259)


def pumps(b):
    tilted(b, "PS", 234, 151, 23, 43, 74, wall=BLUE, band=TEAL)
    # A straight three-wide shutter inside the skew blue shell. Its two cheeks
    # return to the outer wall so even a diagonal jump cannot clear the opening.
    b.fill(240, 65, 158, 246, 68, 160, AIR)
    b.fill(240, 64, 158, 246, 64, 160, PAVE)
    for z in (157, 161):
        b.fill(241, 65, z, 245, 69, z, DARK)
        b.put(245, 66, z, GOLD)
    b.fill(241, 68, 157, 245, 69, 161, TEAL)
    b.fill(*GATES["pump_gate"][0], *GATES["pump_gate"][1], IRON)
    b.fill(242, 69, 154, 244, 73, 164, BLUE)
    paint_sign(b, "PS", 245, 69, 162, "east", BLUE, WHITE)
    b.put(244, 68, 159, LAMP)
    # Sealed concrete tank, with a Y=59 drainage gutter alongside a dry ledge.
    b.fill(225, 58, 137, 234, 64, 171, TEAL)
    b.fill(226, 64, 138, 233, 68, 170, AIR)
    b.fill(*SHAFT[0], *SHAFT[1], WATER)
    b.fill(226, 59, 138, 231, 59, 170, PAVE)
    b.fill(232, 59, 163, 233, 59, 165, PAVE)
    b.fill(226, 60, 169, 228, 61, 170, IRON)
    b.put(226, 60, 169, BOX)
    for z in range(140, 171, 6):
        b.put(225, 65, z, GOLD)
        b.put(234, 65, z, GOLD)
        if z in (146, 164):
            b.put(225, 62, z, LAMP)
    for x in (225, 234):
        railing(b, x, 137, x, 171)
        # No jumping into the live pump, even from the handrail posts.
        b.fill(x, 66, 137, x, 71, 171, "barrier")
    for z in (137, 171):
        railing(b, 226, z, 233, z)
        b.fill(226, 66, z, 233, 71, z, "barrier")
    b.fill(235, 58, 154, 239, 64, 166, FRAME)
    b.fill(236, 60, 156, 238, 68, 165, AIR)
    b.fill(235, 60, 163, 238, 62, 165, AIR)
    b.fill(*ACCESS[0], *ACCESS[1], IRON)
    b.stairs(236, 59, 160, "north", 5)
    b.put(235, 63, 161, LAMP)
    b.put(239, 66, 156, LAMP)
    for x in (235, 239):
        railing(b, x, 156, x, 166)
    railing(b, 236, 166, 238, 166)
    stripe(b, 235, 154, 239, 154)
    b.sample("PS-stair", 237, 162, 61)
    b.sample("PS-safe", 229, 168, 61)
    # Two reversible pump sets on raised concrete plinths and a ceiling manifold.
    for x, z in ((233, 134), (229, 134), (240, 143)):
        b.fill(x - 1, 65, z - 1, x + 1, 65, z + 1, DARK)
        b.circle(x, z, 1.3, 66, 67, TEAL)
        b.put(x, 68, z, IRON)
        b.fill(x, 69, z, x, 72, z, COPPER)
    for x in (228, 232):
        b.fill(x, 72, 134, x, 72, 167, COPPER)
        for z in (134, 141, 153, 165):
            b.fill(x - 1, 71, z, x + 1, 71, z, DARK)
            b.put(x, 73, z, IRON)
            if (x, z) in [(232, 141), (228, 165)]:
                b.put(x, 70, z, LAMP)
    b.fill(237, 65, 132, 241, 66, 132, TEAL)
    b.put(239, 66, 132, "chiseled_copper")
    b.put(239, 67, 132, "lever[face=floor,facing=north]")
    b.put(240, 66, 132, RED)
    b.ceiling(242, 69, 138, chain=4)


def supplies(b):
    for key, (x, y, z) in POINTS.items():
        if key.startswith("ep"):
            b.fill(x, y, z, x, y + 2, z, BLUE)
            b.put(x, y + 1, z, RED if key == FAILURE else GREEN)
            b.put(x, y + 3, z, LAMP if key == FAILURE else UNLIT)
        elif key.startswith(("key", "sz")) or key in ("emergency", "kit"):
            b.put(x, y, z, BOX)
            b.put(x, y - 1, z, GOLD)
            b.put(x, y + 1, z, AIR)


def industrial_quarter(b):
    warehouses(b)
    fuel(b)
    pumps(b)
    supplies(b)
