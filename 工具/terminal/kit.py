"""Common parts for service yards, freight and occupied buildings."""

import math

from world import (
    AIR,
    BLUE,
    BOX,
    CRATE,
    DARK,
    DIRECTIONS,
    FRAME,
    GLASS,
    GOLD,
    INK,
    IRON,
    LAMP,
    MIST,
    NET,
    PALE,
    PAVE,
    POST,
    RED,
    TEAK,
    TEAL,
    TRIM,
    WARM,
    WHITE,
    WOOD,
    slab,
    stair,
)

CARGO = (
    "red_terracotta",
    "cyan_terracotta",
    "blue_terracotta",
    "green_terracotta",
    "orange_terracotta",
    "light_gray_terracotta",
    "waxed_cut_copper",
    "gray_concrete",
)


def crate(b, x, z, y=65, n=2, height=2, material=CRATE):
    b.fill(x, y, z, x + n - 1, y + height - 1, z + n - 1, material)
    if n > 2:
        for a in (x, x + n - 1):
            for c in (z, z + n - 1):
                b.fill(a, y, c, a, y + height - 1, c, TEAK)


def drums(b, x, z, n=3, y=65, color=BLUE):
    for i in range(n):
        b.put(x + i, y, z, color)
        b.put(x + i, y + 1, z, BOX if i % 3 else "cauldron")


def container(b, x, z, color, *, length=11, vertical=False, y=65, opened=False):
    """A 4 m wide corrugated shipping container, open at the low coordinate if specified."""

    def box(i, j, k, u, v, w, mat):
        if vertical:
            b.fill(x + k, y + j, z + i, x + w, y + v, z + u, mat)
        else:
            b.fill(x + i, y + j, z + k, x + u, y + v, z + w, mat)

    end = length - 1
    box(0, 0, 0, end, 3, 3, color)
    box(1, 0, 1, end - 1, 2, 2, AIR)
    for side in (0, 3):
        for i in (0, end):
            box(i, 0, side, i, 3, side, DARK)
        for i in range(2, end - 1, 3):
            box(i, 3, side, i, 3, side, FRAME)
    for i in (0, end):
        box(i, 2, 1, i, 2, 1, PALE)
        box(i, 0, 2, i, 2, 2, IRON)
    box(1, 2, 0, 2, 2, 0, WHITE)
    if opened:
        box(0, 0, 1, 0, 2, 2, AIR)
        box(end - 2, 0, 1, end - 1, 0, 2, WOOD)


def truck(b, x, z, *, cab=WHITE, body=PALE, left=True, y=65, flat=False):
    """Ten by four, glazing at standing eye height and wheel arches around the axle."""

    def part(i, j, k, u, v, w, mat):
        a, c = (i, u) if left else (9 - u, 9 - i)
        b.fill(x + a, y + j, z + k, x + c, y + v, z + w, mat)

    part(0, 0, 1, 9, 0, 2, INK)
    for i in (1, 6, 8):
        for k in (0, 3):
            part(i, 0, k, i, 0, k, "black_wool")
    part(0, 1, 0, 9, 1, 3, DARK)
    part(0, 1, 0, 2, 1, 3, cab)
    part(0, 1, 1, 0, 1, 2, "polished_blackstone")
    part(0, 2, 0, 2, 2, 3, MIST)
    part(1, 2, 1, 2, 2, 2, AIR)
    part(2, 2, 0, 2, 2, 3, cab)
    part(0, 3, 0, 2, 3, 3, cab)
    for k in (0, 3):
        part(0, 1, k, 0, 1, k, LAMP)
        part(9, 1, k, 9, 1, k, RED)
    if flat:
        part(4, 2, 0, 7, 3, 2, CRATE)
        part(8, 2, 1, 9, 2, 3, TEAK)
    else:
        part(4, 2, 0, 9, 4, 3, body)
        part(4, 2, 1, 9, 3, 2, AIR)
        part(4, 2, 0, 9, 2, 0, TEAL)
        part(4, 2, 3, 9, 2, 3, TEAL)
        for k in (0, 3):
            part(9, 2, k, 9, 4, k, IRON)


def forklift(b, x, z):
    for i in (-2, 1):
        for k in (-1, 1):
            b.put(x + i, 65, z + k, INK)
    b.fill(x - 2, 66, z - 1, x + 1, 66, z + 1, GOLD)
    b.fill(x - 2, 67, z - 1, x - 2, 67, z + 1, GOLD)
    b.put(x - 1, 67, z, stair("polished_blackstone"))
    for q in (-1, 1):
        b.fill(x + 1, 67, z + q, x + 1, 70, z + q, FRAME)
        b.fill(x - 1, 67, z + q, x - 1, 68, z + q, POST)
        b.fill(x + 2, 65, z + q, x + 4, 65, z + q, slab("polished_blackstone"))
    b.fill(x - 1, 69, z - 1, x + 1, 69, z + 1, GOLD)
    b.put(x - 1, 70, z, WARM)


