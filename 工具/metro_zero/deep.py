"""Flood works, evacuation route, triage ward and reactor chamber."""

import math

from kit import column, desk, kit, logo, stripe, tendril
from layout import D, P
from metro_blocks import (
    AM,
    BL,
    CU,
    DARK,
    DD,
    DK,
    EMBER,
    FO,
    GL,
    GOLD,
    GRAPH,
    IR,
    IV,
    LG,
    PE,
    SEA,
    TE,
    WH,
    WINE,
    at,
    b,
    box,
    circle,
    col,
    plane,
    wall,
)


def vessel(x, y, z, r, h, mat=CU, vents=TE):
    circle(x, y, z, r + 1, DK)
    for j in range(1, h):
        outer = r + 0.5 if j in (2, h - 2) else r
        tint = mat if j not in (2, h - 2) else GRAPH
        circle(x, y + j, z, outer, tint, max(0, r - 1.1))
    circle(x, y + h - 1, z, r - 1, DD)
    for dx, dz in [(1, 0), (-1, 0), (0, 1), (0, -1)]:
        for j in range(3, h - 2):
            b(x + r * dx, y + j, z + r * dz, vents if j % 3 else SEA)


def well(x, y, z, r):
    circle(x, y - 1, z, r + 1.5, GRAPH)
    circle(x, y - 1, z, r + 0.4, "waxed_weathered_cut_copper")
    circle(x, y - 1, z, r, DARK)
    circle(x, y - 2, z, r - 1, "dark_prismarine")
    circle(x, y - 2, z, r - 1.4, SEA, r - 2.7)
    circle(x, y - 1, z, r - 1.7, GL)
    circle(x, y, z, 2, DD)
    col(x, y + 1, z, 3, CU)
    for j in (-1, 1):
        plane(x + j, y + 2, z, x + 4 * j, z, BL)
        plane(x, y + 2, z + j, x, z + 4 * j, BL)
        b(x + j * 4, y + 2, z, AM)
        b(x, y + 2, z + j * 4, AM)
    for dx, dz in ((1, 0), (-1, 0), (0, 1), (0, -1)):
        col(x + dx * r, y, z + dz * r, 2, DD)
        b(x + dx * r, y + 1, z + dz * r, GOLD)


def pump():
    # Vertical impeller stacks with branched delivery lines.
    for x, z, r in [(164, 59, 5), (167, 86, 5), (152, 85, 3)]:
        vessel(x, -6, z, r, 10)
        circle(x, 4, z, r - 1, AM)
        circle(x, 5, z, 2, DD)
        box(x - 1, 6, z - 1, x + 1, 9, z + 1, CU)
        for j in (56, 89):
            if abs(j - z) < 7:
                box(x - 1, 5, z - 1, x + 1, 6, j, CU)
    for j in (50, 95):
        for t in (-1, 2, 5):
            box(142, t, j, 182, t + 1, j + 1, CU)
            for i in range(144, 183, 6):
                box(i, t, j, i, t + 1, j + 1, "waxed_cut_copper")
    for x, z in ((155, 66), (169, 78), (160, 80), (175, 59)):
        kit(x, -6, z, 1, 2, 2, LG)
    for x in [145, 155, 176]:
        plane(x, 2, 52, x, 92, TE)
        for z in (55, 70, 86):
            col(x, 3, z, 6, "chain")
            b(x, 1, z, SEA)
    tendril(148, -6, 61, 1, 0, 7)
    logo(142, -1, 76)


def sewage():
    for x, z, r in [(97, 62, 8), (112, 90, 7), (114, 63, 5), (79, 65, 5), (79, 95, 4)]:
        well(x, -12, z, r)
    for z in (53, 101):
        for x in range(71, 127, 10):
            column(x, -12, z, 15, DD, CU)
        for h in (-7, -5):
            plane(66, h, z, 126, z, CU)
    for i in (73, 84, 103, 121):
        plane(i, -4, 54, i, 101, GRAPH)
    tendril(88, -12, 95, 1, 0, 8)
    for i, j in ((75, 75), (85, 81), (103, 82), (115, 72)):
        kit(i, -12, j, 3, 1, 2, "waxed_exposed_cut_copper")


