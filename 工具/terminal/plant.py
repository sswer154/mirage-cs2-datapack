"""Freight halls, the tank farm and the flooded pump-house service trench."""

from facade import paint_sign
from kit import crate, desk, drums, gate, railing, shelf, stripe
from plan import (
    ACCESS,
    FAILURE,
    GATES,
    POINTS,
    PUMP_DRIVES,
    SALLY,
    SHAFT,
    fuel_line,
    sump_left,
)
from walk import TOUCH
from world import (
    AIR,
    BLUE,
    BOX,
    COPPER,
    DARK,
    FRAME,
    GOLD,
    GREEN,
    IRON,
    LAMP,
    MIST,
    PALE,
    PAVE,
    RED,
    TEAL,
    TRIM,
    UNLIT,
    WATER,
    WHITE,
    WOOD,
    slab,
    stair,
)


def warehouses(b):
    # Corrugated roofs have a middle-grey finish distinct from the asphalt.
    b.recolor((502, 74, 220), (616, 78, 331), {"gray_concrete": "cyan_terracotta"})
    # Rear service passage wraps around the sealed third shed. Stay on the
    # depot side of the security fence all the way to the second loading bay.
    for x in range(570, 610):
        z = 326 + (x - 570) * 4 // 15
        b.fill(x, 65, z, x, 68, z + 3, AIR)
        b.fill(x, 64, z, x, 64, z + 3, PAVE)
    b.fill(600, 65, 330, 605, 68, 336, AIR)
    b.fill(606, 65, 334, 617, 68, 336, AIR)
    gate(b, 606, 335, "east", 3, 4)
    gate(b, 616, 298, "north", 5, 5)
    b.fill(614, 65, 294, 618, 68, 301, AIR)
    # Standalone portals meet the sloping wall at its midpoint. The third
    # hall stays closed. Keep the three roof spans and their pitch unchanged.
    for k, (x, z) in enumerate(((527, 267), (560, 276)), 1):
        for side in (-1, 1):
            u = x + 11 * side
            v = z - 43 * side
            b.fill(u - 3, 65, v - 5, u + 3, 70, v + 4, AIR)
            b.fill(u - 3, 64, v - 5, u + 3, 64, v + 4, TRIM)
            gate(b, u, v, "north" if side == 1 else "south", 7, 6)
            b.fill(u - 4, 71, v - 1, u + 4, 71, v + 1, TEAL)
            stripe(b, u - 3, v + side, u + 3, v + side)
            if side == 1:
                b.fill(u - 2, 72, v - 2, u + 2, 76, v - 2, AIR)
                paint_sign(b, str(k), u + 1, 72, v - 1, "north")
        for side in (-1, 1):
            m = x + 13 * side
            b.fill(m - 4, 65, z - 3, m + 4, 69, z + 3, AIR)
            b.fill(m - 4, 64, z - 3, m + 4, 64, z + 3, PAVE)
            gate(b, m, z, "west" if side < 0 else "east", 5, 5, trim=TEAL)
        # Keep the middle aisles clear. Small cross aisles break up long fire lanes.
        for n in (-32, -21, -11, 12, 24, 32):
            center = x - round(n * 0.268)
            lo, hi = center - 8, center + 4
            if (n + k) % 3:
                shelf(b, lo, z + n, 6, tall=5)
                crate(b, hi, z + n + 1, n=4, height=2 if n < 0 else 4)
            else:
                drums(b, lo, z + n, n=5)
                shelf(b, hi, z + n + 2, 6, tall=4)
        for n in (-30, -10, 10, 30):
            u = x - round(n * 0.268)
            for i in (-9, 9):
                b.fill(u + i, 65, z + n, u + i, 73, z + n, FRAME)
                b.put(u + i, 66, z + n, GOLD)
            b.fill(u - 9, 73, z + n, u + 9, 73, z + n, FRAME)
            if n in (-10, 30):
                b.ceiling(u, 72, z + n)
        b.sample("FREIGHT-" + str(k), x, z)
    # Office and fire depot lanes west of the sheds, with an inspection desk.
    b.fill(480, 65, 246, 485, 68, 255, AIR)
    gate(b, 482, 251, "south", 4, 4)
    b.fill(477, 65, 228, 491, 68, 244, AIR)
    desk(b, 480, 231)
    shelf(b, 478, 240, 6)
    b.fill(488, 65, 230, 488, 67, 235, TEAL)
    b.sample("OIL-OFFICE", 486, 235)
    # Heavy door with an openable nine by five leaf in the main fence.
    b.fill(487, 65, 264, 504, 69, 272, AIR)
    b.fill(487, 64, 264, 504, 64, 272, PAVE)
    # Lower steel sheet, inset pedestrian hatch and open grille beneath
    # the running beam. The full 9 x 5 leaf slides away as one unit.
    (_, base, first), (_, head, last) = GATES["heavy"]
    b.fill(494, base, first, 494, base + 1, last, PALE)
    b.lattice(494, base + 2, first, 494, head, last)
    b.fill(494, base, 270, 494, base + 1, 270, TEAL)
    b.put(494, base + 1, 267, TRIM)
    for z in (263, 273):
        b.fill(493, 65, z, 495, 70, z, TEAL)
        b.put(495, 66, z, RED)
        b.put(495, 69, z, LAMP)
    b.fill(493, 70, 264, 495, 71, 272, AIR)
    b.fill(494, 70, 264, 494, 70, 272, FRAME)
    b.lattice(494, 71, 264, 494, 71, 272)
    for z in (265, 269, 272):
        b.fill(494, 67, z, 494, 69, z, TEAL)
    for x in range(487, 496):
        b.put(x, 64, 265, WHITE)
    stripe(b, 496, 264, 496, 272)
    b.sample("heavy", 495, 268)
    b.fill(474, 65, 257, 478, 67, 260, AIR)
    b.fill(475, 65, 258, 478, 65, 258, WOOD)
    b.put(475, 66, 258, "lantern")
    # The metal fence continues on both sides of the electrical closet.
    b.fill(499, 65, 228, 510, 68, 230, AIR)
    b.fill(551, 65, 222, 553, 67, 226, AIR)
    b.fill(551, 65, 222, 556, 67, 223, AIR)
    b.fill(555, 65, 229, 560, 68, 231, AIR)


