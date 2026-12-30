"""Single-source boundaries, including the thin strips which a drawing's room boxes omit."""

import itertools
from collections import defaultdict

import numpy as np
from plan import PERIMETER, SALLY, ZONES, fuel_line
from world import HIGH, LOW, D, W, polygon

# The shoal around T9 isn't playable. Cut it back to the ramp and actual hull instead.
X, Z = np.meshgrid(np.arange(W), np.arange(D))


def land():
    return polygon(PERIMETER)


def navigable():
    ramp = (Z >= 658) & (Z <= 670) & (X >= 320) & (X <= 326)
    deck = (Z >= 669) & (Z <= 684) & (X >= 299) & (X <= 341)
    return land() | ramp | deck


def edge(mask):
    return mask & ~(
        np.roll(mask, 1, axis=0)
        & np.roll(mask, -1, axis=0)
        & np.roll(mask, 1, axis=1)
        & np.roll(mask, -1, axis=1)
    )


def depot_line(x):
    return 312 + ((x - 494) * 4 + 7) // 15


def assignments():
    """Exclusive ownership, including door reveals, rail crossings and the sump."""
    area = navigable()
    oil = ((X <= 462) | ((X <= 494) & (Z >= 216))) & (Z <= fuel_line(X))
    east = (X >= 649) | ((Z >= 361) & (X >= 621))
    priority = [
        (10, Z > 551),
        (7, (X <= 278) & (Z <= 201)),
        (4, (X >= 607) & (X <= 649) & (Z >= 266) & (Z <= 361)),
        (5, (X == 494) & (Z >= 216) & (Z <= 312)),
        (6, oil),
        (5, ~east & (X >= 462) & (Z <= depot_line(X))),
        (3, east & (Z <= 231) & (X <= 842)),
        (1, (X >= 800) & (Z >= 244) & (Z <= 397)),
        (2, east & (Z < 299) & (X >= 674) & (X <= 799)),
        (4, east),
        (9, (X < 128) | ((Z >= 434) & (X <= 192))),
    ]
    zones = np.zeros_like(area, dtype=np.int8)
    zones[area] = 8
    for k, mask in reversed(priority):
        zones[mask & area] = k
    return zones


def zone_records():
    """Coalesce identical scan lines into inclusive rectangles, never overlapping trigger boxes."""
    zones = assignments()
    rects = defaultdict(list)
    prev = {}
    for z, row in enumerate(zones):
        new = {}
        boundaries = np.r_[0, 1 + np.where(row[1:] != row[:-1])[0], W]
        for a, c in itertools.pairwise(boundaries):
            q = int(row[a])
            if not q:
                continue
            key = (q, int(a), int(c) - 1)
            if key in prev:
                rect = prev[key]
                rect[3] = z
            else:
                rect = [key[1], z, key[2], z]
                rects[q].append(rect)
            new[key] = rect
        prev = new
    return [
        {"id": key, "name": name, "levels": [y, v], "rectanglesXZ": rects[i]}
        for i, (key, name, y, v) in enumerate(ZONES, 1)
    ]


def seams():
    """All locks span a real threshold. The closed contours follow the sloping fence lines."""
    admin = ((X == 649) & (Z <= 361)) | ((Z == 361) & (X >= 621) & (X <= 649)) | ((X == 621) & (Z >= 361))
    heavy = (
        ((X == 462) & (Z <= 216))
        | ((Z == 216) & (X >= 462) & (X <= 494))
        | ((X == 494) & (Z >= 216) & (Z <= 312))
    )
    rack = (X >= 344) & (X <= 494) & ((Z == fuel_line(X)) | (Z == fuel_line(X - 1)))
    depot = (X >= 494) & (X <= 607) & ((Z == depot_line(X)) | (Z == depot_line(X - 1)))
    depot |= ((X == 607) & (Z >= depot_line(607)) & (Z <= 361)) | ((X >= 607) & (X <= 621) & (Z == 361))
    evac = (Z == 551) & (X <= 103)
    return admin, heavy, rack, depot, evac


def partition(b):
    """Visible fences before cutting gates. Rail security grilles are solid below the beam."""
    from world import FRAME, GOLD, PALE, TEAL, state

    m = navigable()
    for j, region in enumerate(seams()):
        region = region & m
        for zz, xx in zip(*np.where(region)):
            x, z = int(xx), int(zz)
            upright = (j == 0 and z != 361) or (j == 1 and z != 216)
            t = z if upright else x
            if upright:
                bars = state("iron_bars", north=True, south=True)
            else:
                bars = state("iron_bars", east=True, west=True)
            post = t % 6 == 0
            material = FRAME if post else PALE if j == 3 else bars
            for y in range(65, 70):
                if b.at(x, y, z) in ("air", "chain", "moss_block") or b.at(x, y, z).startswith("rail["):
                    b.put(x, y, z, material)
            if post:
                b.put(x, 66, z, GOLD)
            if b.at(x, 69, z) == bars or j == 3:
                b.put(x, 69, z, TEAL)
            if b.at(x, 64, z) in ("water[level=0]", "air"):
                b.fill(x, 59, z, x, 64, z, FRAME)
    # Guard the alternate berth-side opening where the quay meets the T9 ramp.
    for x in (320, 326):
        b.lattice(x, 65, 660, x, 66, 668)


def seal(b):
    """Close only the remaining holes above the visible wall and pier edges."""
    m = navigable()
    perimeter = edge(m)
    for dz in (-1, 1):
        for dx in (-1, 1):
            perimeter |= m & ~np.roll(m, (dz, dx), axis=(0, 1))
    solid = b.code("barrier")

    def plug(mask, low, high):
        stacks = b.blocks[low - LOW : high + 1 - LOW]
        section = stacks[:, mask]
        section[section == 0] = solid
        stacks[:, mask] = section

    # The top of the perimeter bulkhead is flush with the sea that is
    # generated outside the save. A dry barrier here would leave a dark seam.
    rim = (X == 0) | (X == W - 1) | (Z == 0) | (Z == D - 1)
    surface = b.blocks[59 - LOW]
    surface[rim & (surface == solid)] = b.code("barrier[waterlogged=true]")
    plug(perimeter, 60, HIGH)
    # A plate on the inner half of a staircase in the angled fence needs
    # two clear blocks. Above the lintel the diagonal must stay continuous.
    partitions = np.logical_or.reduce(seams()) & m
    plug(partitions, 67, HIGH)
    for x, _, z in SALLY:
        partitions[z - 1, x] = False
    plug(partitions, 65, 66)
    for a, c in CURTAINS:
        b.fill(*a, *c, "barrier")


CURTAINS = (((49, 57, 551), (51, 74, 551)), ((103, 57, 551), (105, 74, 551)))
