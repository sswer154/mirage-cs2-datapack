"""Transit systems, electrical equipment and crane bay."""

import math

from city import train
from kit import beamX, column, kit, logo, stripe, tendril
from metro_blocks import (
    AM,
    BL,
    CU,
    DD,
    EMBER,
    FO,
    GL,
    GOLD,
    GRAPH,
    IR,
    IV,
    LG,
    OR,
    SEA,
    TE,
    WH,
    b,
    bars,
    box,
    circle,
    col,
    plane,
    wall,
)


def mall():
    for x, z in [(219, -13), (237, -12), (248, 16), (221, 18), (237, 23)]:
        # bolted vending island under a high suspended fascia
        stripe(x, -6, z, x + 6, -6, z + 2, TE)
        box(x, -5, z, x + 6, -4, z + 2, GRAPH)
        box(x + 1, -4, z, x + 5, -2, z + 2, "cyan_stained_glass")
        plane(x, -2, z + 1, x + 6, z + 1, SEA)
        for i in (x, x + 6):
            col(i, -5, z, 5, DD)
            col(i, 0, z + 1, 8, "chain")
        plane(x - 1, -1, z - 1, x + 7, z + 3, IV)
        plane(x, 0, z, x + 6, z + 2, TE if z < 0 else OR)
    for i, j in ((225, -4), (239, -1), (239, 12), (253, 1), (254, 15), (226, 7)):
        column(i, -6, j, 14, IV, TE)
    for i, j in ((232, 7), (240, 20), (254, -16), (216, 1)):
        kit(i, -6, j, 3, 2, 2)
    for z in (-19, 29):
        for i in range(216, 261, 11):
            box(i, -6, z, i + 7, -2, z, DD)
            box(i, -4, z, i + 7, -2, z, GL)
            plane(i, -1, z, i + 7, z, AM if i % 2 else TE)
            b(i + 2, -3, z, "verdant_froglight")
    logo(263, -1, -2)
    tendril(250, -6, 5, 1, 0, 5)


def station():
    train(284, -6, -12, 40)
    for i in (277, 293, 307, 323):
        # Wayfinding piers hang clear of both main combat lanes
        column(i, -6, -18, 12, "quartz_pillar", TE)
    for x in range(275, 327):
        for j in (-8, 4):
            b(x, -7, j, AM if j == -8 else TE)
        if x % 5 == 0:
            b(x, -7, -7, "ochre_froglight")
        if x % 7 in (2, 3, 4):
            b(x, -7, -6, IV)
        if not (281 <= x <= 287 or 315 <= x <= 321):
            b(x, -6, 4, GRAPH)
            b(x, -5, 4, bars("x") if x % 5 else AM)
            b(x, -4, 4, OR if x % 5 == 0 else "air")
    for x in (280, 288, 314, 322):
        col(x, -6, 4, 7, AM)
        col(x, -4, 4, 2, "shroomlight")
    for x in (289, 306):
        for i in range(x, x + 5):
            b(i, -6, 2, "polished_andesite_stairs[facing=south]")
        b(x, -6, 3, DD)
        b(x + 4, -6, 3, DD)
    # Distinct cab destination lamp suspended at the rail head.
    logo(283, 0, -12)
    for i in range(282, 326, 7):
        for j in (-9, -16):
            col(i, 3, j, 3, "chain")
            plane(i, 2, j, min(326, i + 7), j, BL)
    for z in (13, 27):
        box(279, -6, z, 323, -6, z, CU)
        for i in range(282, 323, 6):
            b(i, -6, z, "waxed_cut_copper")
    for x, z in [(289, 21), (309, 14), (305, 23)]:
        kit(x, -10, z, 2, 1, 2, OR)
    tendril(293, -10, 26, 1, 0, 5)
    tendril(305, -10, 27, 1, 0, 5)
    for x in (283, 317):
        plane(x, -11, 12, x + 2, 12, AM)
    for x in (293, 305, 313):
        plane(x, -4, 12, x, 26, GRAPH)
        plane(x, -5, 16, x, 22, GOLD)
    # dropped lines out of the cable pit
    for x in (292, 308):
        for z in (13, 27):
            col(x, -10, z, 5, "waxed_cut_copper")


