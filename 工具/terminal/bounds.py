"""Single-source boundaries, including the thin strips which a drawing's room boxes omit."""

import itertools
from collections import defaultdict

import numpy as np
from plan import PERIMETER, SALLY, ZONES, fuel_line
from world import HIGH, LOW, D, W, polygon

# The shoal around T9 isn't playable. Cut it back to the ramp and actual hull instead.
X, Z = np.meshgrid(np.arange(W), np.arange(D))


def warehouse_mask(shape, margin=0):
    """Original slant footprints. Keep AI choices and walking tests independent of doors."""
    z, x = np.ogrid[:shape[0], :shape[1]]
    mask = np.zeros(shape, dtype=bool)
    sheds = [(699.76, 356.55, 32.03, 13.83), (710.14, 317.81, 32.03, 13.83)]
    sheds.extend((527.5865 + i * 32.3586, 267.7908 + i * 8.6706, 13.4, 44.05) for i in range(3))
    for cx, cz, width, depth in sheds:
        dx, dz = x + .5 - cx, z + .5 - cz
        mask |= ((abs(.965926 * dx + .258819 * dz) < width + margin)
                 & (abs(-.258819 * dx + .965926 * dz) < depth + margin))
    return mask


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


# The security fence leaves the heavy gate at an angle and follows
# Chain_fence_01 past the kiosk to the rail spur. A straight extension
# of the gate would put a second partition through the pedestrian lane.
FENCE_END = 484


def heavy_line(z):
    return 494 - np.maximum(0, ((z - 272) * 4 + 7) // 15)


def depot_line(x):
    # Keep both sides of the bend joined at the original rail fence.
    end = fuel_line(FENCE_END)
    bend = 312 + ((x - 494) * 3 + 2) // 5
    return np.where(x < 494, end + (x - FENCE_END + 2) // 5,
                    np.minimum(bend, 324 + ((x - 494) * 4 + 7) // 15))


def assignments():
    """Exclusive ownership, including door reveals, rail crossings and the sump."""
    area = navigable()
    oil = ((X <= 462) | ((X < heavy_line(Z)) & (Z >= 216))) & (Z <= fuel_line(X))
    east = (X >= 649) | ((Z >= 361) & (X >= 621))
    priority = [
        (10, Z > 551),
        (7, (X <= 278) & (Z <= 201)),
        (4, (X >= 607) & (X <= 649) & (Z >= 266) & (Z <= 361)),
        (4, (X >= 607) & (X <= 630) & (Z >= 362) & (Z <= 367)),
        (5, (X == heavy_line(Z)) & (Z >= 216) & (Z <= fuel_line(FENCE_END))),
        (6, oil),
        (5, ~east & (X >= 462) & (Z <= depot_line(X))),
        # The assembly yard north of the broken wall feeds the armory,
        # not the passenger terminal. Only this spur belongs to Z02.
        (2, (X >= 707) & (X <= 736) & (Z >= 202) & (Z <= 231)),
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
    # The D3 controlled side includes the L-shaped exit hall. Follow the
    # *outside* of the booth and return to the depot partition at x=621.
    admin = (
        ((X == 649) & (Z <= 361))
        | ((Z == 361) & (X >= 630) & (X <= 649))
        | ((X == 630) & (Z >= 361) & (Z <= 367))
        | ((Z == 367) & (X >= 621) & (X <= 630))
        | ((X == 621) & (Z >= 367))
    )
    heavy = (
        ((X == 462) & (Z <= 216))
        | ((Z == 216) & (X >= 462) & (X <= 494))
        | ((X >= heavy_line(Z)) & (X <= heavy_line(Z - 1)) & (Z >= 216) & (Z <= fuel_line(FENCE_END)))
    )
    rack = (X >= 344) & (X <= FENCE_END) & ((Z == fuel_line(X)) | (Z == fuel_line(X - 1)))
    depot = (X >= FENCE_END) & (X <= 607) & (Z >= depot_line(X - 1)) & (Z <= depot_line(X))
    # The rear glass doors open onto a court, not the back of the
    # partition. Return at the south wall of the security booth.
    depot |= ((X == 607) & (Z >= depot_line(607)) & (Z <= 367)) | (
        (X >= 607) & (X <= 621) & (Z == 367)
    )
    # Step round the booth at its entrance, not through the waiting area.
    evac = (
        ((Z == 551) & (X <= 103) & ((X <= 73) | (X >= 79)))
        | ((Z == 549) & (X >= 73) & (X <= 79))
        | (((X == 73) | (X == 79)) & (Z >= 549) & (Z <= 551))
    )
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