def pipe_crossing(b):
    # A pedestrian span over the fuel supply pipes before the first loading bay.
    b.fill(364, 65, 250, 368, 72, 274, AIR)
    b.fill(364, 64, 250, 368, 64, 274, PAVE)
    b.fill(359, 65, 260, 373, 66, 264, DARK)
    for z in (260, 262, 264):
        b.fill(359, 67, z, 373, 67, z, COPPER if z != 262 else TEAL)
        for x in (360, 365, 372):
            b.put(x, 67, z, IRON)
    b.fill(364, 69, 257, 368, 69, 267, FRAME)
    for z in (257, 264, 267):
        b.posts(((364, z), (368, z)), 65, 68, IRON)
        b.fill(364, 68, z, 368, 68, z, DARK)
    for x in (364, 368):
        railing(b, x, 257, x, 267, h=70)
        for i in range(5):
            for z in (252 + i, 272 - i):
                b.fill(x, 65, z, x, 65 + i, z, FRAME)
                b.put(x, 66 + i, z, IRON if i % 2 == 0 else "iron_bars[north=true,south=true]")
    b.stairs(365, 64, 252, "south", 5)
    b.stairs(365, 64, 272, "north", 5)
    for z in (257, 267):
        stripe(b, 365, z, 367, z, base=69)
    for z in (259, 260, 265):
        b.put(367, 70, z, "cobweb")
    b.put(364, 70, 266, UNLIT)
    b.sample("pipe-stair", 366, 264, 71)


