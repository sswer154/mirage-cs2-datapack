"""The three loading bays between the diagonal stores and the railway fence."""

from bounds import depot_line
from world import AIR, DARK, FRAME, GOLD, INK, IRON, PALE, PAVE, RED, TEAL, WHITE, slab, stair


def loading_apron(b):
    # The driveable strip along the roller doors is also the uncut route
    # from D3. Leave the rear scenery intact beyond the rail fence.
    for x in range(503, 595):
        edge = 310 + (x - 508) * 4 // 15
        limit = int(depot_line(x - 1)) - 1
        b.fill(x, 64, edge + 2, x, 64, limit, PAVE)
        b.fill(x, 65, edge + 2, x, 69, limit, AIR)
        if x % 6 in (1, 2, 3):
            b.put(x, 64, limit - 1, WHITE)
        if 560 <= x < 581:
            # Diagonal hatch marks in front of the third warehouse.
            for z in range(edge + 4, edge + 10):
                if (x + z * 2) % 5 == 0:
                    b.put(x, 64, z, GOLD)
    van_and_rack(b)
    stacker(b)
    # The group of three 6 m containers lies across the long one. The
    # group leaves the loading strip open even with the truck in the turn.
    for i in range(3):
        x = 581 + i * 3
        z = 334 + i
        for depth in range(6):
            a = x - depth // 4
            mat = ("green_terracotta", "red_terracotta", "cyan_terracotta")[i]
            b.fill(a, 65, z + depth, a + 2, 67, z + depth, mat if depth % 3 else TEAL)
            b.fill(a, 68, z + depth, a + 2, 68, z + depth, mat)
            if i == 1:
                b.fill(a, 69, z + depth, a + 2, 71, z + depth, "brown_terracotta")
    for x in range(584, 596):
        z = 334 + (x - 584) * 4 // 15
        b.fill(x, 65, z, x, 67, z + 1, "gray_terracotta" if x & 1 else TEAL)
        b.fill(x, 68, z, x, 68, z + 1, DARK)
    b.lattice(596, 65, 335, 596, 67, 336)


def apron_masts(b):
    # Reconnect the surveyed lattice legs to the new pavement. The first
    # two storeys of the lattice are otherwise lost when grading the road.
    for x, z in ((530, 321), (562, 330), (594, 339)):
        for u in range(x - 1, x + 2):
            for w in range(z - 1, z + 2):
                if b.at(u, 70, w).startswith("iron_bars"):
                    b.put(u, 65, w, PALE)
                    b.put(u, 66, w, WHITE)
                    b.fill(u, 67, w, u, 69, w, "iron_bars")
                    b.put(u, 64, w, GOLD)


def van_and_rack(b):
    # Cab and curtainside on the first bend. The left side of this truck
    # is the landmark before the pedestrian gate, separate from DoorLink 23.
    for x, z in enumerate((314, 314, 313, 313, 313), 504):
        for i in range(2):
            b.put(x, 65, z + i, "black_wool" if x in (505, 508) else DARK)
            b.put(x, 66, z + i, PALE if x <= 506 else WHITE)
            b.put(x, 67, z + i, PALE if x <= 506 else "gray_stained_glass")
            b.put(x, 68, z + i, slab("smooth_stone"))
    b.put(508, 66, 313, IRON)
    # Open flat rack with high end frames, boards and short retaining posts.
    for x in range(513, 526):
        z = 316 + (x - 513) * 4 // 15
        b.fill(x, 65, z, x, 65, z + 2, DARK)
        b.fill(x, 66, z, x, 66, z + 2, slab("spruce"))
        for c in (z, z + 2):
            if x % 3 == 0:
                b.put(x, 66, c, TEAL)
        if x in (513, 525):
            b.fill(x, 66, z, x, 67, z + 2, TEAL)
            b.lattice(x, 68, z, x, 68, z + 2)
    # Cable reels on the approach to EP04, not on its interaction cell.
    for x, z in ((530, 324), (532, 325), (530, 326)):
        b.put(x, 65, z, "stripped_spruce_log")
        b.put(x, 66, z, slab("oak"))


def stacker(b):
    # Red Kalmar beside the middle bay. A raised boom holds a twelve-metre
    # container across the chassis, at right angles to the steering wheels.
    for z in range(325, 333):
        left = 550 - (z - 325) // 3
        b.fill(left, 65, z, left + 3, 65, z, DARK)
        b.fill(left, 66, z, left + 3, 67, z, RED)
        if z in (326, 327, 330, 331):
            for x in (left - 1, left + 4):
                b.fill(x, 65, z, x, 66, z, INK)
                b.put(x, 67, z, slab("red_sandstone"))
    b.fill(550, 68, 327, 551, 69, 329, "black_stained_glass")
    b.fill(550, 70, 327, 551, 70, 329, RED)
    b.put(549, 68, 329, stair("polished_blackstone", "east"))
    for x in (550, 553):
        b.put(x, 66, 325, IRON)
    for j in range(6):
        b.fill(552, 68 + j, 326 + j, 553, 69 + j, 327 + j, FRAME)
    b.fill(551, 73, 331, 553, 74, 334, DARK)
    # Steel spreader and the suspended container. Retain three metres
    # clear below the free end of the load on the rail side.
    for x in range(547, 559):
        z = 335 - (x - 547) * 4 // 15
        b.fill(x, 68, z, x, 71, z + 1, "red_terracotta" if x % 4 else "brown_terracotta")
        b.fill(x, 72, z, x, 72, z + 1, DARK)
        b.put(x, 73, z, GOLD if x in (548, 557) else FRAME)
    b.fill(547, 68, 335, 547, 71, 336, TEAL)
    b.fill(558, 68, 333, 558, 71, 334, TEAL)
