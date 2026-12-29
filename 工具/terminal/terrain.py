"""Seabed, piles, surfaced quays, the approach road and the east embankment."""

import math

import numpy as np
from world import (
    AIR,
    DARK,
    FRAME,
    GOLD,
    INK,
    LAMP,
    LOW,
    PAVE,
    POST,
    ROAD,
    TRIM,
    UNLIT,
    WATER,
    WHITE,
    D,
    W,
    polygon,
    state,
)

APRON = [
    [
        (426, 80),
        (518, 80),
        (546, 162),
        (575, 169),
        (575, 282),
        (478, 282),
        (436, 312),
        (385, 312),
        (385, 295),
        (162, 295),
        (162, 324),
        (100, 324),
        (100, 215),
        (162, 215),
        (162, 202),
        (185, 202),
        (185, 105),
        (316, 105),
        (316, 142),
        (380, 142),
        (426, 120),
    ],
    [(100, 213), (390, 213), (390, 305), (165, 305), (165, 326), (100, 326)],
    [(162, 92), (315, 120), (315, 219), (180, 219), (162, 155)],
    [(453, 275), (551, 275), (551, 290), (463, 290), (463, 307), (436, 307)],
    [(300, 141), (329, 141), (329, 215), (300, 215)],
]
PIERS = [
    [(94, 321), (118, 321), (118, 354), (282, 354), (282, 375), (94, 375)],
    [(441, 84), (454, 30), (466, 33), (454, 85)],
    [(488, 84), (502, 34), (514, 38), (499, 86)],
    [(112, 84), (174, 98), (174, 105), (110, 91)],
]
TREE = state("spruce_leaves", persistent=True)
BUSH = state("oak_leaves", persistent=True)


