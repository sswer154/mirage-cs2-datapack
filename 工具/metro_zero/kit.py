"""Interior and architectural kit. All modules below use positions relative to the deployment anchor."""

import random

from layout import P, R, spawns
from metro_blocks import (
    AM,
    BL,
    DARK,
    DD,
    DK,
    EMBER,
    FO,
    GOLD,
    GRAPH,
    IV,
    LG,
    OR,
    SEA,
    TE,
    WH,
    WINE,
    arrow,
    b,
    box,
    circle,
    clad,
    col,
    plane,
    safe,
)


def stripe(x, y, z, X, Y, Z, tone=AM):
    for i in range(x, X + 1):
        for a in range(y, Y + 1):
            for c in range(z, Z + 1):
                b(i, a, c, tone if (i + a + c) % 4 < 2 else BL)


def logo(x, y, z, axis="x", back=TE):
    # The line emblem: enamel surround, white beveled zero and twin amber tabs.
    for i in range(-4, 5):
        a, c = (x, z + i) if axis == "x" else (x + i, z)
        for j in range(7):
            m = back
            if (abs(i) == 1 and j in (1, 5)) or (i == 0 and j in (1, 5)) or (abs(i) == 2 and 2 <= j <= 4):
                m = IV
            if abs(i) == 4 and j in (1, 2):
                m = AM
            if j in (0, 6) and abs(i) == 3:
                m = SEA
            b(a, y + j, c, m)


def beamX(x, z, Z, y, h, edge=DD, lamp=SEA):
    for a in (z, Z):
        dz = 1 if a == z else -1
        col(x, y, a, h, edge)
        for steps in range(1, 5):
            height = int((5 - steps) ** 1.35 / 1.7) + 1
            col(x, y + h - height, a + dz * steps, height, edge)
        b(x, y + 2, a, lamp)
        b(x, y + 1, a, BL)
    box(x, y + h - 1, z, x, y + h - 1, Z, edge)
    for a in range(z + 4, Z - 1, 6):
        plane(x, y + h - 2, a, x, min(a + 1, Z - 1), lamp)


def beamZ(z, x, X, y, h, edge=DD, lamp=SEA):
    for a in (x, X):
        dx = 1 if a == x else -1
        col(a, y, z, h, edge)
        for steps in range(1, 5):
            height = int((5 - steps) ** 1.35 / 1.7) + 1
            col(a + dx * steps, y + h - height, z, height, edge)
        b(a, y + 2, z, lamp)
        b(a, y + 1, z, BL)
    box(x, y + h - 1, z, X, y + h - 1, z, edge)
    for a in range(x + 4, X - 1, 6):
        plane(a, y + h - 2, z, min(a + 1, X - 1), z, lamp)


def tile(k):
    x, z, X, Z, y, h = R[k]
    base, band, floor = clad(k)
    joint = {FO: "polished_diorite", "smooth_stone": FO, DD: GRAPH, DK: DD}.get(floor, GRAPH)
    if k == "street":
        return
    for a in range(x + 2, X - 1):
        for c in range(z + 2, Z - 1):
            if (a - x) % 7 == 0 or (c - z) % 7 == 0:
                b(a, y - 1, c, joint)
            if a in (x + 2, X - 2) or c in (z + 2, Z - 2):
                b(a, y - 1, c, band if (a + c) % 12 else (GOLD if band == AM else SEA))
    if k in ("street", "square", "reactor", "hall", "depot") or k in safe:
        return
    t = y + h
    # shallow cable raceways, not floating lights
    if X - x >= Z - z:
        for i in range(x + 4, X - 2, 9):
            beamX(i, z, Z, y, h, DD, GOLD if band == AM else SEA)
        for j in (z + 3, Z - 3):
            plane(x, t - 3, j, X, j, BL)
            plane(x, t - 4, j, X, j, band)
        for j in range(z + 8, Z - 6, 9):
            for i in range(x + 7, X - 2, 9):
                col(i, t - 4, j, 4, "chain")
                plane(i - 1, t - 5, j, i + 2, j, DD)
                plane(i, t - 6 if h >= 11 else t - 5, j, i + 1, j, SEA)
    else:
        for j in range(z + 5, Z - 1, 10):
            beamZ(j, x, X, y, h, DD, GOLD if band == AM else SEA)
        for i in (x + 3, X - 3):
            plane(i, t - 3, z, i, Z, BL)
            plane(i, t - 4, z, i, Z, band)
        for i in range(x + 7, X - 5, 8):
            for j in range(z + 7, Z - 3, 10):
                col(i, t - 4, j, 4, "chain")
                plane(i, t - 5, j - 2, i, j + 1, DD)
                plane(i, t - 5, j - 1, i, j, SEA)
    # Wall modules. White cap, joint lines, dark plinth, numbered loom.
    for a in range(x + 1, X):
        for j in [z, Z]:
            if (a - x) % 6 == 0:
                col(a, y, j, h, "polished_basalt")
            elif (a - x) % 6 in (1, 2):
                b(a, y + 4, j, WH)
            if h >= 10 and (a - x) % 6 in (2, 3, 4):
                col(a, y + h - 5, j, 3, "cyan_stained_glass" if (a + j) % 7 else SEA)
    for j in range(z + 1, Z):
        for a in [x, X]:
            if (j - z) % 8 == 0:
                col(a, y, j, h, DD)
            if (j - z) % 8 in (2, 3):
                b(a, y + 4, j, IV)
            if h > 10 and (j - z) % 8 in (2, 3, 4, 5):
                col(a, y + h - 5, j, 3, DARK if (a + j) % 9 else GOLD)