def desk(b, x, z, *, y=65, width=4, south=True):
    b.fill(x, y, z, x + width - 1, y, z, WOOD)
    b.put(x, y, z, BOX)
    b.put(x + width - 1, y + 1, z, "lantern")
    b.put(x + 1, y + 1, z, "heavy_weighted_pressure_plate")
    b.put(x + 1, y, z + (1 if south else -1), stair("dark_oak", "south" if south else "north"))


def shelf(b, x, z, length, *, y=65, tall=4):
    for i in range(length):
        if i % 5 == 0 or i == length - 1:
            b.fill(x + i, y, z, x + i, y + tall, z, IRON)
        else:
            b.put(x + i, y, z, BOX if i % 3 == 0 else CRATE)
            b.put(x + i, y + 1, z, slab("spruce", True))
            if i % 4:
                b.put(x + i, y + 2, z, WOOD if i % 2 else TEAK)
            b.put(x + i, y + tall, z, TEAL)


def gate(b, x, z, face, width=3, height=4, *, y=65, trim=GOLD):
    dx, dz = DIRECTIONS[face]

    def q(s, h):
        return x + abs(dz) * s, y + h, z + abs(dx) * s

    left = -(width // 2)
    right = left + width - 1
    b.fill(*q(left, 0), *q(right, height - 1), AIR)
    for side in (left - 1, right + 1):
        b.fill(*q(side, 0), *q(side, height), DARK)
        b.put(*q(side, 1), trim)
    b.fill(*q(left, height), *q(right, height), trim)
    b.put(x, y + height, z, LAMP)


def railing(b, x, z, u, w, h=65, block=NET):
    b.lattice(x, h, z, u, h, w, block)
    if z == w:
        for i in range(x, u + 1, 6):
            b.put(i, h, z, IRON)
    else:
        for k in range(z, w + 1, 6):
            b.put(x, h, k, IRON)


def stripe(b, x, z, u, w, base=64):
    for i in range(x, u + 1):
        for j in range(z, w + 1):
            b.put(i, base, j, GOLD if (i + j) % 4 < 2 else INK)


def yard_fence(b, x, z, u, w, *, y=65, h=3, net=NET):
    b.lattice(x, y, z, u, y + h - 1, w, net)
    n = max(u - x, w - z)
    for i in sorted({*range(0, n + 1, 6), n}):
        a = x + (i if u > x else 0)
        c = z + (i if w > z else 0)
        b.fill(a, y, c, a, y + h - 1, c, FRAME)
        b.put(a, y + h, c, slab("polished_andesite"))


def barricade(b, x, z, n, *, vertical=False, y=65):
    for i in range(n):
        u = x if vertical else x + i
        v = z + i if vertical else z
        b.put(u, y, v, PALE)
        b.put(u, y + 1, v, RED if i % 4 < 2 else WHITE)


def hall(
    b,
    key,
    x,
    z,
    w,
    d,
    roof,
    *,
    wall=PALE,
    band=TEAL,
    windows=True,
    glazing=False,
    vault=False,
    trim=DARK,
    deck=64,
):
    u, v = x + w - 1, z + d - 1
    b.site(key, x, z, w, d, roof, floor=deck)
    b.fill(x, deck, z, u, deck, v, TRIM)
    b.fill(x + 1, deck + 1, z + 1, u - 1, roof - 1, v - 1, AIR)
    # Inner walls, masonry base, lintel ribbon and the spring line of curved trusses.
    h = roof - min(5, min(w, d) // 5) if vault else roof
    b.rim(x, deck + 1, z, u, h - 1, v, wall)
    b.rim(x, deck + 1, z, u, deck + 1, v, trim)
    b.rim(x, h - 2, z, u, h - 2, v, band)
    b.rim(x, h - 1, z, u, h - 1, v, IRON)
    for var, span in ((True, w), (False, d)):
        for edge in (0, (d if var else w) - 1):
            for i in range(span):
                a = x + (i if var else edge)
                c = z + (edge if var else i)
                if i in (0, span - 1) or i % 7 == 0:
                    b.fill(a, deck + 1, c, a, h - 1, c, trim)
                    b.put(a, h - 2, c, band)
                elif glazing:
                    b.fill(a, deck + 2, c, a, h - 3, c, GLASS if (i // 7) % 3 else MIST)
                    for row in range(deck + 6, h - 3, 5):
                        b.put(a, row, c, band)
                elif windows and i % 7 in (2, 3, 4, 5):
                    b.fill(a, deck + 3, c, a, min(h - 3, deck + 4), c, MIST)
                    if h - deck >= 13:
                        b.fill(a, h - 6, c, a, h - 4, c, GLASS)
                elif not windows and i % 7 in (1, 6):
                    b.fill(a, deck + 2, c, a, h - 3, c, PAVE)
    if not vault:
        b.fill(x, h, z, u, h, v, trim)
        b.rim(x, h, z, u, h, v, band)
        # Thin skylights echo the facade bays. Vertical columns support each tie beam.
        for i in range(x + 5, u - 3, 12):
            b.fill(i, h, z + 3, i + 1, h, v - 3, MIST)
        for i in range(x + 7, u - 1, 14):
            b.fill(i, h - 1, z, i, h - 1, v, trim)
            for c in range(z + 14, v - 5, 14):
                b.fill(i, deck + 1, c, i, h - 2, c, trim)
                b.put(i, deck + 2, c, band)
        if w > 18 and d > 15:
            for a in range(x + 4, min(u - 2, x + 15), 4):
                b.fill(a, h + 1, z + 2, a + 2, h + 1, z + 4, IRON)
                b.fill(a, h + 2, z + 3, a + 2, h + 2, z + 3, "polished_deepslate_slab")
    else:
        # Long-span sheds have standing-seam barrel vaults, end walls and exposed ribs.
        along_x = w >= d
        n = d if along_x else w
        length = w if along_x else d
        for i in range(n):
            cap = h + round((roof - h) * math.sqrt(max(0, 1 - (2 * i / (n - 1) - 1) ** 2)))
            for j in range(length):
                a, c = (x + j, z + i) if along_x else (x + i, z + j)
                ridge = j % 9 == 0 or j == length - 1
                if j in (0, length - 1):
                    b.fill(a, h, c, a, cap, c, wall)
                    if n // 4 < i < n * 3 // 4 and cap > h:
                        b.put(a, h, c, MIST)
                b.fill(a, cap - 1, c, a, cap, c, trim if ridge else MIST if abs(2 * i - n) < 3 else wall)
                if ridge and i in (1, n - 2):
                    b.fill(a, deck + 1, c, a, cap, c, trim)
    # Powered bays are grouped on one circuit per hall. Freight sheds and
    # the pump station have only their local task lights and gate beacons.
    local_only = key.startswith(("CANOPY-", "FREIGHT-")) or key == "PS"
    for ix, i in enumerate(range(x + 3, u - 1, 8)):
        for iz, c in enumerate(range(z + 4, v - 1, 8)):
            if local_only or (ix + iz // 2 + x // 8) % 3:
                continue
            if b.at(i, h - 2, c) == AIR:
                cy = min(deck + 7, h - 1)
                sy = h
                while sy < roof and b.at(i, sy, c) == AIR:
                    sy += 1
                b.ceiling(i, cy, c, chain=max(0, sy - cy - 1))
    for j in range(z + 5, v - 2, 9):
        b.fill(x + 1, deck, j, u - 1, deck, j, PAVE)
    b.sample(key, x + 3, z + 4, deck + 2)


def awning(b, x, z, length, y=69, d=4):
    for i in range(x, x + length):
        b.fill(i, y, z, i, y, z + d, slab("polished_deepslate", True))
    for i in (x + 1, x + length - 2):
        b.fill(i, 65, z + d - 1, i, y - 1, z + d - 1, IRON)
        b.fill(i, y, z, i, y, z + d, TEAL)
        b.put(i, y - 1, z + 2, WARM)


def tent(b, x, z, w=10, d=12, y=65):
    cloth = "green_terracotta"
    b.fill(x, y - 1, z, x + w - 1, y - 1, z + d - 1, WOOD)
    for i in range(w):
        h = y + 3 + min(i, w - 1 - i) // 2
        # Lap the fabric at every rise, with ribs reaching the poles at each end.
        b.fill(x + i, h - 1, z, x + i, h, z + d - 1, cloth)
        if i in (0, w - 1):
            b.fill(x + i, y, z, x + i, h, z + d - 1, cloth)
        for j in (z, z + d - 1):
            b.fill(x + i, h - 1, j, x + i, h, j, TEAK)
    b.posts([(a, c) for a in (x, x + w - 1) for c in (z, z + d - 1)], y, y + 3, TEAK)
    b.ceiling(x + w // 2, y + 3, z + d // 2, True, max(0, min(w // 2, w - 1 - w // 2) // 2 - 2))
    desk(b, x + 1, z + d - 3, y=y)
    crate(b, x + w - 3, z + 2, y, height=1)