def switchgear(x, y, z, axis):
    for p in range(5):
        for q in range(3):
            i, j = (x + p, z + q) if axis == "x" else (x + q, z + p)
            col(i, y, j, 5, "polished_basalt" if p % 2 == 0 else DD)
            b(i, y + 2, j, AM if p % 2 else BL)
            if q == 1 and p % 2 == 0:
                col(i, y + 5, j, 2, IR)
                b(i, y + 7, j, "lightning_rod")
                b(i, y + 8, j, "waxed_cut_copper")
                b(i, y + 4, j, SEA)


def substation():
    for x, z in [(341, -14), (350, 6), (354, -9)]:
        switchgear(x, -6, z, "x")
        plane(x, 2, z + 1, x + 4, z + 1, "waxed_cut_copper")
        plane(x, 3, z + 1, x + 4, z + 1, BL)
        for i in (x, x + 4):
            col(i, 3, z + 1, 4, "chain")
    for z in (-9, -7, 3, 6, 9):
        col(337, -6, z, 4, DD)
        col(337, -5, z + 1, 3, "chiseled_deepslate")
        b(337, -3, z, GOLD if z % 2 else "redstone_block")
    wall(354, 8, 356, 8, -6, 3, GRAPH)
    plane(354, -4, 8, 356, 8, AM)
    b(356, -4, 8, SEA)
    b(356, -3, 8, "lever[face=floor,facing=north]")
    for j in (-8, 4):
        for i in range(340, 345):
            b(i, -7, j, AM if i % 2 else BL)
    logo(362, -1, -1)


def freight():
    train(349, -6, 36, 36, True)
    train(360, -6, 28, 36, True)
    for i in (341, 368):
        for j in range(25, 89, 7):
            plane(i, -7, j, i + 1, j + 3, AM if i == 368 else IR)
            if i == 341:
                column(i, -6, j, 15, FO, AM, 0)
    # station buffers and signal gantry
    for x in (349, 360):
        plane(x - 2, -6, 25, x + 2, 25, DD)
        stripe(x - 2, -5, 25, x + 2, -5, 25)
    for z in (40, 66):
        column(369, -6, z, 12, DD, OR, 0)
        b(370, 0, z, EMBER)
        b(370, 1, z, "green_stained_glass")
        box(340, 5, z, 379, 6, z, AM)
        for i in range(342, 378, 5):
            b(i, 5, z, GRAPH)
    for x, z in ((353, 77), (350, 57), (367, 34), (357, 85)):
        kit(x, -6, z, 2, 1, 2, FO)
    for x, z, n, m in [
        (286, 60, 10, TE),
        (308, 63, 9, OR),
        (296, 81, 13, "waxed_weathered_copper"),
        (279, 79, 8, OR),
        (313, 84, 9, TE),
        (281, 52, 9, "waxed_cut_copper"),
    ]:
        box(x, -6, z, x + n, -2, z + 4, m)
        for i in range(x, x + n + 1, 2):
            for j in (z, z + 4):
                col(i, -6, j, 5, DD if i % 6 == 0 else LG)
        for j in (z + 1, z + 3):
            wall(x, j, x, j, -6, 5, DD)
            wall(x + n, j, x + n, j, -6, 5, GRAPH)
        plane(x, -2, z, x + n, z + 4, DD)
        if x in (286, 313):
            box(x + 1, -1, z, x + n - 1, 2, z + 4, AM)
            for i in range(x + 2, x + n - 1, 3):
                col(i, -1, z, 4, "waxed_cut_copper")
    for i, j in ((293, 67), (296, 55), (301, 76), (315, 57), (310, 88), (279, 64)):
        kit(i, -6, j, 3, 2, 2)
        kit(i + 1, -4, j, 1, 1, 1, GRAPH)
    # north-south elevated service crane
    for i in (274, 323):
        for j in (60, 85):
            column(i, -6, j, 13, DD, AM)
        plane(i, 6, 49, i, 100, "polished_basalt")
    for j in (60, 85):
        box(274, 5, j, 323, 6, j + 1, AM)
        stripe(284, 5, j, 292, 5, j)
        for i in range(277, 323, 6):
            b(i, 4, j, GOLD)
    tendril(297, -6, 53, 1, 0, 6)
    tendril(290, -6, 92, 1, 0, 5)