def sluice():
    # Two giant closed bulkheads and elevated spillways beyond the control room.
    for i in (16, 35):
        for x in range(i - 7, i + 8):
            for y in range(-12, 2):
                b(x, y, 52, DD if (x - i) % 4 == 0 or y % 3 == 0 else "dark_prismarine")
                if abs(x - i) == 7:
                    col(x, -12, 53, 14, BL)
        stripe(i - 6, -10, 53, i + 6, -10, 53)
        plane(i - 6, -3, 53, i + 6, 53, TE)
        for x in (i - 5, i + 5):
            col(x, -5, 53, 2, GOLD)
    for i in (14, 35):
        for j in (67, 98):
            column(i, -12, j, 14, FO, CU)
            for d in (-1, 1):
                b(i + d, -9, j, AM)
    for i in (18, 31):
        for z in (71, 98):
            desk(i, -12, z, i + 2, z + 1)
    for j in (69, 100):
        plane(3, -4, j, 49, j, AM)
        for i in range(4, 48, 6):
            b(i, -5, j, GOLD)
    for j in range(54, 112, 5):
        for i in (3, 49):
            col(i, -11, j, 10, CU)
            b(i, -9, j, IR)
    desk(18, -12, 94, 22, 94, AM)
    b(22, -9, 94, "lever[face=floor,facing=south]")
    for i in (21, 29):
        col(i, -12, 110, 10, GRAPH)
        stripe(i, -11, 110, i, -8, 110)
    logo(25, -7, 111, "z")


def drain_detail():
    # Controls are on the south bank. The switch is marked with a chassis and lamp.
    wall(119, 181, 121, 181, -12, 3, GRAPH)
    b(120, -10, 181, "ochre_froglight")
    b(121, -10, 181, TE)
    # Pressure and distance markings
    for i, j in D["bridges"]:
        for side in (-1, 1):
            z = j + side * 10
            if at(i, -12, z) != "air":
                continue
            plane(i - 2, -9, z, i + 2, z, TE)
            for xx in (i - 2, i + 2):
                b(xx, -9, z, GOLD)
    # A ceiling line stays clear of enemy and player heads.
    for x1, x2, j in [(34, 54, 148), (86, 129, 173), (164, 187, 148)]:
        for x in range(x1, x2):
            plane(x, -3, j - 1, x, j + 1, DK)
            for side in (-1, 1):
                xx = x
                zz = j + 8 * side
                if x % 7 in (5, 6):
                    b(xx, -9, zz, GOLD)
                if x % 7 == 3:
                    for a in range(4, 10):
                        col(x, -2 - (a - 4), j + side * a, 2, DD)
                    b(x, -2, j + side * 4, SEA)
            if x % 7 in (0, 1, 2):
                b(x, -3, j, "verdant_froglight")


def ward():
    # Repeated treatment bays, mobile divisors and forced-air exhaust hoods.
    for i in (229, 239, 249):
        for j in (133, 165):
            plane(i - 4, -5, j - 2, i + 4, j + 4, IV)
            plane(i - 3, -5, j, i + 3, j, SEA)
            for dx in (-3, 3):
                col(i + dx, -12, j, 7, PE)
                for dz in range(1, 5):
                    col(i + dx, -12, j + dz, 5, GL if dz % 4 else IV)
            for dx in (-3, 3):
                col(i + dx, -4, j, 5, "chain")
            plane(i - 2, -12, j + 1, i + 1, j + 2, TE)
            plane(i - 2, -11, j + 1, i + 1, j + 2, WH)
            plane(i - 2, -11, j + 1, i - 2, j + 2, "light_blue_concrete")
            col(i + 2, -12, j + 1, 3, GRAPH)
            b(i + 2, -10, j + 1, "verdant_froglight")
    for x, z in ((220, 157), (254, 145), (229, 155), (244, 143)):
        desk(x, -12, z, x + 4, z + 1, WH)
    for x in (219, 263):
        col(x, -10, 156, 3, SEA)
        plane(x, -9, 155, x, 157, SEA)
    tendril(236, -12, 129, 1, 0, 8)
    tendril(249, -12, 174, 1, 0, 6)
    for i in (238, 244):
        plane(i, -8, 138, i, 146, DD)
        col(i, -7, 145, 8, "chain")