def fuel(b):
    # The middle row includes a flat annular site and two incomplete shells.
    b.circle(448, 200, 9.5, 64, 64, TRIM, hollow=True)
    b.circle(448, 200, 8, 64, 64, DARK, hollow=True)
    # The original tanks have winding service stairs. Retain their outline,
    # with a locked maintenance grille across each exposed ascent.
    for x, z in ((300, 174), (337, 184), (375, 194)):
        # Tank seams are blue, with a red guard rail above the inspection walk.
        b.recolor(
            (x - 16, 65, z - 16),
            (x + 16, 86, z + 16),
            {TRIM: IRON, "light_blue_terracotta": "lapis_block"},
        )
        b.recolor((x - 16, 81, z - 16), (x + 16, 86, z + 16), {PALE: TRIM, IRON: WHITE})
        b.fill(x - 17, 69, z + 3, x - 13, 76, z + 4, FRAME)
        b.fill(x - 17, 72, z + 3, x - 13, 72, z + 3, GOLD)
    # The two rows of smaller tanks have a warm wall and a thin red
    # maintenance band. Retain the sloped conduits and the railings.
    for x, z in ((387, 244), (407, 249), (427, 254), (382, 262), (402, 268), (422, 273)):
        b.recolor((x - 8, 65, z - 8), (x + 8, 75, z + 8), {PALE: "light_gray_terracotta"})
        b.recolor((x - 8, 71, z - 8), (x + 8, 71, z + 8), {"light_gray_terracotta": "red_terracotta"})
    b.fill(276, 65, 194, 287, 68, 197, AIR)
    gate(b, 280, 196, "west", 3, 4, trim=TEAL)
    for x, z in ((400, 223), (434, 237), (364, 215)):
        drums(b, x, z, n=3, color=TEAL)
    pipe_crossing(b)
    # Guard the two service landings which connect the pipe bridge and
    # the east catwalk to the roofs of all six small tanks.
    b.fill(437, 73, 250, 438, 74, 250, FRAME)
    b.put(438, 72, 250, GOLD)
    b.put(369, 72, 267, IRON)
    # Keep the loading lane along the near side of the tank cars.
    for x in range(362, 480):
        z = fuel_line(x) + 4
        # Steel blue stanchions and the galvanised roof along the fuel spur.
        if x < 455:
            b.recolor((x, 69, z), (x, 76, z + 9), {PALE: TRIM, "gray_concrete": "clay"})
            b.recolor((x, 65, z), (x, 68, z + 9), {TEAL: "lapis_block", "gray_concrete": "lapis_block"})
        b.fill(x, 65, z, x, 67, z + 2, AIR)
        b.fill(x, 64, z, x, 64, z + 2, PAVE)
    b.fill(362, 65, 281, 364, 67, 311, AIR)
    b.fill(362, 64, 281, 364, 64, 311, PAVE)
    b.fill(469, 65, 311, 479, 67, 313, AIR)
    # Each port has an inner lock, a plate and one iron door. Approach from the
    # plant only. There is no pressure plate on the rail side.
    for x, y, z in SALLY:
        b.fill(x - 1, 65, z - 4, x + 1, 68, z + 3, AIR)
        b.fill(x - 1, 65, z + 2, x + 1, 67, z + 5, AIR)
        b.fill(x - 1, 64, z + 2, x + 1, 64, z + 5, PAVE)
        b.fill(x - 1, 64, z - 4, x + 1, 64, z + 3, PAVE)
        gate(b, x, z, "south", 1, 2, trim=TEAL)
        b.door(x, y, z, "south")
        b.gates.append((x, y, z))
        b.put(x, y, z - 1, "stone_pressure_plate")
        for i in (x - 1, x + 1):
            b.fill(i, 65, z - 2, i, 68, z + 1, FRAME)
            b.put(i, 66, z - 2, GOLD)
        b.fill(x, 67, z - 2, x, 68, z - 1, TEAL)
        b.fill(x, 65, z - 2, x, 66, z - 2, IRON)
        b.put(x, 64, z + 1, WHITE)
    b.sample("oil-exit", 367, 274)


def revetment(b):
    """The two sloping concrete faces meet south of the pump station."""
    # In plan the faces follow the same 15-degree axes as the tank yard.
    # Rise about five blocks between the wet toe and the fence. Retain
    # the solid toe, the pier foundation and equipment along the crest.
    for z in range(137, 234):
        for x in range(230, 357):
            inset = min(x + 0.268 * z - 283.17, 138 + 0.268 * x - z)
            if not -1 <= inset < 8.2:
                continue
            if b.at(x, 64, z) != PAVE or b.at(x, 65, z) != AIR:
                continue
            deck = max(60, round(0.557 * inset) + 59)
            if deck < 64:
                b.fill(x, deck + 1, z, x, 64, z, AIR)
                b.put(x, deck, z, PAVE)


