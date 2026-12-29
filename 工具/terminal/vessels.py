"""Original block-built ferries, freighters and a fan-driven evacuation craft."""

import math

import numpy as np
from kit import CARGO, railing
from world import (
    AIR,
    BOX,
    DARK,
    FRAME,
    GLASS,
    GOLD,
    GREEN,
    INK,
    IRON,
    LAMP,
    LOW,
    MIST,
    PALE,
    PAVE,
    POST,
    RED,
    TEAL,
    WATER,
    WHITE,
    stair,
)


class Vessel:
    """Project the local longitudinal and transverse grid onto the harbor's angled slips."""

    def __init__(self, b, name, start, end, beam, deck, style):
        self.b = b
        self.h = deck
        x, z = start
        dx, dz = end[0] - x, end[1] - z
        length = math.hypot(dx, dz)
        self.n = round(length)
        self.r = (beam - 1) // 2
        pad = self.r + 1
        a, c = np.mgrid[
            min(x, end[0]) - pad : max(x, end[0]) + pad + 1, min(z, end[1]) - pad : max(z, end[1]) + pad + 1
        ]
        self.i = np.rint(((a - x) * dx + (c - z) * dz) / length).astype(int)
        self.j = np.rint(((c - z) * dx - (a - x) * dz) / length).astype(int)
        self.a, self.c = a, c
        bow = np.clip((self.i - self.n + beam) / beam, 0, 1)
        stern = np.clip(1 - self.i / 4, 0, 1)
        width = ((beam - 1) / 2) * (1 - 0.75 * bow**2 - 0.15 * stern)
        across = np.abs(self.j + (0 if beam % 2 else 0.5))
        self.hull = (self.i >= 0) & (self.i <= self.n) & (across <= width + 0.1)
        b.ships.append(
            {
                "berth": name,
                "stern": start,
                "bow": end,
                "length": self.n + 1,
                "beam": beam,
                "deck": deck,
                "kind": style,
            }
        )
        # Displace water with the submerged hull only. A sloping keel leaves no air pockets.
        xs, zs = a[self.hull], c[self.hull]
        overlap = (b.blocks[62 - LOW, zs, xs] != b.code(WATER)) | b.ship_mask[zs, xs]
        if np.any(overlap):
            raise ValueError(
                ("slip occupied", name, list(zip(xs[overlap].tolist(), zs[overlap].tolist()))[:6])
            )
        b.ship_mask[zs, xs] = True
        for y in range(59, deck + 1):
            hit = self.hull & (across <= width - max(0, 62 - y) * 0.65 + 0.1)
            color = (
                "red_terracotta"
                if y < 62
                else INK
                if y == 62
                else RED
                if y == 63 and style != "hover"
                else DARK
                if y < deck
                else PAVE
            )
            self.paint(hit, y, y, color)
        edge = self.hull & ~np.logical_and.reduce(
            [np.roll(self.hull, d, axis=a) for d in (-1, 1) for a in (0, 1)]
        )
        self.paint(edge, deck, deck, INK if style == "hover" else WHITE)
        if style != "hover":
            self.paint(edge & (self.i % 5 == 1), deck + 1, deck + 1, POST)
            for j in (-1, 1):
                self.box(3, deck + 1, j * (self.r - 1), 3, deck + 1, j * (self.r - 1), LAMP)

    def paint(self, hit, y, v, mat):
        self.b.blocks[y - LOW : v - LOW + 1, self.c[hit], self.a[hit]] = self.b.code(mat)

    def box(self, i, y, j, u, v, w, mat):
        hit = self.hull & (self.i >= i) & (self.i <= u) & (self.j >= j) & (self.j <= w)
        self.paint(hit, y, v, mat)

    def bridge(self, wide=False):
        h = self.h
        r = max(2, self.r - 2)
        n = min(15 if wide else 9, self.n // 3)
        for i in range(2 if wide else 1):
            y = h + 1 + 4 * i
            self.box(3, y, -r, n, y + 3, r, WHITE)
            self.box(3, y + 2, -r, n, y + 2, r, GLASS)
            self.box(4, y + 2, -r + 1, n - 1, y + 2, r - 1, AIR)
            self.box(2, y + 3, -r - 1, n + 1, y + 3, r + 1, TEAL)
            self.box(5, y + 1, -r, 5, y + 2, r, WHITE)
            self.box(n - 1, y + 2, -1, n - 1, y + 2, 1, LAMP)
        y = h + (9 if wide else 5)
        self.box(5, y, -1, 6, y + 2, 1, INK)
        self.box(5, y + 2, -1, 6, y + 2, 1, RED)
        # Keep diagonal masts connected face-to-face in world coordinates.
        pole = self.hull & (self.i == n) & (self.j == 0)
        if np.any(pole):
            a, c = int(self.a[pole][0]), int(self.c[pole][0])
            self.b.fill(a, y, c, a, y + 4, c, IRON)
            if np.ptp(self.a) > np.ptp(self.c):
                self.b.fill(a, y + 3, c - 2, a, y + 3, c + 2, PALE)
            else:
                self.b.fill(a - 2, y + 3, c, a + 2, y + 3, c, PALE)
            self.b.put(a, y + 5, c, LAMP)
        if wide:
            # Vent stacks and two slightly overhanging observation wings.
            for s in (-1, 1):
                a = s * (r - 2)
                self.box(5, h + 9, a - 1, 7, h + 11, a + 1, DARK)
                self.box(5, h + 11, a - 1, 7, h + 11, a + 1, RED)
                self.box(n - 3, h + 6, min(s * r, s * (r + 1)), n, h + 6, max(s * r, s * (r + 1)), IRON)
            self.box(6, h + 9, -2, n - 3, h + 9, 2, TEAL)
        return n + 3

    def cargo(self, high=False):
        start = self.bridge(high)
        bay = 12
        for i in range(start, self.n - self.r - 12, bay + 1):
            end = i + bay - 1
            for k in range(-self.r + 1, self.r - 1, 4):
                num = self.b.rng.randint(1, 3 if high else 2)
                for tier in range(num):
                    y = self.h + 1 + tier * 3
                    self.box(i, y, k, end, y + 2, k + 2, self.b.rng.choice(CARGO))
                    self.box(i, y, k, i, y + 2, k + 2, FRAME)
                    self.box(i, y + 1, k + 1, i, y + 1, k + 1, IRON)
        self.box(self.n - 5, self.h + 1, -1, self.n - 4, self.h + 2, 1, DARK)
        self.box(self.n - 4, self.h + 3, 0, self.n - 4, self.h + 3, 0, LAMP)

    def tanker(self):
        start = self.bridge()
        for i in range(start, self.n - 9, 10):
            self.box(i, 66, -3, i + 7, 69, 3, PALE)
            self.box(i, 70, -2, i + 7, 70, 2, WHITE)
            self.box(i + 3, 71, 0, i + 4, 71, 1, RED)
        for z in (-4, 4):
            self.box(start, 66, z, self.n - 8, 66, z, GOLD)


def hover(b):
    # Amphibious deck on a rounded pressure skirt. Stern and bow are fifty cells inclusive.
    b.ships.append(
        {
            "berth": "T9",
            "stern": (257, 586),
            "bow": (306, 586),
            "length": 50,
            "beam": 21,
            "deck": 65,
            "kind": "hover",
        }
    )
    for x in range(257, 307):
        radius = 10 - max(0, 260 - x, x - 302)
        for z in range(586 - radius, 587 + radius):
            assert b.at(x, 62, z) == WATER and not b.ship_mask[z, x]
            b.ship_mask[z, x] = True
            b.fill(x, 61, z, x, 64, z, INK)
            band = abs(z - 586) == radius or x in (257, 306)
            if band:
                b.fill(x, 62, z, x, 64, z, "gray_wool" if (x + z) % 3 else INK)
            b.put(x, 65, z, DARK if band else "green_terracotta")
    # Large paired ducted propellers with counter-rotating blades and two engine pods.
    for center in (581, 591):
        for x in (259, 260, 261):
            for dz in range(-4, 5):
                for dy in range(-4, 5):
                    d = math.hypot(dz, dy)
                    if d > 4.55:
                        continue
                    material = INK if d > 3.5 else MIST
                    if d <= 3.5 and (abs(dy) == abs(dz) if x == 259 else dy * dz == 0):
                        material = IRON
                    b.put(x, 70 + dy, center + dz, material)
            b.put(x, 70, center, GOLD)
            b.fill(x, 66, center - 2, x, 67, center + 2, FRAME)
        b.fill(264, 66, center - 2, 269, 68, center + 2, "green_terracotta")
        b.fill(264, 69, center - 2, 269, 69, center + 2, "iron_trapdoor[half=top]")
        for x in range(264, 270, 2):
            b.fill(x, 69, center - 1, x, 69, center + 1, DARK)
    b.fill(270, 66, 585, 276, 69, 592, TEAL)
    b.fill(270, 69, 585, 276, 69, 592, MIST)
    b.fill(269, 70, 584, 277, 70, 593, DARK)
    b.fill(273, 71, 589, 273, 75, 589, POST)
    b.fill(271, 74, 589, 275, 74, 589, IRON)
    b.put(273, 76, 589, LAMP)
    for x in (290, 295):
        b.fill(x, 66, 584, x + 2, 67, 588, "green_terracotta")
        b.put(x + 1, 68, 585, BOX)
        b.put(x, 67, 588, FRAME)
    b.fill(279, 65, 583, 285, 65, 589, GREEN)
    for z in (583, 589):
        b.put(282, 65, z, LAMP)
    b.fill(275, 64, 570, 289, 64, 575, DARK)
    b.fill(277, 64, 570, 287, 64, 575, "green_terracotta")
    b.fill(277, 65, 575, 287, 65, 575, stair("polished_andesite", "south"))
    b.fill(275, 65, 576, 289, 65, 577, PAVE)
    b.fill(277, 66, 576, 287, 67, 577, AIR)
    for a in (275, 289):
        railing(b, a, 570, a, 574)
        b.put(a, 66, 576, LAMP)
    for x in (271, 298):
        b.put(x, 66, 581, LAMP)
    for z in (577, 595):
        for x in (263, 272, 294, 300):
            b.put(x, 66, z, DARK)
    b.sample("T9", 282, 586, 67)


def vessels(b):
    # Ends describe cell centers. No freighter at L2, the empty apron is intentional.
    for name, a, c, beam in (
        ("B1", (223, 35), (613, 133), 51),
        ("L3", (128, 485), (300, 485), 31),
        ("L1", (409, 483), (561, 508), 29),
        ("M1", (173, 253), (267, 253), 14),
        ("M2", (78, 253), (151, 253), 13),
        ("M3", (28, 319), (28, 405), 13),
        ("M4", (28, 440), (28, 520), 13),
        ("S1", (789, 428), (823, 428), 10),
        ("S2", (674, 435), (763, 430), 14),
        ("S3", (602, 430), (654, 430), 11),
    ):
        v = Vessel(b, name, a, c, beam, 66 if beam >= 17 else 65, "freight")
        v.cargo(beam >= 17)
    for name, start, end in (("F1", (105, 91), (193, 113)), ("F2", (114, 133), (190, 150))):
        Vessel(b, name, start, end, 11, 65, "tanker").tanker()
    ferry = Vessel(b, "T3", (679, 63), (665, 120), 11, 65, "ferry")
    ferry.bridge()
    ferry.box(11, 66, -4, 46, 68, 4, WHITE)
    ferry.box(11, 67, -4, 46, 67, 4, GLASS)
    ferry.box(11, 69, -4, 46, 69, 4, TEAL)
    for n in range(12, 46, 5):
        ferry.box(n, 67, -4, n, 68, 4, WHITE)
    hover(b)