def kit(x, y, z, dx=1, dz=1, h=2, mat="stripped_spruce_log"):
    # Flight case includes corner guards, latch and openable-looking lid, no actual inventory.
    box(x, y, z, x + dx, y + h - 1, z + dz, mat)
    for i in [x, x + dx]:
        for j in [z, z + dz]:
            col(i, y, j, h, "stripped_dark_oak_log" if mat == "stripped_spruce_log" else GRAPH)
    if dx >= 2:
        b(x + 1, y + h - 1, z, LG)
    if dz >= 2:
        b(x, y + h - 1, z + 1, LG)


def column(x, y, z, h, mat="quartz_pillar", mark=TE, r=1):
    plane(x - r, y, z - r, x + r, z + r, DD)
    col(x, y, z, h, mat)
    if r:
        for dx, dz in ((0, 1), (0, -1), (1, 0), (-1, 0)):
            a = x + dx
            c = z + dz
            col(a, y + 1, c, h - 1, mat)
            b(a, y + 2, c, mark)
            b(a, y + 3, c, mark)
            if h >= 7:
                b(a, y + 4, c, SEA)
                b(a, y + h - 3, c, GRAPH)
        plane(x - r, y + h - 2, z - r, x + r, z + r, DD)
        plane(x - r, y + h - 1, z - r, x + r, z + r, mark)


def desk(x, y, z, X, Z, color=TE):
    box(x, y, z, X, y + 1, Z, GRAPH)
    plane(x, y + 1, z, X, Z, color)
    if x < X:
        for i in range(x + 1, X, 3):
            b(i, y + 2, z, BL)
            b(i, y + 2, Z, "cyan_stained_glass" if i % 3 else SEA)
    else:
        for j in range(z + 1, Z, 3):
            b(x, y + 2, j, SEA if j % 2 else DARK)


