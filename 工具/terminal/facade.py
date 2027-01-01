"""Warehouse bay numbers and human-scale wayfinding."""

from world import TEAL, WHITE


def paint_sign(b, name, x, height, z, face, background=TEAL, color=WHITE):
    """Text on one real five-high band, tied to the wall behind the ends."""
    length = len(name) * 4 - 1
    if face in ("east", "west"):
        last = z + (1 if face == "west" else -1) * (length - 1)
        b.fill(x, height, min(z, last) - 1, x, height + 4, max(z, last) + 1, background)
    else:
        last = x + (1 if face == "south" else -1) * (length - 1)
        b.fill(min(x, last) - 1, height, z, max(x, last) + 1, height + 4, z, background)
    b.letters(name, x, height, z, face, color)


def placards(b):
    """Human-scale wayfinding without changing rooflines or adding light."""
    from plan import POINTS
    from walk import TOUCH
    from world import AIR, DIRECTIONS, state

    items = [
        (758, 67, 258, "north", "ARMORY", "军械库"),
        (769, 69, 204, "south", "MS", "客运入口"),
        (641, 67, 362, "south", "D3", "安全室"),
        (266, 66, 148, "north", "PS", "泵站"),
        (269, 66, 152, "south", "DRAIN", "排水"),
        (75, 67, 548, "north", "EVAC", "检票口"),
        (899, 67, 371, "east", "START", "整备屋"),
        (496, 67, 273, "east", "FUEL", "油库"),
        (327, 66, 668, "north", "728", "T9"),
    ]
    for n in range(1, 11):
        key = f"ep{n}"
        x, y, z = POINTS[key]
        a, _, c = TOUCH[key]
        face = next(k for k, d in DIRECTIONS.items() if d == (a - x, c - z))
        items.append((a, y + 2, c, face, f"EP{n:02}", "配电箱"))
    for x, y, z, face, label, caption in items:
        dx, dz = DIRECTIONS[face]
        assert b.at(x, y, z) == AIR and b.at(x + dx, y, z + dz) == AIR, label
        assert b.at(x - dx, y, z - dz) not in (AIR, "barrier"), label
        b.put(x, y, z, state("birch_wall_sign", facing=face))
        b.placards[x, y, z] = ("", label, caption, "")