def hatchery():
    for i, z in [(282, 142), (298, 134), (283, 164), (297, 170)]:
        vessel(i, -12, z, 2, 9, "red_stained_glass", "orange_stained_glass")
        col(i, -11, z, 6, "shroomlight")
        for n in (-1, 1):
            col(i + n, -11, z, 5, "nether_wart_block")
        col(i, -3, z, 7, DD)
    for z in (131, 181):
        tendril(286, -12, z, 1, 0, 7)
    for z in (142, 172):
        stripe(286, -4, z, 293, -4, z)
        for i in (286, 293):
            col(i, -3, z, 7, BL)
    for z in range(131, 188):
        for i in (277, 302):
            b(i, -6, z, DK)
            if z % 3 != 0:
                col(i, -10, z, 4, WINE if z % 7 else "red_stained_glass")
    logo(302, -6, 157, "x", TE)


def reactor():
    x, z, y = 356, 157, -12
    for i in range(x - 21, x + 22):
        for j in range(z - 21, z + 22):
            a, c = i - x, j - z
            r = math.hypot(a, c)
            theta = math.atan2(c, a)
            if abs(a) + abs(c) > 30:
                continue
            if r < 19.8:
                b(i, y - 1, j, DD)
            if 16.5 < r < 17.6:
                b(i, y - 1, j, BL if int(12 * (theta + math.pi)) % 4 == 0 else IV)
            if 13.25 < r < 14:
                b(i, y - 1, j, "chiseled_deepslate")
            if 6.6 < r < 7.45 and int(16 * (theta + math.pi)) % 8 < 5:
                b(i, y - 1, j, LG)
            if r < 4:
                b(i, y - 1, j, DK)
            if abs(c) == 3 and abs(a) > 6:
                b(i, y - 1, j, AM if a % 4 else GOLD)
            # Continuous catwalk in the corner cuts, carried on full-height buttresses.
            if abs(a) + abs(c) >= 28 or abs(a) >= 19 or abs(c) >= 19:
                b(i, y + 6, j, GRAPH)
                if abs(a) + abs(c) == 28 or abs(a) == 19 or abs(c) == 19:
                    b(i, y + 7, j, AM if (a + c) % 6 == 0 else DD)
                if (i + j) % 5 == 0:
                    b(i, y + 5, j, GOLD)
            if abs(a) + abs(c) == 30 or abs(a) == 21 or abs(c) == 21:
                col(i, y + 2, j, 2, "red_nether_bricks")
                col(i, y + 11, j, 2, "waxed_exposed_cut_copper")
                if (i + j) % 7 == 1:
                    col(i, y + 12, j, 8, WINE)
                    b(i, y + 16, j, "shroomlight")
    # Four armored brackets carry the central containment core.
    for dx, dz in ((1, 0), (-1, 0), (0, 1), (0, -1)):
        for d in (-7, 7):
            i = x + 19 * dx + d * dz
            j = z + 19 * dz + d * dx
            column(i, y, j, 26, DD, "waxed_cut_copper")
        for t in range(6, 22):
            for i in range(-1, 2):
                col(x + dx * t + i * dz, 6, z + dz * t + i * dx, 6, GRAPH if abs(i) else "polished_basalt")
                if abs(i):
                    b(x + dx * t + i * dz, 6, z + dz * t + i * dx, AM if t % 6 else GOLD)
                if t > 13 and not i:
                    col(x + dx * t, 12, z + dz * t, 2, DD)
    for h, rad in [(1, 7), (2, 8), (3, 9), (5, 10), (8, 11), (9, 11), (12, 12), (13, 13)]:
        circle(x, h, z, rad + 0.5, DK, max(0, rad - 2))
        if h in (2, 5, 9, 13):
            circle(x, h, z, rad, IR if h == 2 else "waxed_exposed_cut_copper", rad - 1)
    for h in range(14):
        rad = 5 if h < 3 else 7 if h < 7 else 8
        for a in range(-rad, rad + 1):
            for c in range(-rad, rad + 1):
                if a * a + c * c > rad * rad:
                    continue
                tone = (WINE, "crimson_hyphae", "red_nether_bricks", "red_concrete")[(a * a + c * h + h) % 4]
                if (a * 5 + c * 2 + h // 2) % 9 == 0:
                    tone = "shroomlight" if h % 2 else EMBER
                b(x + a, h, z + c, tone)
    for u, w, depth in ((-4, 1, 3), (1, 3, 2), (3, -1, 4), (0, -3, 3), (-2, -2, 5), (6, 1, 2)):
        for d in range(depth):
            b(x + u, -d, z + w, WINE if d < depth - 1 else EMBER)
            if d < depth - 1:
                b(x + u - 1, -d, z + w, "red_stained_glass")
    for z_ in (146, 168):
        circle(x, y - 1, z_, 3.6, BL)
        circle(x, y - 1, z_, 3, CU)
        circle(x, y - 1, z_, 2.2, SEA)
        circle(x, y - 1, z_, 1.3, DD)
    logo(376, -6, z, "x", TE)
    # Stalactites grow down from the vaulted roof, never through the walking lanes.
    for a, c in [(-13, 8), (13, 9), (9, -14), (-12, -11), (0, -18), (7, 17)]:
        for i in range(6):
            h = 4 + ((a + i * 7 + c) % 6)
            col(x + a + i % 3, 14 - h, z + c + i // 3, h, WINE if i % 2 else "red_nether_bricks")
            b(x + a + i % 3, 13 - h, z + c + i // 3, "red_stained_glass")


def runtime():
    # Preview overlays approximate live objects in a separate NPZ. No marker here is
    # ever written into the actual WorldEdit schematic.
    for key in ("pylonN", "pylonS"):
        x, y, z = P[key]
        for h, m in enumerate((DD, SEA, "diamond_block", SEA, DD)):
            plane(x - 1, y + h, z - 1, x + 1, z + 1, m)
            for a in (-1, 1):
                for c in (-1, 1):
                    b(x + a, y + h, z + c, GRAPH if h in (0, 4) else "cyan_stained_glass")
    for key in (
        "plaza_nest",
        "mall_nest",
        "nest",
        "freight_n",
        "freight_s",
        "pumpNest",
        "filterNest",
        "hatch_n",
        "hatch_s",
    ):
        x, y, z = P[key]
        circle(x, y, z, 1.5, "crimson_hyphae")
        circle(x, y + 1, z, 1, EMBER)
        b(x, y + 2, z, "shroomlight")
    for key in ("chill", "wardCryo", "barrel", "road_barrel", "yard_barrel"):
        x, y, z = P[key]
        b(x, y, z, WH if key in ("chill", "wardCryo") else "red_concrete")
        b(x, y + 1, z, SEA if key in ("chill", "wardCryo") else "orange_concrete")
    for j in range(14, 19):
        col(184, 0, j, 3, WINE)
        b(183, abs(j - 16), j, "red_stained_glass" if j % 2 else EMBER)
    b(183, 1, 16, "shroomlight")