def depot():
    y = -6
    circle(219, y - 1, 72, 14.2, GRAPH)
    circle(219, y - 1, 72, 13.4, BL, 12.25)
    circle(219, y - 1, 72, 11.5, "polished_tuff")
    circle(219, y - 1, 72, 10.4, DD, 9.2)
    circle(219, y - 1, 72, 5.2, "polished_basalt")
    circle(219, y - 1, 72, 3.1, FO)
    circle(219, y - 1, 72, 1.65, DD)
    for i in range(205, 234):
        for j in range(58, 87):
            a = math.atan2(i - 219, j - 72)
            if 12.2 <= math.hypot(i - 219, j - 72) <= 13.6 and int((a + math.pi) * 9) % 2 == 0:
                b(i, y - 1, j, AM)
    for z in (70, 74):
        plane(200, y - 1, z, 238, z, IR)
        for i in range(201, 237, 3):
            b(i, y - 1, z, DD)
    for x in (217, 221):
        plane(x, y - 1, 56, x, 88, LG)
    # edge pockets never project into the two primary charge lanes
    for i in (202, 211, 227, 236):
        for j in (57, 87):
            column(i, y, j, 22, "polished_basalt", AM)
            col(i, y + 4, j, 3, "waxed_cut_copper")
        beamX(i, 56, 88, y + 14, 8, DD, GOLD)
        plane(i, 14, 60, i, 84, WH)
    for i in (200, 238):
        for j in (65, 79):
            col(i, y, j, 14, DD)
            col(i, y + 1, j, 4, AM)
            stripe(i, y + 2, j - 1, i, y + 2, j + 1)
            b(i, y + 5, j, GOLD)
    # twin rail girders; trolley, crossbeams and four suspension chains
    for z in (58, 86):
        box(200, 7, z, 238, 8, z, DD)
        plane(200, 9, z, 238, z, AM)
        box(200, 4, z, 238, 4, z, GRAPH)
        plane(201, 5, z, 237, z, bars("x"))
    for x in (210, 226):
        box(x, 9, 58, x + 1, 11, 86, AM)
        for z in range(58, 86, 5):
            b(x, 9, z, BL)
            b(x + 1, 8, z, GOLD)
        box(x - 1, 8, 79, x + 2, 11, 83, OR)
    plane(209, 8, 79, 229, 83, AM)
    for x in (212, 225):
        for j in (78, 84):
            col(x, 3, j, 6, "chain")
            b(x, 7, j, BL)
    train(210, -2, 81, 18, False, True)
    # Clamp points just above the raised train roof.
    for x in (212, 225):
        for j in (78, 84):
            col(x, 3, j, 5, "chain")
            b(x, 2, j, AM)
    for x in (205, 215, 224, 234):
        plane(x, 16, 59, x + 1, 86, "light_blue_stained_glass")
        for j in (62, 69, 76, 83):
            plane(x, 15, j, x + 1, j + 2, SEA)
    logo(200, 0, 72)
    for i, j in ((216, 57), (230, 87), (205, 64), (232, 64)):
        kit(i, -6, j, 2, 1, 2, "waxed_cut_copper")
    tendril(201, -6, 80, 0, 1, 5)