def sea(b):
    z, x = np.ogrid[:D, :W]
    bed = 54 + np.rint(0.57 * np.cos(x / 13) + 0.45 * np.sin((x + z) / 16) + 0.55 * np.cos(z / 9))
    shore = 551 + np.maximum(0, z - 230) * 0.20 + 4 * np.sin(z / 17)
    land = x >= shore
    port = np.logical_or.reduce([polygon(p) for p in APRON])
    pier = np.logical_or.reduce([polygon(p) for p in PIERS])
    # M1 is an inset basin, not a ship placed over the fuel depot pavement.
    port[191:210, 183:235] = False
    port[194:207, 162:184] = False
    elevation = np.maximum(0, np.minimum(1, (x - shore) / 9))
    height = np.rint(62 + elevation * (2.7 + 1.6 * np.sin(z / 15) + 1.5 * np.cos(x / 9)))
    height += np.rint(np.clip((x - 597) / 32, 0, 1) * (5 + 2 * np.sin((x + z) / 14)))
    b.blocks[: 63 - LOW, :, :] = b.code(WATER)
    for y in range(LOW, 78):
        layer = b.blocks[y - LOW]
        layer[y <= bed] = b.code("stone")
        layer[y == bed] = b.code("gravel" if y % 2 else "sand")
        layer[land & (y <= height)] = b.code("dirt" if y >= 62 else "stone")
        layer[land & (y == height)] = b.code("grass_block" if y >= 64 else "gravel")
        if y <= 64:
            layer[port] = b.code("stone" if y != 64 else PAVE)
        else:
            layer[port] = b.code(AIR)
    coast = np.logical_and.reduce([np.roll(port, k, axis=i) for k in (-1, 1) for i in (0, 1)])
    rim = port & ~coast
    for y in range(55, 65):
        b.blocks[y - LOW][rim] = b.code(DARK if y < 62 else FRAME if y == 62 else TRIM)
    for y in (63, 64):
        b.blocks[y - LOW][pier & ~port] = b.code(DARK if y == 63 else TRIM)
    for p in PIERS:
        for (x1, z1), (x2, z2) in zip(p, p[1:] + p[:1]):
            n = math.ceil(math.hypot(x2 - x1, z2 - z1) / 8)
            for i in range(n):
                x = round(x1 + (x2 - x1) * i / n)
                z = round(z1 + (z2 - z1) * i / n)
                b.fill(x, 53, z, x, 64, z, FRAME)
                b.put(x, 64, z, GOLD)
    for z0, x0 in zip(*np.nonzero(rim)):
        u, v = int(x0), int(z0)
        if (u + v) % 11 == 0 and not pier[v, u] and u < 540:
            b.fill(u, 59, v, u, 64, v, INK)
            b.put(u, 65, v, POST)
    # Exposed boundaries of a schematic can face void. Keep the ocean inside the drawing.
    for y in range(55, 63):
        a = b.blocks[y - LOW]
        for side in (a[:, 0], a[:, -1], a[0], a[-1]):
            side[side == b.code(WATER)] = b.code("blue_stained_glass")
    # Guidance lights along both sloped passenger piers.
    for z0 in range(40, 80, 9):
        for x0 in (454 - (z0 - 31) // 4, 502 - (z0 - 34) // 4):
            b.fill(x0, 54, z0, x0, 65, z0, DARK)
            b.put(x0, 66, z0, LAMP)
    return height, port


def road_light(b, x, z, along=1, h=7, *, lit=True):
    b.put(x, 65, z, DARK)
    b.fill(x, 66, z, x, 64 + h, z, POST)
    b.fill(min(x, x + along * 2), 65 + h, z, max(x, x + along * 2), 65 + h, z, DARK)
    b.put(x + along * 2, 64 + h, z, LAMP if lit else UNLIT)


def tree(b, x, y, z):
    h = b.rng.randint(5, 9)
    for i in range(2, h + 1):
        b.circle(x, z, max(1, (h - i) * 0.39 + 0.7 - (i % 2) * 0.7), y + i, y + i, TREE)
    b.fill(x, y + 1, z, x, y + h - 1, z, "spruce_log")
    b.put(x, y + h + 1, z, TREE)


def roads(b, height, port):
    for z in range(D):
        # The service road bends towards the bluff without clipping the arrivals house.
        mid = round(578 + max(0, z - 218) * 0.26 + 4 * math.sin(z / 29))
        if 162 <= z <= 267:
            mid = max(mid, 586)
        for x in range(mid - 8, mid + 9):
            b.fill(x, 59, z, x, 63, z, "stone")
            b.fill(x, 65, z, x, 78, z, AIR)
            edge = abs(x - mid)
            surface = (
                TRIM if edge == 8 else WHITE if edge == 6 else GOLD if edge == 0 and z % 9 < 5 else ROAD
            )
            b.put(x, 64, z, surface)
        if z % 24 == 8:
            road_light(b, mid + 7, z, -1)
        for x in (b.rng.randrange(555, 635), b.rng.randrange(595, 636)):
            if abs(x - mid) < 12 or port[z, x] or z < 5 or z > D - 6 or (164 < z < 280 and x < 600):
                continue
            y = int(height[z, x])
            if y < 64 or b.at(x, y, z) != "grass_block":
                continue
            if b.rng.random() < 0.2 and y <= 81:
                tree(b, x, y, z)
            else:
                b.circle(x, z, 1.5, y + 1, y + 1, BUSH)
                b.put(x, y + 2, z, BUSH)
    b.fill(539, 62, 180, 579, 64, 254, PAVE)
    b.fill(539, 65, 180, 579, 77, 254, AIR)
    # A bend, then a short inbound double lane between the three storage buildings.
    b.fill(520, 64, 234, 593, 64, 245, ROAD)
    for x in range(522, 590, 9):
        b.fill(x, 64, 239, x + 4, 64, 239, WHITE)
    for z in (233, 246):
        for x in range(532, 576, 4):
            b.fill(x, 64, z, x + 1, 64, z, GOLD)
    for x, z, w, d in (
        (417, 132, 15, 137),
        (493, 132, 15, 43),
        (306, 215, 82, 8),
        (192, 166, 111, 9),
        (369, 218, 10, 76),
        (122, 216, 47, 8),
        (113, 237, 67, 8),
        (190, 138, 8, 52),
        (287, 256, 83, 8),
        (511, 164, 9, 110),
    ):
        b.fill(x, 64, z, x + w - 1, 64, z + d - 1, ROAD)
        if d > w:
            for j in range(z + 2, z + d - 4, 8):
                b.fill(x + w // 2, 64, j, x + w // 2, 64, j + 3, WHITE)
        else:
            for j in range(x + 2, x + w - 4, 8):
                b.fill(j, 64, z + d // 2, j + 3, 64, z + d // 2, WHITE)
    for x, z, dx in (
        (416, 151, 1),
        (414, 187, 1),
        (433, 206, -1),
        (415, 237, 1),
        (433, 267, -1),
        (506, 147, -1),
        (511, 171, 1),
        (382, 218, -1),
        (389, 173, -1),
        (191, 165, 1),
        (203, 157, -1),
        (364, 260, 1),
        (296, 259, -1),
        (146, 236, 1),
        (118, 229, 1),
    ):
        road_light(b, x, z, dx, lit=x not in (433, 511, 389, 296, 146, 203))
    for x in (108, 132, 158, 184, 210, 236, 265):
        road_light(b, x, 355, -1 if x % 3 else 1, 5, lit=x in (108, 158, 236))
        for z in (357, 372):
            b.fill(x, 64, z, x + 7, 64, z, GOLD)


def landscape(b):
    height, port = sea(b)
    roads(b, height, port)