def pumps(b):
    revetment(b)
    # Heights are block positions. The middle four sheets finish at 72 m.
    pitch = (69, 70, 70, 70, 70, 71, 71)
    # Echo the shallow angle of the actual long north-south hall. Design the
    # trench in the same local frame, including the narrowing at the bottom.
    for z in range(149, 193):
        start = sump_left(z) - 2
        end = start + 13
        b.fill(start, 64, z, end, 64, z, PAVE)
        b.fill(start, 65, z, end, 69, z, AIR)
        # A three-step pitched roof. Trusses span the hall and end at a
        # glazed north gable. Close the staggered ends of every sheet.
        b.fill(start, 70, z, end, 72, z, AIR)
        for i in range(14):
            x = start + i
            edge = min(i, 13 - i)
            h = pitch[edge]
            b.put(x, h, z, "light_blue_concrete" if edge < 4 else "cyan_concrete")
            if edge == 5:
                b.put(x, h - 1, z, "light_blue_concrete")
            if z in (149, 192) and h > 69:
                b.fill(x, 69, z, x, h - 1, z, MIST)
            if z % 5 == 0 or z == 149:
                b.put(x, 69, z, slab("smooth_stone", top=True))
                if edge in (5, 6):
                    b.put(x, 70, z, "iron_bars[east=true,west=true]")
        for x in (start, end):
            b.fill(x, 65, z, x, 69, z, WHITE if x == start else "white_terracotta")
            if z % 5 == 0:
                b.fill(x, 65, z, x, 69, z, TEAL)
            b.put(x, 68, z, MIST if z % 5 else TEAL)
            b.put(x, 69, z, TRIM)
            if x == start and z % 6 == 2:
                b.put(x, 66, z, "orange_terracotta")
                b.put(x, 67, z, BLUE)
        if z in (149, 192):
            b.fill(start, 65, z, end, 68, z, BLUE)
    # Tie the inside corner of each angled wall to the next panel.
    for z in range(150, 193):
        x = sump_left(z) - 2
        if sump_left(z) != sump_left(z - 1):
            for i in (x + 1, x + 14):
                b.fill(i, 65, z, i, 69, z, BLUE)
                b.put(i, 68, z, TEAL)
    # Closed white side door and the live one on the north facade.
    b.fill(258, 65, 150, 258, 67, 151, WHITE)
    b.fill(264, 65, 144, 269, 68, 148, AIR)
    b.fill(264, 64, 144, 269, 64, 148, PAVE)
    b.fill(260, 65, 146, 263, 72, 148, AIR)
    b.fill(260, 65, 149, 270, 68, 149, BLUE)
    gate(b, 267, 149, "north", 1, 2, trim=TEAL)
    b.door(267, 65, 149, "north", hinge="right")
    b.put(268, 66, 148, RED)
    b.put(268, 65, 148, IRON)
    b.fill(264, 69, 146, 270, 72, 148, AIR)
    b.fill(258, 69, 148, 271, 69, 148, TEAL)
    for x in range(258, 272):
        ridge = pitch[min(x - 258, 271 - x)]
        b.put(x, ridge, 148, TRIM)
        if ridge > 70:
            b.fill(x, 70, 148, x, ridge - 1, 148, TEAL if x in (261, 264, 268) else MIST)
    b.fill(258, 65, 149, 259, 68, 149, BLUE)
    b.fill(261, 65, 148, 261, 66, 148, TEAL)
    b.put(261, 67, 148, slab("smooth_stone"))
    b.put(263, 65, 146, WOOD)
    b.put(262, 65, 146, stair("spruce", "south"))
    b.put(266, 66, 149, TEAL)
    stripe(b, 265, 147, 269, 147)
    b.fill(268, 65, 151, 269, 66, 151, TEAL)
    b.put(268, 66, 151, "chiseled_copper")
    b.put(268, 67, 151, "lever[face=floor,facing=north]")
    b.put(269, 66, 151, RED)
    b.put(266, 69, 155, LAMP)
    b.fill(259, 65, 152, 262, 65, 152, DARK)
    b.fill(260, 66, 152, 262, 66, 152, TEAL)
    b.fill(260, 67, 152, 260, 69, 152, COPPER)
    b.sample("PS-control", 268, 152)
    # A solid backing surrounds the wet volume, even at the stair-stepped
    # sides. The remaining Y=59 drain runs along the east edge.
    a, c = SHAFT
    b.fill(a[0] - 1, 58, a[2] - 1, c[0] + 1, 63, c[2] + 1, TEAL)
    for z in range(a[2], c[2] + 1):
        x = sump_left(z)
        b.fill(x, 59, z, x + 6, 63, z, WATER)
        b.fill(x, 59, z, x + 4, 59, z, PAVE)
        b.fill(x, 64, z, x + 6, 69, z, AIR)
        for side in (x - 1, x + 7):
            b.put(side, 65, z, IRON if z % 5 == 0 else "iron_bars[north=true,south=true]")
            b.fill(side, 66, z, side, 69, z, "barrier")
            if z in (166, 181):
                b.put(side, 62, z, LAMP)
        if z % 5 == 0:
            b.fill(x - 1, 69, z, x + 7, 69, z, slab("smooth_stone", top=True))
    # Each change in the trench centreline needs a return on both rails.
    # Keep the extra uprights on the dry side so the water column stays clear.
    for z in range(a[2], c[2] + 1):
        x = sump_left(z)
        for step in (-1, 1):
            if a[2] <= z + step <= c[2] and sump_left(z + step) > x:
                for u, row in [(x + 8, z), (x - 1, z + step)]:
                    if b.at(u, 66, row) not in (AIR, "barrier"):
                        continue  # A wall panel already closes this corner.
                    b.put(u, 65, row, IRON)
                    b.fill(u, 66, row, u, 69, row, "barrier")
    # A full landing reaches the wall before the first wet pump plinth.
    b.fill(260, 59, 162, 263, 59, 162, PAVE)
    b.put(260, 59, 163, PAVE)
    # Seven sets in one diagonal row. Two have dry bases beside the
    # controls. The other five stand on solid piers in the draining basin.
    for i, (x, z) in enumerate(PUMP_DRIVES):
        if i >= 2:
            b.fill(x, 59, z, x + 2, 63, z, FRAME)
        b.fill(x, 64, z, x + 2, 64, z, TEAL)
        b.put(x, 65, z, "chiseled_copper")
        b.put(x + 1, 65, z, slab("polished_andesite"))
        b.put(x + 2, 65, z, COPPER)
        if i >= 2:
            b.put(x, 63, z, IRON)
    b.fill(251, 60, 186, 252, 61, 188, IRON)
    b.put(252, 60, 187, BOX)
    b.put(251, 62, 187, TEAL)
    # Flush grates keep the forty-four water sources visible in the low
    # channel, without dropping the player below the walking surface.
    for z in range(a[2], c[2] + 1):
        for x in range(sump_left(z) + 5, sump_left(z) + 7):
            if b.at(x, 59, z) == WATER:
                b.put(x, 59, z, "waxed_oxidized_copper_grate[waterlogged=true]")
    b.fill(259, 58, 153, 263, 64, 161, FRAME)
    b.fill(260, 60, 154, 262, 68, 160, AIR)
    b.fill(*ACCESS[0], *ACCESS[1], IRON)
    b.stairs(260, 59, 158, "north", 5)
    for x in (259, 263):
        railing(b, x, 154, x, 160)
    b.put(263, 62, 159, LAMP)
    stripe(b, 260, 153, 262, 153)
    for z in (161, 190):
        x = sump_left(z)
        railing(b, x - 1, z, x + 7, z)
        b.fill(x - 1, 66, z, x + 7, 69, z, "barrier")
    # The beige service wall bisects the hall above the pit. Hang it from
    # the roof steel, leaving the flooded volume and the return path below
    # clear. Short returns close the joints along the oblique line.
    for z in range(162, 189):
        # Round toward the service side. The opposite rounding closes
        # the sightline down the length of the motor row at each return.
        x = sump_left(z) + 1
        b.fill(x, 65, z, x, 69, z, "white_terracotta")
        b.put(x, 65, z, TRIM)
        b.put(x, 69, z, FRAME)
        if z > 162 and sump_left(z - 1) != sump_left(z):
            b.fill(x + 1, 65, z, x + 1, 69, z, "white_terracotta")
            b.put(x + 1, 69, z, FRAME)
        if z in (168, 177, 185):
            b.put(x, 67, z, PALE)
        if z in (166, 172, 181):
            b.put(x + 1, 65, z, TEAL)
            b.put(x + 1, 66, z, stair("polished_andesite", "west", top=True))
    b.fill(252, 65, 186, 256, 68, 186, "white_terracotta")
    b.fill(252, 69, 186, 257, 69, 186, FRAME)
    b.fill(256, 65, 187, 256, 68, 191, "white_terracotta")
    b.fill(253, 65, 191, 255, 66, 191, IRON)
    b.put(254, 66, 191, TEAL)
    b.sample("PS-stair", 261, 159, 61)
    b.sample("PS-safe", 253, 187, 61)


def supplies(b):
    for key, (x, y, z) in POINTS.items():
        if key.startswith("ep"):
            b.fill(x, y, z, x, y + 2, z, BLUE)
            b.put(x, y + 1, z, RED if key == FAILURE else GREEN)
            b.put(x, y + 3, z, LAMP if key == FAILURE else UNLIT)
        elif key.startswith(("key", "sz")) or key in ("emergency", "kit"):
            b.put(x, y, z, BOX)
            b.put(x, y - 1, z, GOLD)
            b.put(x, y + 1, z, AIR)
        else:
            continue
        if key in TOUCH:
            a, h, c = TOUCH[key]
            b.fill(a, h, c, a, h + 2, c, AIR)
            b.put(a, h - 1, c, PAVE)


def industrial_quarter(b):
    warehouses(b)
    fuel(b)
    pumps(b)
    # The gable is painted blue sheet metal and the inner side panels are white.
    b.recolor((246, 65, 148), (272, 72, 192), {BLUE: "light_blue_concrete"})
    for z in range(150, 192):
        x = sump_left(z) - 2
        for u in (x, x + 13):
            for y in range(65, 69):
                if b.at(u, y, z) in (PALE, "white_terracotta"):
                    b.put(u, y, z, WHITE)
    supplies(b)
