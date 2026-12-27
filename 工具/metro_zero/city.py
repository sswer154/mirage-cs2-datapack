"""Districts 1–6. Street, concourse, station and power hall."""

import math

from kit import column, desk, kit, logo, stripe, tendril
from layout import R
from metro_blocks import (
    AM,
    BL,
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
    OR,
    SEA,
    TE,
    WH,
    b,
    box,
    col,
    plane,
    wall,
)


def tower(k):
    x, z, X, Z, y, h = R[k]
    # Curtain-wall structures backed by a solid dust shell. Upper floors frame the skyline.
    for axis, bounds in [("z", (x, X, z, Z)), ("x", (z, Z, x, X))]:
        a, A, j, J = bounds
        for u in (j, J):
            for i in range(a + 1, A):
                t, s = (i, u) if axis == "z" else (u, i)
                tone = (LG, "polished_diorite", FO, DD, IV)[((i - a) // 13 + u) % 5]
                top = h + ((i - a) // 11 * 3 + u) % 10
                col(t, 0, s, top, tone)
                for level in range(4, top - 2, 4):
                    pane = i % 6 not in (0, 5)
                    if pane:
                        col(t, level, s, 2, DARK if (u + i // 6 + level) % 7 else "light_blue_stained_glass")
                        if (13 * i + level + u) % 33 == 0:
                            b(t, level, s, GOLD)
                    b(t, level + 3, s, GRAPH if i % 6 != 0 else tone)
                b(t, top, s, DK)
                if i % 13 == 2:
                    col(t, top + 1, s, 2, IR)
                if axis == "z" and i % 11 == 3:
                    col(t, 0, s, 8, DD)
                    col(t, 3, s, 3, "polished_basalt")
            if axis == "z":
                d = 1 if u == j else -1
                for i in range(a + 1, A):
                    box(i, 1, u, i, 4, u, DARK if i % 7 else DD)
                    plane(i, 6, u, i, u + d * 3, WH if i % 17 < 11 else TE)
                    b(i, 5, u + 2 * d, SEA if i % 8 == 2 else GRAPH)
                    b(i, 6, u + d * 3, TE if i % 17 < 11 else AM)
                    if i % 11 == 3:
                        col(i, 0, u + 2 * d, 6, DD)


def streetlight(x, z, d, h=8):
    col(x, 0, z, h, DD)
    col(x, 1, z, h - 1, "polished_basalt")
    col(x, 0, z, 2, DK)
    b(x, 2, z, AM)
    b(x, h - 1, z + d, DD)
    plane(x, h, z + d, x, z + d * 4, GRAPH)
    plane(x, h - 1, z + 2 * d, x, z + 4 * d, GOLD)


def bus(x, z, length=19, red=False):
    color = "red_concrete" if red else TE
    for j in (z - 2, z + 2):
        for i in [x + 3, x + length - 4]:
            plane(i - 1, 0, j, i + 1, j, BL)
            plane(i - 1, 1, j, i + 1, j, BL)
            b(i, 1, j, DD)
    box(x, 1, z - 1, x + length - 1, 4, z + 1, DD)
    box(x, 2, z - 2, x + length - 1, 5, z + 2, IV)
    plane(x, 2, z - 2, x + length - 1, z + 2, color)
    box(x, 3, z - 2, x + length - 1, 4, z + 2, DARK)
    for i in range(x + 3, x + length, 4):
        box(i, 3, z - 2, i, 4, z + 2, BL)
    for i in (x + 5, x + length - 3):
        box(i, 1, z + 2, i + 1, 4, z + 2, GRAPH)
        plane(i, 3, z + 2, i + 1, z + 2, GL)
    for i in (x, x + length - 1):
        b(i, 2, z - 1, SEA if i == x else EMBER)
        b(i, 2, z + 1, SEA if i == x else EMBER)
        plane(i, 5, z - 1, i, z + 1, BL)
        b(i, 5, z, AM)
    plane(x + 5, 6, z - 1, x + 9, z + 1, "iron_trapdoor[half=top]")
    for i in (x + 1, x + length - 2):
        plane(i, 1, z - 2, i, z + 2, DD)


def car(x, z, color):
    for i in (x + 1, x + 5):
        plane(i, 0, z - 1, i, z + 1, BL)
    box(x, 1, z - 1, x + 6, 1, z + 1, color)
    box(x + 2, 2, z - 1, x + 5, 2, z + 1, DARK)
    plane(x + 3, 3, z - 1, x + 4, z + 1, color)
    b(x, 1, z - 1, SEA)
    b(x, 1, z + 1, SEA)
    b(x + 6, 1, z - 1, EMBER)
    b(x + 6, 1, z + 1, EMBER)


def outer():
    for k in ("street", "square"):
        tower(k)
    plane(15, -1, -8, 66, 8, GRAPH)
    for j in (-9, 9):
        plane(15, -1, j, 66, j, "polished_diorite")
        for i in range(17, 65, 6):
            plane(i, -1, j, i + 2, j, AM)
    for i in range(16, 66, 6):
        for j in (-3, 3):
            plane(i, -1, j, i + 1, j, IV)
    for i in (18, 49, 51):
        for j in range(-7, 9, 3):
            plane(i, -1, j, i, j + 1, WH)
    for i, j, d in [
        (20, 10, -1),
        (46, -10, 1),
        (58, 11, -1),
        (32, -10, 1),
        (82, 11, 1),
        (115, -12, 1),
        (106, 23, -1),
        (124, 22, -1),
        (92, -14, 1),
    ]:
        streetlight(i, j, d)
    bus(20, -6, 19)
    bus(40, 6, 16, True)
    for i, j, c in [
        (55, -5, "white_concrete"),
        (23, 6, "blue_concrete"),
        (28, 15, AM),
        (30, -17, IR),
        (55, 15, TE),
    ]:
        car(i, j, c)
    for i, j in [(45, -18), (19, 12), (64, -14), (23, 18), (38, -14)]:
        kit(i, 0, j, 2, 2, 2)
        kit(i + 2, 0, j + 2, 2, 1, 1)
    for i, j in [(42, -20), (17, -12), (53, 11)]:
        plane(i, 0, j, i + 5, j + 1, DD)
        stripe(i, 1, j, i + 5, 1, j + 1)
    # upper-level pedestrian passage across the traffic
    for j in (-11, 12):
        column(64, 0, j, 10, FO, AM)
    box(63, 9, -26, 66, 10, 19, DK)
    for i in (63, 66):
        wall(i, -26, i, 19, 11, 3, GL)
        for j in range(-25, 20, 5):
            col(i, 10, j, 5, TE)
        plane(i, 14, -26, i, 19, WH)
    for j in (-8, 0, 8):
        plane(64, 9, j - 1, 65, j + 1, SEA)
    plane(63, 14, -26, 66, 19, GRAPH)
    logo(62, 7, 0)
    # concourse plaza with closed triage canopies, queue gates and staff shelters
    for x, z in ((84, -16), (111, -16), (111, 20), (88, 12)):
        for i in (x, x + 9):
            for j in (z, z + 5):
                col(i, 0, j, 5, DD)
        plane(x - 1, 5, z - 1, x + 10, z + 6, IV)
        plane(x, 6, z, x + 9, z + 5, WH)
        plane(x + 1, 6, z + 2, x + 8, z + 3, TE)
        plane(x - 1, 4, z - 1, x + 10, z - 1, TE)
        plane(x + 3, 4, z + 2, x + 6, z + 2, GOLD)
        desk(x + 2, 0, z, x + 7, z + 1)
        kit(x + 1, 0, z + 3, 1, 1, 1, LG)
    for i in (96, 103, 117):
        for j in (-7, 8):
            if i == 103 and j == 8:
                continue
            plane(i - 1, 0, j - 1, i + 1, j + 1, DD)
            plane(i - 1, 1, j - 1, i + 1, j + 1, FO)
            plane(i, 1, j - 1, i, j + 1, TE)
    # station canopy and deep portal
    for j in (9, 23):
        column(124, 0, j, 8, WH, TE)
        column(129, 0, j, 8, WH, TE)
    box(123, 8, 8, 131, 9, 24, GRAPH)
    plane(123, 9, 8, 131, 24, TE)
    plane(124, 7, 10, 124, 22, SEA)
    logo(123, 8, 16)
    for j in (12, 20):
        plane(126, -1, j, 130, j, AM)
    tendril(122, 0, 2, 0, 1, 5)
    tendril(104, 0, -23, 1, 0, 5)


def clock(x, y, z):
    for i in (-5, 5):
        col(x, y + 3, z + i, 5, "chain")
    box(x - 1, y - 4, z - 4, x + 1, y + 4, z + 4, BL)
    for a in (x - 1, x + 1):
        for j in range(-4, 5):
            for h in range(-4, 5):
                d = math.hypot(j, h)
                if d <= 4.35:
                    b(a, y + h, z + j, IV if d <= 3.66 else "waxed_cut_copper")
                if d < 4 and (j * j + h * h == 9 or (abs(j) == abs(h) == 2)):
                    b(a, y + h, z + j, GRAPH)
        # Hands close to 11:47, read from the west facade.
        for j, h in [(0, 0), (0, 1), (0, 2), (-1, 0), (-2, 0), (-3, 1)]:
            b(a, y + h, z + j, BL)
        b(a, y, z, AM)
    plane(x - 1, y - 5, z - 2, x + 1, z + 2, TE)
    plane(x - 1, y - 5, z, x + 1, z, SEA)
    for j in (-5, 5):
        col(x, y - 3, z + j, 7, "waxed_cut_copper")


def ticket():
    # stepped vault on deep piers, clerestory glazing and alternating ribs
    for i in range(144, 184):
        for j in range(0, 33):
            inset = max(0, abs(j - 16) - 7)
            rise = 19 - (inset * inset) // 10
            rib = (i - 146) % 8 == 0
            roof = rise - int(rib)
            col(i, roof, j, 20 - roof, IV if rib else "polished_diorite")
            if abs(j - 16) == 7 or (abs(j - 16) == 12 and not rib):
                b(i, roof, j, SEA if abs(j - 16) == 7 else TE)
            if j in range(5, 9) and (i - 146) % 8 in (2, 3, 4, 5):
                col(i, roof, j, 20 - roof, "light_blue_stained_glass")
                b(i, roof + 1, j, SEA)
        for j in (0, 32):
            b(i, 5, j, TE)
            col(i, 6, j, 5, WH)
            b(i, 10, j, GRAPH)
    for i in (146, 154, 162, 170, 178):
        for j in (1, 31):
            column(i, 0, j, 14, IV, TE)
    # enamel ticket window
    box(152, 0, 0, 160, 6, 3, TE)
    box(153, 2, 2, 159, 4, 3, "orange_stained_glass")
    plane(152, 5, 3, 160, 3, GOLD)
    plane(153, 1, 4, 159, 4, IV)
    for i in (153, 156, 159):
        col(i, 1, 3, 4, DD)
    clock(161, 11, 16)
    for j in (7, 10, 12, 20, 22, 25):
        plane(157, 0, j, 160, j, IR)
        plane(157, 1, j, 160, j, DD)
        b(157, 1, j, SEA if j % 2 else "emerald_block")
        b(160, 1, j, "light_blue_stained_glass")
    for j in (12, 20):
        plane(145, -1, j, 182, j, TE)
    for i in (149, 157, 165, 173, 181):
        for j in (13, 19):
            b(i, -1, j, SEA)
    for i in range(144, 184):
        for j in (7, 25):
            b(i, -1, j, LG)
    for j in (11, 21):
        column(182, 0, j, 14, DD, AM)
        col(181, 3, j, 8, TE)
    box(182, 4, 12, 184, 13, 20, TE)
    logo(181, 5, 16)
    plane(182, 3, 13, 183, 19, BL)
    b(182, 3, 13, GOLD)
    b(182, 3, 19, GOLD)
    for x, z in [(172, 24), (150, 8), (163, 24), (165, 25)]:
        kit(x, 0, z, 1, 1, 2, OR if x == 150 else GRAPH)
    tendril(180, 0, 26, 0, -1, 4)
    tendril(182, 0, 5, 0, 1, 4)


def train(x, y, z, n=39, vertical=False, suspended=False):
    """A square nose with cab glass, couplers, bogies, door pockets and inset lights."""

    def pt(a, c):
        return (x + c, z + a) if vertical else (x + a, z + c)

    def line(a, h, c, A, H, C, m):
        xx, zz = pt(a, c)
        XX, ZZ = pt(A, C)
        box(xx, y + h, zz, XX, y + H, ZZ, m)

    def one(a, h, c, m):
        line(a, h, c, a, h, c, m)

    if not suspended:
        line(-2, -1, -4, n + 1, -1, 4, DK)
        for j in (-2, 2):
            line(-2, -1, j, n + 1, -1, j, "polished_basalt")
        line(2, 0, -1, n - 2, 0, 1, BL)
    for start in range(0, n, 20):
        end = min(n - 1, start + 18)
        if end - start < 6:
            continue
        if not suspended:
            for i in (start + 2, end - 2):
                line(i - 1, 0, -2, i + 1, 0, 2, BL)
                line(i, 0, -2, i, 0, 2, DD)
        line(start, 1, -2, end, 1, 2, DD)
        line(start, 2, -3, end, 6, 3, IV)
        line(start, 2, -3, end, 2, 3, TE)
        line(start, 6, -3, end, 6, 3, WH)
        line(start + 1, 7, -2, end - 1, 7, 2, DD)
        line(start + 4, 8, -1, end - 4, 8, 1, FO)
        line(start + 1, 3, -2, end - 1, 5, 2, BL)
        for side in (-3, 3):
            for i in range(start + 2, end - 1):
                if (i - start) % 4:
                    line(i, 4, side, i, 5, side, DARK)
            for i in (start + 4, end - 5):
                line(i, 2, side, i + 1, 5, side, LG)
                line(i, 4, side, i + 1, 5, side, GL)
                one(i, 6, side, SEA)
                if i == start + 4:
                    # Door recess has a solid threshold and a glowing end wall.
                    j = side - (1 if side > 0 else -1)
                    line(i, 3, side, i + 1, 5, side, "air")
                    line(i, 3, j, i + 1, 5, j, GL)
                    line(i, 5, j, i + 1, 5, j, SEA)
            for i in range(start + 2, end - 3, 4):
                one(i, 6, side, TE)
        if end + 1 < n:
            line(end + 1, 1, -2, end + 1, 5, 2, BL)
    line(0, 3, -3, 0, 6, 3, GRAPH)
    line(0, 3, -2, 0, 5, 2, DARK)
    for j in (-2, 2):
        one(0, 2, j, SEA)
        one(-1, 2, j, SEA)
        one(0, 3, j, TE)
    line(0, 6, -1, 0, 6, 1, BL)
    one(0, 6, 0, GOLD)
    one(0, 1, 0, "chiseled_deepslate")
    if not suspended:
        xx, zz = pt(-1, 0)
        logo(xx, y + 7, zz, "z" if vertical else "x") if vertical else None
