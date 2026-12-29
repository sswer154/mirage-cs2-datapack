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
        self.r = beam // 2
        pad = self.r + 1
        a, c = np.mgrid[
            min(x, end[0]) - pad : max(x, end[0]) + pad + 1, min(z, end[1]) - pad : max(z, end[1]) + pad + 1
        ]
        self.i = np.rint(((a - x) * dx + (c - z) * dz) / length).astype(int)
        self.j = np.rint(((c - z) * dx - (a - x) * dz) / length).astype(int)
        self.a, self.c = a, c
        bow = np.clip((self.i - self.n + beam) / beam, 0, 1)
        stern = np.clip(1 - self.i / 4, 0, 1)
        width = self.r * (1 - 0.75 * bow**2 - 0.15 * stern)
        self.hull = (self.i >= 0) & (self.i <= self.n) & (np.abs(self.j) <= width + 0.1)
        b.ships.append(
            {"berth": name, "stern": start, "bow": end, "beam": beam, "deck": deck, "kind": style}
        )
        # Displace water with the submerged hull only. A sloping keel leaves no air pockets.
        self.box(0, 59, -self.r, self.n, 62, self.r, WATER)
        self.box(0, 63, -self.r, self.n, deck + 1, self.r, AIR)
        for y in range(59, deck + 1):
            hit = self.hull & (np.abs(self.j) <= width - max(0, 62 - y) * 0.65 + 0.1)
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
        return n + 3

    def cargo(self, high=False):
        start = self.bridge(high)
        bay = 11 if high else 8
        for i in range(start, self.n - self.r - 4, bay + 1):
            end = min(i + bay - 1, self.n - self.r - 2)
            for k in range(-self.r + 1, self.r - 3, 4):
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
    Vessel(b, "T9", (228, 383), (282, 383), 14, 65, "hover")
    for z in (376, 390):
        b.fill(229, 63, z, 268, 65, z, INK)
        for x in range(231, 267, 4):
            b.fill(x, 63, z, x, 64, z, "gray_wool")
    # Twin ducted thrusters, a ribbed skirt and offset bridge leave a wide boarding deck.
    for center in (380, 387):
        for j in (0, 1):
            for z in range(-3, 4):
                for y in range(-3, 4):
                    d = math.hypot(z, y)
                    if d > 3.55:
                        continue
                    material = INK if d > 2.5 else MIST
                    if d <= 2.5 and (abs(y) == abs(z) if j == 0 else y * z == 0):
                        material = IRON
                    b.put(231 + j, 70 + y, center + z, material)
            b.put(231 + j, 70, center, GOLD)
            b.fill(231 + j, 66, center - 1, 231 + j, 67, center + 1, FRAME)
        b.fill(235, 66, center - 1, 240, 68, center + 1, "green_terracotta")
        b.fill(235, 69, center - 1, 240, 69, center + 1, "iron_trapdoor[half=top]")
    b.fill(244, 66, 383, 251, 69, 388, TEAL)
    b.fill(244, 69, 383, 251, 69, 388, MIST)
    b.fill(243, 70, 382, 252, 70, 389, DARK)
    b.fill(247, 71, 386, 247, 74, 386, POST)
    b.fill(245, 73, 386, 249, 73, 386, IRON)
    b.put(247, 75, 386, LAMP)
    for x in (260, 265):
        b.fill(x, 66, 381, x + 2, 67, 383, "green_terracotta")
        b.put(x + 1, 68, 382, BOX)
    b.fill(254, 65, 379, 258, 65, 384, GREEN)
    for z in (379, 384):
        b.put(256, 65, z, LAMP)
    b.fill(249, 64, 366, 262, 64, 376, DARK)
    b.fill(251, 64, 366, 260, 64, 375, "green_terracotta")
    b.fill(251, 65, 375, 260, 65, 375, stair("polished_andesite", "south"))
    b.fill(249, 65, 376, 262, 65, 377, PAVE)
    b.fill(251, 66, 376, 260, 67, 377, AIR)
    for a in (249, 262):
        railing(b, a, 367, a, 374)
        b.put(a, 66, 376, LAMP)
    for x in (243, 267):
        b.put(x, 66, 378, LAMP)
    b.sample("T9", 256, 381, 67)


def vessels(b):
    # The drawing represents some ships over solid land. Keep their berths, but allow
    # clearance between the hull and the quay, especially at M1, S2 and L3.
    for name, a, c, beam in (
        ("B1", (221, 35), (401, 74), 25),
        ("L1", (292, 318), (382, 334), 19),
        ("L2", (226, 324), (285, 324), 17),
        ("L3", (168, 325), (222, 325), 17),
        ("M1", (186, 200), (232, 200), 11),
        ("M2", (119, 193), (160, 193), 11),
        ("M3", (85, 264), (85, 310), 11),
        ("M4", (82, 320), (82, 355), 11),
        ("S1", (516, 296), (543, 296), 7),
        ("S2", (466, 299), (507, 299), 11),
        ("S3", (421, 319), (456, 319), 9),
    ):
        v = Vessel(b, name, a, c, beam, 66 if beam >= 17 else 65, "freight")
        v.cargo(beam >= 17)
    for key, start, end in (("F1", (97, 73), (155, 84)), ("F2", (101, 104), (158, 116))):
        Vessel(b, key, start, end, 11, 65, "tanker").tanker()
    ferry = Vessel(b, "T3", (467, 40), (458, 74), 7, 65, "ferry")
    ferry.bridge()
    ferry.box(11, 66, -2, 27, 68, 2, WHITE)
    ferry.box(11, 67, -2, 27, 67, 2, GLASS)
    ferry.box(11, 69, -2, 27, 69, 2, TEAL)
    hover(b)
