"""Common parts for service yards, freight and occupied buildings."""

from world import (
    AIR,
    BLUE,
    BOX,
    CRATE,
    DARK,
    DIRECTIONS,
    GOLD,
    INK,
    IRON,
    LAMP,
    MIST,
    NET,
    PALE,
    RED,
    TEAK,
    TEAL,
    WHITE,
    WOOD,
    slab,
    stair,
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


def barricade(b, x, z, n, *, vertical=False, y=65):
    for i in range(n):
        u = x if vertical else x + i
        v = z + i if vertical else z
        b.put(u, y, v, PALE)
        b.put(u, y + 1, v, RED if i % 4 < 2 else WHITE)