def tendril(x, y, z, dx, dz, n, seed=346):
    # Garnet coral grows in stepped, irregular fans from an anchored vein.
    rnd = random.Random(seed + x * 561 + z * 347)
    for i in range(n):
        a = x + dx * i
        c = z + dz * i
        h = rnd.randint(1, max(2, 8 - i // 2))
        for j in range(h):
            u = a + (j // 3) * dx
            w = c + (j // 3) * dz
            m = rnd.choice(("red_nether_bricks", WINE, "crimson_hyphae", "red_concrete", WINE))
            if j == h - 1 and i % 3 == 1:
                m = EMBER
            if j and j % 3 == 0:
                b(u - dx, y + j, w - dz, WINE)
            b(u, y + j, w, m)
            if j < 2 or j == 4:
                t = 1 if i % 2 else -1
                b(u - dz * t, y + j, w + dx * t, "red_stained_glass" if j >= 1 else "nether_bricks")
            if j == 1 and i % 5 == 0:
                b(u, y + j, w, "shroomlight")


def supply(k):
    x, z, X, Z, y, h = R[k]
    cx = (x + X) // 2
    cz = (z + Z) // 2
    for j in (z + 1, Z - 1):
        if k in ("drainSafe",):
            continue
        if k == "midSafe" and j == Z - 1:
            continue
        for i in range(x + 2, X - 1):
            if k == "lastSafe" and j == Z - 1 and 317 <= i <= 321:
                continue
            if i in range(cx - 2, cx + 3) and j == z + 1:
                col(i, y, j, 5, TE if abs(i - cx) == 2 else "warped_planks")
                if i == cx:
                    col(i, y + 1, j, 3, SEA)
                if abs(i - cx) <= 1:
                    b(i, y + 2, j, SEA)
            else:
                col(i, y, j, 4, DD if i % 4 == 0 else "waxed_weathered_cut_copper")
                b(i, y + 3, j, DARK if i % 4 else GOLD)
                b(i, y + 1, j, "iron_trapdoor[half=top]" if i % 2 == 0 else "polished_basalt")
        plane(x + 1, y + 4, j, X - 1, j, WH)
    if k == "drainSafe":
        for i in (x + 1, X - 1):
            for j in range(z + 3, Z - 2):
                col(i, y, j, 4, "warped_planks" if j % 3 else GRAPH)
                if j % 3:
                    b(i, y + 2, j, SEA if j % 2 else TE)
            plane(i, y + 4, z + 3, i, Z - 3, WH)
    if k == "midSafe":
        for j in range(z + 3, Z - 3):
            col(X - 1, y, j, 3, DD)
            b(X - 1, y + 2, j, SEA if j % 2 else TE)
    if k == "lastSafe":
        plane(317, y - 1, 161, 321, 163, AM)
        stripe(317, y - 1, 163, 321, y - 1, 163)
        box(318, y, 163, 320, y + 1, 163, "waxed_cut_copper")
        b(319, y + 1, 163, SEA)
        plane(317, y + 3, 163, 321, 163, AM)
    circle(cx, y - 1, cz, 4.6, "dark_prismarine", 3.7)
    for i in (-4, 4):
        for j in (-3, 3):
            b(cx + i, y - 1, cz + j, SEA)
    for j in (-3, 3):
        plane(x + 2, y + h - 1, cz + j, X - 2, cz + j, GRAPH)
        plane(x + 4, y + h - 1, cz + j, X - 4, cz + j, SEA)
    for i in (x + 3, X - 3):
        plane(i, y + h - 1, z + 1, i, Z - 1, DD)
    plane(cx - 3, y + h - 1, cz - 1, cx + 3, cz + 1, TE)
    plane(cx - 2, y + h - 1, cz, cx + 2, cz, SEA)
    for a in (x + 1, X - 1):
        for j in (z + 1, Z - 1):
            col(a, y, j, h, BL)
            col(a, y + 1, j, 3, SEA)


def portals():
    # Low indicators are flush. No player can become stuck in a spawn alcove.
    for key, (x, y, z) in spawns.items():
        if key.startswith("vent_"):
            continue
        plane(x - 1, y - 1, z - 1, x + 1, z + 1, DK)
        b(x, y - 1, z, "waxed_copper_grate")
        for i in (-1, 1):
            b(x + i, y - 1, z, OR)
    for key in [
        "plaza_nest",
        "mall_nest",
        "nest",
        "freight_n",
        "freight_s",
        "pumpNest",
        "filterNest",
        "hatch_n",
        "hatch_s",
    ]:
        x, y, z = P[key]
        circle(x, y - 1, z, 2.6, "red_nether_bricks")
        for i, j in ((0, 2), (1, -1), (-2, -1)):
            b(x + i, y - 1, z + j, EMBER)
    for key in ["barrel", "road_barrel", "yard_barrel", "wardCryo", "chill"]:
        x, y, z = P[key]
        b(x, y - 1, z, SEA if key in ("wardCryo", "chill") else GOLD)
    for key in ["lockGrid", "grid"]:
        x, y, z = P[key]
        for dx in (-2, 0, 2):
            for j in range(z - 5, z + 6):
                b(x + dx, y - 1, j, TE if j % 2 else SEA)
    # Put arrows at ground level. Never alter the stair shape.
    for x, z, d, y in [
        (6, 0, "e", 0),
        (19, 0, "e", 0),
        (36, 0, "e", 0),
        (60, 0, "e", 0),
        (85, 0, "e", 0),
        (99, 9, "s", 0),
        (107, 16, "e", 0),
        (125, 16, "e", 0),
        (151, 16, "e", 0),
        (165, 16, "e", 0),
        (179, 16, "e", 0),
        (220, 16, "e", -6),
        (231, 16, "e", -6),
        (254, -2, "e", -6),
        (278, -2, "e", -6),
        (292, -2, "e", -6),
        (310, -2, "e", -6),
        (322, -2, "e", -6),
        (284, 15, "s", -10),
        (296, 17, "e", -10),
        (313, 17, "e", -10),
        (353, -1, "e", -6),
        (373, 5, "s", -6),
        (373, 28, "s", -6),
        (373, 47, "s", -6),
        (373, 68, "s", -6),
        (361, 72, "w", -6),
        (344, 72, "w", -6),
        (319, 72, "w", -6),
        (298, 72, "w", -6),
        (278, 72, "w", -6),
        (243, 72, "w", -6),
        (192, 72, "w", -6),
        (177, 72, "w", -6),
        (156, 72, "w", -6),
        (145, 76, "w", -6),
        (122, 76, "w", -12),
        (100, 76, "w", -12),
        (71, 86, "w", -12),
        (45, 86, "w", -12),
        (25, 90, "s", -12),
        (25, 106, "s", -12),
        (25, 128, "s", -12),
        (25, 142, "s", -12),
        (41, 141, "e", -12),
        (51, 155, "e", -12),
        (87, 166, "e", -12),
        (103, 180, "e", -12),
        (114, 166, "e", -12),
        (126, 180, "e", -12),
        (166, 141, "e", -12),
        (177, 155, "e", -12),
        (190, 148, "e", -12),
        (224, 148, "e", -12),
        (253, 157, "e", -12),
        (283, 157, "e", -12),
        (298, 157, "e", -12),
        (328, 157, "e", -12),
    ]:
        arrow(x, y, z, d)
