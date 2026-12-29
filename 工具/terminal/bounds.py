"""Single-source boundaries, including the thin strips which a drawing's room boxes omit."""

from collections import defaultdict

import numpy as np
from plan import PERIMETER, SALLY_Z, ZONES
from world import HIGH, LOW, D, W, polygon

# The shoal around T9 isn't playable. Cut it back to the ramp and actual hull instead.
X, Z = np.meshgrid(np.arange(W), np.arange(D))


def land():
    return polygon(PERIMETER) & (Z < 575)


def navigable():
    ramp = (Z >= 574) & (Z <= 579) & (X >= 275) & (X <= 289)
    deck = (Z >= 578) & (Z <= 594) & (X >= 261) & (X <= 299)
    return land() | ramp | deck


def edge(mask):
    return mask & ~(
        np.roll(mask, 1, axis=0)
        & np.roll(mask, -1, axis=0)
        & np.roll(mask, 1, axis=1)
        & np.roll(mask, -1, axis=1)
    )


def depot_line(x):
    return 284 + (x - 434) // 3


def assignments():
    """Exclusive ownership, including common door sills and the two sides of the rail line."""
    area = navigable()
    fuel = ((X <= 406) | ((X <= 434) & (Z > 190))) & (Z <= SALLY_Z)
    admin = X >= 564
    intake = ((X >= 704) & (Z >= 242) & (Z < 344)) | ((X >= 716) & (Z >= 216) & (Z < 242))
    priority = [
        (10, Z > 477),
        (7, (X <= 248) & (Z <= 178)),
        (4, (X >= 539) & (X < 564) & (Z >= 261) & (Z <= 330)),
        (5, (X == 434) & (Z >= 190) & (Z <= 284)),
        (6, fuel),
        (5, ~admin & (X >= 406) & (depot_line(X) >= Z)),
        (3, admin & (Z <= 202) & (X < 733)),
        (1, intake),
        (2, admin & (Z < 265) & (X >= 591) & (X < 708)),
        (4, admin),
        (9, (X < 112) | ((Z >= 390) & (X <= 160))),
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
        for a, c in zip(boundaries, boundaries[1:]):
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


def seal(b):
    """The contour is continuous at the sea, not a square world border.
    Fill only gaps. Actual walls, closed door frames and a ship's deck remain visible.
    """
    m = b.playable = navigable()
    perimeter = edge(m)
    # Include the corner voxels where a diagonal stride could graze an outer stair.
    for dz in (-1, 1):
        for dx in (-1, 1):
            perimeter |= m & ~np.roll(m, (dz, dx), axis=(0, 1))
    # A vertical extension above tall loads prevents crossing from crane decks.
    solid = b.code("barrier")

    def plug(mask, low, high):
        stacks = b.blocks[low - LOW : high + 1 - LOW]
        area = stacks[:, mask]
        area[area == 0] = solid
        stacks[:, mask] = area

    plug(perimeter, 62, HIGH)
    # All actual passageways cross a single mechanically controlled line. Their masonry
    # and bars are visible at eye height. The high caps close the route from the roof.
    admin = (X == 564) & m
    heavy = (
        ((X == 406) & (Z <= 190))
        | ((Z == 190) & (X >= 406) & (X <= 434))
        | ((X == 434) & (Z >= 190) & (Z <= 284))
    ) & m
    south = ((Z == SALLY_Z) & (X <= 434) & (X > 300)) | ((X >= 434) & (X <= 564) & (depot_line(X) == Z))
    evac = (Z == 477) & (X >= 46) & (X <= 86)
    plug((admin | heavy | south | evac) & m, 65, HIGH)
    # Short water curtains beyond both breakwaters are retracted with the EVAC door.
    for a, c in CURTAINS:
        b.fill(*a, *c, "barrier")


CURTAINS = (((43, 60, 477), (45, 74, 477)), ((86, 60, 477), (88, 74, 477)))
