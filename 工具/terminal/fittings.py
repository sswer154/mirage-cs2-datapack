"""Small, non-colliding details shared by the rehearsal save and the campaign.

All structural surfaces and interaction targets remain real blocks. Specify the
origin in survey blocks and the offsets & size in sixteenths of a block.
"""

from plan import LOCKERS, POINTS
from world import DARK, INK, IRON, RED, TEAK, TEAL, WHITE


def fittings(*, campaign=False):
    scenes = {}

    def at(group):
        x0, y0, z0 = POINTS[group]
        parts = scenes.setdefault(group, [])

        def put(material, x, y, z, dx=0, dy=0, dz=0, w=16, h=16, d=16, *, facing=None, form=None, replaces=0):
            row = [material, (x - x0) * 16 + dx, (y - y0) * 16 + dy, (z - z0) * 16 + dz, w, h, d]
            if ":" not in material:
                parts.append(row)
                return
            # The same construction also builds the unmodded save. Keep
            # each fallback adjacent and never depend on a global row id.
            if not campaign:
                return
            fallback = []
            if replaces:
                fallback = parts[-replaces:]
                assert len(fallback) == replaces and all(isinstance(v, list) for v in fallback)
                del parts[-replaces:]
            entry = {"model": row, "fallback": fallback}
            if facing:
                entry["facing"] = facing
            if form is not None:
                entry["form"] = form
            parts.append(entry)

        return put

    # Checkpoint seating, slatted blind, red medical cabinet and wall monitor.
    put = at("spawn")
    for x, z, n in ((902, 377, 2), (907, 370, 4), (912, 375, 2)):
        for i in range(x, x + n + 1):
            put("stripped_oak_wood", i, 65, z, -1, 5, 4 if z == 370 else 1, 2, 7, 11)
    for x, z in ((899, 376), (903, 375), (906, 375)):
        for j in range(z, z + 3):
            put("stripped_oak_wood", x, 65, j, 1 if x == 906 else 4, 5, -1, 11, 7, 2)
    for j in (3, 10, 17, 24):
        put("oak_planks", 899, 66, 373, 16, j, 1, 1, 4, 15)
    put(RED, 905, 66, 374, 2, 2, 7, 12, 7, 8)
    put(WHITE, 905, 66, 374, 7, 3, 6, 2, 5, 1)
    put(WHITE, 905, 66, 374, 5, 5, 5, 6, 1, 1)
    put(DARK, 912, 67, 369, 0, -2, 16, 48, 19, 2)
    put(INK, 912, 67, 369, 2, 0, 18, 44, 15, 1)
    put(RED, 912, 67, 369, 1, -1, 18, 1, 1, 1)

    # Let the top project beyond all four block edges. A top flush
    # with the counter shimmers as the camera moves along the desk.
    put("stripped_oak_wood", 910, 66, 371, -1, -1, -1, 50, 2, 18)
    for x, i, h in ((910, 1, 6), (910, 8, 10), (912, 2, 7)):
        put("green_terracotta", x, 66, 371, i, 1, 2, 7, h, 10)
        put(TEAK, x, 66, 371, i, h - 1, 12, 7, 1, 1)
    put("smooth_quartz", 912, 66, 371, 10, 1, 6, 5, 1, 8)
    for i in range(4):
        put(RED, 907, 66, 369, i * 6, 5, 16, 5, 5, 1)
        put(WHITE, 907, 66, 369, i * 6 + 1, 7, 17, 3, 1, 1)
    for i, x, z in ((0, 904, 373), (1, 912, 376), (2, 913, 376), (3, 906, 371)):
        put("smooth_quartz", x, 65, z, i * 3, 0, i, 6, 1, 5)

    # Low pallet, water jugs and the privacy screen behind the aid desk.
    for i in (0, 6, 12):
        put("oak_planks", 899, 65, 372, 1, 0, i, 14, 2, 4)
    for i, j in ((1, 1), (8, 1), (5, 8)):
        put("blue_terracotta", 899, 65, 372, i, 2, j, 6, 9, 6)
        put("light_blue_stained_glass", 899, 65, 372, i, 4, j - 1, 6, 5, 1)
        put(WHITE, 899, 65, 372, i + 2, 11, j + 2, 2, 2, 2)
        put("yuushya:large_water_bottle", 899, 65, 372, i - 2, 2, j - 2, 10, 11, 10, form=1, replaces=3)
    put("yuushya:air_conditioner", 914, 67, 375, 0, 3, -12, 15, 15, 15, facing="east")
    put("yuushya:mini_printer", 914, 66, 372, 3, 0, 1, 13, 13, 13, facing="east")
    put("yuushya:fluorescent_lamp", 907, 68, 372, facing="east")
    put("gray_wool", 904, 65, 375, 0, 17, 0, 32, 17, 2)
    for dx in (0, 31):
        put(IRON, 904, 65, 375, dx, 18, -1, 1, 18, 1)
    put(TEAL, 904, 65, 374, -1, 15, -1, 50, 3, 18)
    for dx in (4, 15, 25):
        put(INK, 899, 66, 370, dx, -1, 16, 2, 3, 1)
        put(DARK, 899, 67, 370, dx - 1, 4, 16, 5, 1, 1)
    put("green_terracotta", 900, 66, 370, 5, -7, 17, 5, 18, 2)
    put(WHITE, 899, 68, 371, 2, -1, 1, 12, 1, 2)

    # Armory front desk. Papers and the trailing cable stop short of B.
    put = at("armory_a")
    put("blue_concrete", 754, 66, 258, 1, 5, 16, 45, 22, 1)
    for i in (3, 13, 24, 35):
        put("smooth_quartz", 754, 66, 258, i, 7 + i % 3, 17, 8, 11, 1)
    for y in (3, 8, 13):
        put("smooth_stone", 755, 65, 264, 0, y, -1, 48, 1, 1)
    put("green_terracotta", 755, 66, 264, 4, 1, 4, 7, 7, 9)
    put(RED, 754, 66, 265, -1, 6, 4, 1, 7, 9)
    put(WHITE, 754, 66, 265, -2, 8, 5, 1, 3, 7)
    put(TEAL, 754, 66, 260, 3, 0, 2, 10, 7, 2)
    put(INK, 754, 66, 260, 4, 1, 4, 8, 5, 1)
    put(TEAL, 754, 66, 260, 3, 0, 5, 10, 1, 6)
    put("yuushya:laptop", 754, 66, 260, 1, 0, 1, 14, 13, 14, facing="north", replaces=3)
    put("yuushya:fluorescent_lamp", 756, 68, 262, facing="east")
    put("yuushya:jack", 755, 65, 259, 0, 3, 0, facing="north")
    for z in (267, 268, 269):
        put("stripped_oak_wood", 753, 65, z, 1, 5, -1, 11, 7, 2)
    for x, z, offset, w, d in ((756, 262, 6, 2, 33), (753, 262, 6, 48, 2),
                              (753, 262, 8, 2, 62), (752, 266, 6, 18, 2)):
        put(INK, x, 65, z, 6, 0, offset, w, 1, d)
    put("oak_planks", 751, 66, 265, 16, 3, -11, 1, 24, 36)
    for i in range(3):
        put("smooth_quartz", 751, 66, 265, 17, 7 + 2 * i, -8 + i * 10, 1, 12, 8)
    # A second extinguisher and a green emergency light above C.
    put(RED, 751, 65, 270, 7, 6, -2, 6, 12, 4)
    put(INK, 751, 66, 270, 7, 2, -2, 4, 2, 3)
    put(WHITE, 751, 65, 270, 8, 10, -3, 4, 5, 1)
    put("yuushya:fire_extinguisher", 751, 65, 270, -3, 6, -6, 13, 13, 13, replaces=3)
    put("lime_terracotta", 752, 67, 271, 0, 0, 16, 16, 7, 1)
    put(WHITE, 752, 67, 271, 5, 3, 17, 6, 1, 1)
    # Boxed entrance wall and the exterior of the recessed locker bay.
    put("light_gray_concrete", 753, 65, 270, -1, 0, 0, 1, 32, 64)
    put("light_gray_concrete", 758, 65, 274, 0, 0, 16, 32, 32, 1)
    for i in (0, 15):
        put(TEAK, 754, 65, 266, -1, 0, i, 2, 32, 1)
    put(TEAK, 754, 67, 266, -2, -1, -2, 4, 3, 20)

    # Each locker has its own iron leaf, vent and latch, facing its actual
    # standing cell. None of the details changes the ray target behind it.
    put = at("gear")
    for i, (x, z, dx, _) in enumerate(LOCKERS):
        def face(material, a, h, depth, w, height, thickness):
            offset = 16 + depth if dx > 0 else -depth - thickness
            put(material, x, 65, z, offset, h, a, thickness, height, w)

        face("smooth_stone", 1, 4, 0, 14, 27, 1)
        if z == 269:  # One continuous plinth per bank of five doors.
            face(WHITE, 0, 0, 0, 5 * 16, 4, 3)
        # Keep the light gray steel door visible with either palette. At night
        # the darker industrial iron distinguishes the lock from its door.
        latch = 2 if i % 2 else 12
        face(DARK, latch, 15, 1, 2, 3, 1)
        put("create:industrial_iron_block", x, 65, z, 17 if dx > 0 else -2, 15, latch, 1, 3, 2, replaces=1)
        face(TEAL, 4, 27, 1, 8, 1, 1)
    # The left net comes down beside the desk. Stop the right one at the
    # top of the case so the gap does not narrow in front of either row.
    put = at("armory_a")
    for left, x, dx, z, dz, width in ((True, 755, 1, 269, 0, 19), (False, 758, 14, 268, 11, 17)):
        y = 4 if left else 22
        patches = ("dead_tube_coral", "dead_fire_coral", "dead_brain_coral", "dead_bubble_coral")
        offsets = ((0, 21), (10, 21), (22, 21), (34, 17)) if left else ((0, 13), (6, 14), (14, 13), (22, 11))
        for i, (bottom, height) in enumerate(offsets):
            put(patches[i], x, 65, z, dx, y + bottom, dz + i % 2, width, height, 1)
        strip = 17 if left else 11
        for i in range(3):
            put("glow_lichen", x, 65, z, dx + (1 if left else 0) + i % 2, y + i * strip, dz + 2 + i % 2, width - 2, strip, 1)
        if left:
            put("glow_lichen", 756, 65, 269, 4, 44, 0, 15, 11, 1)
            put("vine", 756, 65, 269, 5, 47, 2, 13, 8, 1)
        else:
            put("glow_lichen", 758, 65, 268, -1, 42, 11, 15, 13, 1)
            put("dead_bush", 758, 65, 268, -1, 41, 13, 15, 14, 2)
    # Cork panel immediately inside the wooden door, on the return
    # wall facing the lockers. Keep the letters off the interaction table.
    put("stripped_oak_wood", 755, 66, 265, 2, 2, 16, 39, 21, 1)
    put("smooth_quartz", 755, 66, 265, 6, 5, 17, 9, 11, 1)
    put(WHITE, 756, 66, 265, 7, 7, 17, 13, 13, 1)
    # A low water cabinet beneath the noticeboard and a patterned mat.
    put("green_terracotta", 758, 65, 266, -1, 15, 0, 17, 2, 17)
    for x, z in ((1, 1), (8, 1), (4, 8)):
        put("blue_terracotta", 758, 66, 266, x, 1, z, 6, 8, 6)
        put(WHITE, 758, 66, 266, x + 2, 9, z + 2, 2, 2, 2)
        put("yuushya:large_water_bottle", 758, 66, 266, x - 2, 1, z - 2, 10, 10, 10, form=1, replaces=2)
    put("yellow_terracotta", 755, 65, 266, 3, 0, 3, 41, 1, 22)
    put("red_wool", 755, 65, 266, 5, 1, 5, 37, 1, 18)
    put = at("gear")
    for i, mat in enumerate((RED, TEAL, "warped_planks", "blue_wool")):
        put(mat, 759, 66, 267, 9, 2, i * 3, 6, 6, 2)
        put(WHITE, 759, 66, 267, 8, 5, i * 3, 1, 2, 2)
    put("green_terracotta", 755, 66, 268, 12, 1, 6, 10, 4, 9)
    put("stripped_oak_wood", 755, 66, 268, 12, 5, 14, 10, 5, 1)
    put("moss_block", 755, 66, 268, 13, 5, 7, 8, 1, 6)
    put("red_terracotta", 755, 66, 268, 3, 1, 8, 3, 4, 3)
    for i in range(4):
        put("birch_planks", 756, 66, 274, 0, 9 + i * 6, -1, 32, 4, 1)
    put(IRON, 757, 65, 274, 0, 2, -2, 16, 10, 2)
    # Boots under the radiator and a shirt on the floor. Keep the bottle
    # entirely on the plinth, clear of the vents, latches and search targets.
    for x, z in ((5, 4), (10, 5)):
        put("blackstone", 757, 65, 273, x, 0, z, 4, 1, 7)
        put("stripped_oak_wood", 757, 65, 273, x, 1, z, 4, 2, 7)
        put("cauldron", 757, 65, 273, x, 3, z + 3, 4, 3, 4)
    put("dead_brain_coral_block", 757, 65, 272, 11, 0, 2, 10, 1, 12)
    put("dead_horn_coral_block", 757, 65, 272, 8, 0, 7, 3, 1, 5)
    put("light_gray_wool", 757, 65, 272, 12, 1, 8, 9, 1, 4)
    put("green_terracotta", 758, 65, 271, 13, 4, 9, 2, 5, 2)
    put("black_terracotta", 758, 65, 271, 14, 9, 9, 1, 2, 1)
    # Window desk. Horizontal blind, paper, cup, folders and flat case.
    # Keep the aisle free in front of the case.
    put("oak_planks", 759, 66, 267, -1, -2, -1, 18, 4, 34)
    put("stripped_spruce_wood", 759, 65, 268, -1, 0, 0, 1, 14, 16)
    for j in (6, 10, 14, 18, 22, 26):
        put("birch_planks", 760, 66, 267, -1, j, 0, 1, 2, 32)
    put("smooth_quartz", 759, 66, 267, 1, 2, 4, 6, 1, 8)
    put("smooth_quartz", 759, 66, 267, 5, 2, 13, 3, 4, 3)
    put("yuushya:mug", 759, 66, 267, 1, 2, 12, 9, 9, 9, facing="north", replaces=1)
    put("yuushya:desk_lamp_1", 755, 66, 268, -1, 1, -2, 10, 10, 10)
    put("yuushya:fluorescent_lamp", 757, 68, 267, facing="east")
    put(INK, 759, 66, 268, 2, 2, 2, 10, 3, 13)
    put("gray_concrete", 759, 66, 268, 2, 5, 2, 10, 1, 13)
    put(IRON, 759, 66, 268, 1, 3, 6, 1, 1, 5)
    for z in (4, 12):
        put(IRON, 759, 66, 268, 1, 4, z, 1, 1, 1)
    put(TEAL, 759, 65, 266, -1, 17, 1, 1, 28, 14)
    put(INK, 759, 66, 266, -2, 12, 3, 1, 3, 2)
    put("red_terracotta", 758, 65, 266, 1, 13, 16, 14, 2, 1)
    # The black search case rests on the fallen blue ATM, with the lid
    # behind it so the search ray reaches the blue block from the aisle.
    put = at("card")
    put(INK, 789, 66, 191, 0, 8, 13, 32, 8, 3)
    put("gray_concrete", 789, 66, 191, 1, 8, 1, 30, 1, 12)
    put(IRON, 789, 66, 191, 13, 3, -1, 6, 2, 1)
    # ATM screen and keypad on each machine. The black side of the
    # fallen unit faces the queue with its controls rotated a quarter turn.
    put("blue_concrete", 789, 65, 191, -1, 1, 1, 1, 14, 26)
    put(INK, 789, 65, 191, -2, 3, 4, 1, 10, 8)
    put(IRON, 789, 65, 191, -2, 5, 15, 1, 6, 4)
    put("blue_concrete", 789, 65, 193, -1, 0, -1, 1, 35, 16)
    put("blue_concrete", 789, 65, 193, 1, 0, -1, 15, 37, 1)
    put(INK, 789, 66, 193, 2, 2, -2, 12, 12, 1)
    put(IRON, 789, 66, 193, 3, 15, -2, 10, 2, 1)
    put(INK, 789, 66, 193, -2, 3, 1, 1, 10, 11)
    put(WHITE, 789, 66, 193, -2, 15, 2, 1, 2, 9)
    put(TEAL, 789, 66, 193, -4, 0, 3, 3, 2, 8)
    # Latches and loose magazines on the front lip. The case and
    # the two blue support blocks still take the actual interaction.
    for dx in (5, 25):
        put(IRON, 789, 66, 191, dx, 4, -1, 2, 3, 1)
    for dx, z in ((3, 3), (8, 4), (23, 2)):
        put(DARK, 789, 66, 191, dx, 9, z + 1, 3, 2, 6)
        put(IRON, 789, 66, 191, dx, 9, z, 3, 2, 1)
    put("yuushya:fluorescent_lamp", 789, 67, 190)
    # Posters around the two landings and outside the lower security lobby.
    # All four are clear of the two return flights and their walkable headroom.
    put = at("security")
    for x in (772, 777):
        put(INK, x, 66, 194, 0, -7, -1, 16, 31, 1)
        put("red_terracotta", x, 66, 194, 1, -6, -2, 14, 29, 1)
        put(WHITE, x, 66, 194, 3, 15, -3, 9, 3, 1)
    for x, mat in ((772, "blue_terracotta"), (774, "red_terracotta")):
        put(INK, x, 66, 203, 3, -3, 16, 26, 31, 1)
        put(mat, x, 66, 203, 5, -1, 17, 22, 27, 1)
        put(WHITE, x, 66, 203, 8, 17, 18, 16, 5, 1)
    # Blue bottles at the reader and a row of call buttons beside the lifts.
    put = at("d3")
    for x, z, dx, dz in ((640, 366, 3, 5), (640, 366, 11, 9), (641, 366, 3, 3),
                          (641, 368, 5, 7), (645, 363, 5, 5)):
        put("blue_stained_glass", x, 66, z, dx, 0, dz, 5, 8, 5)
        put("blue_terracotta", x, 66, z, dx + 1, 8, dz + 1, 3, 2, 3)
    put(TEAL, 641, 66, 362, 3, 3, 16, 10, 12, 1)
    put(RED, 641, 66, 362, 4, 9, 17, 8, 5, 1)
    put(IRON, 641, 66, 362, 5, 6, 17, 6, 1, 1)
    for x, z in ((632, 357), (635, 358)):
        for i in (-1, 0):
            put("create:weathered_iron_block", x + i, 65, z, 0, 0, -1, 16, 47, 1)
    put("yuushya:fluorescent_lamp", 632, 67, 354, facing="east")
    for x, z in ((633, 357), (636, 358)):
        put(IRON, x, 66, z, 4, -2, -1, 7, 14, 1)
        put(RED, x, 66, z, 6, 6, -2, 3, 3, 1)
        put(TEAL, x, 66, z, 6, 2, -2, 3, 3, 1)
    for i in range(5):
        put("smooth_quartz", 634, 66, 353, i * 9 + 2, 7, 16, 7, 12, 1)
    # The glass exit leaves rest against the sides, behind the turnstiles.
    put = at("second")
    # Metal stepladder against the lift, with spread feet and a blue cap.
    for x in (2, 12):
        for z, y in ((1, 0), (3, 11), (5, 21), (11, 0), (9, 11), (7, 21)):
            put(IRON, 632, 65, 356, x, y, z, 2, 10 if y == 11 else 11, 2)
    for n in range(5):
        put(IRON, 632, 65, 356, 4, 6 * n + 4, n + 1, 8, 1, 2)
    put("blue_concrete", 632, 66, 356, 1, 15, 4, 14, 2, 7)
    put(WHITE, 622, 66, 364, 0, 0, -1, 14, 13, 1)
    put(TEAL, 622, 66, 364, 2, 4, -2, 10, 3, 1)
    put("yuushya:large_water_bottle", 632, 67, 353, -1, -1, -1, 18, 16, 18)
    # Outside handles on the glass doors.
    for z in (357, 359, 362, 364):
        put(IRON, 621, 65, z, -1, 0, 6, 2, 64, 3)
    put(IRON, 621, 67, 359, -2, 3, 6, 1, 3, 51)
    for z in (359, 362):
        put(IRON, 622, 65, z, 16, 0, 6, 2, 38, 2)
        put(TEAL, 622, 66, z, 18, 0, 5, 2, 8, 4)
    for z in (358, 363):
        put("create:industrial_iron_window", 621, 65, z, -1, 16, 0, 1, 31, 16)
    _freight(at)
    _vehicle_trim(at)
    _pump_front(at)
    # Pump switch, its wiring and the hanging hoist above the lip of the pool.
    put = at("drain")
    put(IRON, 268, 66, 151, 2, 2, 16, 12, 12, 1)
    put(INK, 268, 66, 151, 3, 8, 17, 10, 5, 1)
    put("lime_concrete", 268, 66, 151, 4, 9, 18, 4, 2, 1)
    put(RED, 268, 66, 151, 5, 3, 17, 5, 4, 2)
    for x in (269, 270):
        put(INK, x, 67, 150, 4, -4, 7, 1, 39, 1)
    put(INK, 269, 69, 150, 4, 3, 7, 17, 1, 1)
    put("yellow_terracotta", 266, 68, 154, 3, -7, 6, 9, 7, 5)
    for dx in (4, 10):
        put(DARK, 266, 68, 154, dx, 0, 8, 1, 32, 1)
    put(INK, 266, 67, 154, 6, 1, 8, 2, 8, 2)
    put(INK, 266, 67, 154, 6, -1, 8, 7, 2, 2)
    put(INK, 266, 67, 154, 11, 1, 8, 2, 3, 2)
    # The cart faces the return stair. The paper lies at the front
    # edge of the tray, separate from the handled case at the back.
    for h in (5, 11):
        put(IRON, 270, 65, 150, 1, h, 16, 14, 1, 1)
    put("smooth_stone", 270, 66, 150, 7, 1, 0, 8, 6, 5)
    put(DARK, 270, 66, 150, 9, 7, 2, 4, 1, 1)
    # The safe has a solid target under its face. Only the campaign
    # hides this vignette until the water is out.
    put = at("pier_key")
    put(DARK, 252, 63, 187, 1, 0, -1, 17, 22, 18)
    put(IRON, 252, 63, 187, 18, 4, 1, 1, 16, 14)
    put(INK, 252, 63, 187, 19, 10, 3, 1, 4, 4)
    put("yuushya:safe", 252, 63, 187, 1, 0, -1, 17, 22, 18, facing="west", replaces=3)
    put("yuushya:classroom_chair", 253, 63, 188, 4, 0, 3, 13, 13, 13, facing="south")
    # Keep the junction box on the back wall above the chair.
    put("yuushya:power_house", 253, 64, 188, 0, 0, 11, 16, 16, 5, facing="south")
    # Two conduits and the knee-height dark strip wrap the back wall.
    for y, h in ((2, 6), (26, 2), (30, 2)):
        put(DARK, 252, 63, 186, 0, y, 0, 1, h, 48)
        put(DARK, 252, 63, 189, 1, y, -1, 15, h, 1)
    put(IRON, 252, 64, 186, 1, 2, 4, 1, 26, 1)
    put(IRON, 252, 64, 186, 1, 2, 8, 1, 26, 1)
    put("gray_wool", 253, 63, 186, 2, 0, 1, 10, 1, 13)
    # The lift cab and recessed hubs face the approach from the tracks.
    put = at("fork")
    for x, z in ((262, 419), (268, 422)):
        put(INK, x, 65, z, -2, 0, -2, 20, 23, 3)
        put(DARK, x, 65, z, 1, 3, -3, 14, 16, 2)
        put(IRON, x, 65, z, 5, 8, -4, 6, 6, 2)
    for dx in (0, 15, 30):
        put(INK, 264, 67, 421, dx, 0, -1, 2, 32, 1)
    put(INK, 264, 67, 421, 0, 1, -2, 32, 3, 1)
    put(WHITE, 264, 69, 421, 4, 3, -2, 6, 4, 2)
    put(WHITE, 264, 69, 421, 23, 3, -2, 6, 4, 2)
    # Ribbed container, steel inspection booth and floodlights.
    put = at("evac")
    for i in range(14):
        put("cyan_terracotta", 74, 65, 538, 16, 2, 10 + i * 12, 2, 44, 3)
    for dx in (1, 7, 13):
        for x in (73, 74, 75, 77, 79):
            put("smooth_stone", x, 65, 552, dx, 0, 16, 1, 46, 1)
    put(INK, 76, 67, 552, -1, 5, 16, 18, 6, 3)
    put(WHITE, 76, 67, 552, 1, 6, 19, 14, 4, 1)
    put(TEAL, 77, 66, 552, 14, 0, 16, 3, 16, 2)
    # Folding table, CRT and thermos sit square to the side window. Keep
    # the folded bed and cabinet entirely outside the three walking lanes.
    put("oak_planks", 74, 65, 550, 0, 12, 0, 21, 2, 9)
    for i in (1, 14):
        put(IRON, 74, 65, 550, i, 8, 1, 1, 4, 7)
    put(DARK, 74, 65, 550, 1, 14, 0, 10, 9, 6)
    put(INK, 74, 65, 550, 2, 15, 6, 8, 6, 1)
    put("yuushya:checkout_computer", 74, 65, 550, -1, 14, -1, 12, 12, 11, facing="south", replaces=2)
    put("yuushya:paper_cup", 74, 65, 550, 9, 14, 0, 10, 10, 10, facing="north")
    put("green_terracotta", 74, 65, 550, 16, 14, 2, 3, 9, 3)
    put(WHITE, 74, 65, 550, 11, 14, 5, 5, 1, 4)
    put(TEAK, 74, 65, 550, 1, 8, 9, 9, 1, 6)
    put(TEAK, 74, 65, 550, 1, 8, 15, 9, 9, 1)
    put("green_terracotta", 74, 65, 551, 1, 8, 1, 14, 3, 14)
    put(WHITE, 74, 65, 551, 1, 11, 10, 14, 2, 5)
    put("light_gray_concrete", 78, 65, 551, -1, 1, 1, 1, 29, 14)
    put(INK, 78, 65, 551, -2, 13, 3, 1, 4, 1)
    for h in (23, 25, 27):
        put(DARK, 78, 65, 551, -2, h, 4, 1, 1, 8)
    put(TEAL, 78, 65, 550, 1, 8, 0, 14, 3, 6)
    # Life ring on the bridge, red sheer stripe, nav lights and the
    # rail above the upper row of cabin windows, away from the green square.
    put = at("exit")
    for dx, dy, w, h in ((3, 0, 10, 3), (3, 13, 10, 3), (0, 3, 3, 10), (13, 3, 3, 10)):
        put("orange_concrete", 321, 67, 677, dx, dy, -3, w, h, 3)
    for dx in (2, 12):
        for dy in (2, 12):
            put(WHITE, 321, 67, 677, dx, dy, -4, 2, 2, 3)
    for x in range(321, 327):
        put(IRON, x, 70, 677, -1, 8, 1, 1, 9, 1)
    put(IRON, 321, 70, 677, -1, 17, 1, 81, 1, 1)
    put("create:metal_girder", 321, 68, 677, -2, 0, 1, 4, 34, 4)
    put("create:metal_girder", 326, 68, 677, -2, 0, 1, 4, 34, 4)
    put("red_terracotta", 321, 66, 677, 0, 0, -1, 80, 3, 1)
    for x, mat in ((321, RED), (325, "green_concrete")):
        put(INK, x, 69, 677, 5, 6, -3, 6, 5, 3)
        put(mat, x, 69, 677, 6, 7, -4, 4, 3, 1)
    return scenes


def _vehicle_trim(at):
    # The opaque tire core and chassis stay in the map. A shallow rim
    # sits against the road-facing side, never on the search surface.
    def wheels(put, tires):
        for x, z, side in tires:
            if side == "north":
                cap, wheel = (4, 4, -2, 8, 8, 2), (1, 0, -6, 14, 13, 6)
            elif side == "east":
                cap, wheel = (16, 4, 4, 2, 8, 8), (16, 0, 1, 6, 13, 14)
            else:
                assert side == "west"
                cap, wheel = (-2, 4, 4, 2, 8, 8), (-6, 0, 1, 6, 13, 14)
            put("polished_andesite", x, 65, z, *cap)
            # The hub of this model is on local +Z.
            facing = {"north": "south", "east": "west", "west": "east"}[side]
            put("yuushya:truck_wheel", x, 65, z, *wheel, facing=facing, replaces=1)

    put = at("sz1")
    wheels(put, ((496, 191, "north"), (500, 191, "north")))
    # Tractor step, striped sill and cab pillar. The shoulder stays clear
    # of the deck edge at Z=189 and the approach on its near side.
    put(DARK, 499, 66, 191, 0, 0, -2, 48, 3, 2)
    put(IRON, 499, 66, 191, 0, 13, -1, 48, 3, 1)
    put(WHITE, 499, 67, 191, 0, 0, -1, 3, 16, 1)
    put(WHITE, 501, 67, 191, 13, 0, -1, 3, 16, 1)
    put(INK, 500, 66, 191, 4, 10, -1, 6, 1, 1)
    put("yellow_terracotta", 497, 65, 191, 2, 7, -2, 27, 8, 2)
    for dx in (6, 14, 22):
        put(INK, 497, 65, 191, dx, 7, -3, 3, 8, 1)
    put("yellow_terracotta", 496, 67, 191, 0, 0, -1, 45, 8, 1)

    put = at("ep5")
    wheels(put, (
        (615, 342, "west"), (616, 342, "east"), (612, 345, "west"), (613, 345, "east"),
        (605, 341, "west"), (607, 341, "east"), (602, 344, "west"), (604, 344, "east"),
        (597, 337, "west"), (598, 337, "east"), (597, 339, "west"), (598, 339, "east"),
    ))
    # White dropsides and a matching cab sill on both approaches.
    for z, left in enumerate((615, 614, 613, 612, 612), 342):
        for dx in (-1, 32):
            put(WHITE, left, 66, z, dx, 0, 0, 1, 5 if z < 344 else 2, 16)
            if z >= 344:
                put(WHITE, left, 66, z, dx, 8, 0, 1, 2, 16)
    put(WHITE, 615, 66, 342, 0, 0, -1, 32, 5, 1)
    # The PAZ's waist stripe follows the diagonal window line.
    for z, left in enumerate((606, 605, 604, 603, 602, 602), 340):
        for dx in (-1, 48):
            put("red_terracotta", left, 66, z, dx, 11, 0, 1, 2, 16)
    for z, dz, x in ((340, -1, 606), (345, 16, 602)):
        put("red_terracotta", x, 66, z, 0, 11, dz, 48, 2, 1)
    # Mast rails, carriage and lift cylinders in front of the glazed cab.
    for x, dx in ((597, 1), (598, 12)):
        put(DARK, x, 66, 339, dx, 0, 11, 3, 40, 3)
        put(IRON, x, 66, 339, 6, 0, 12, 2, 34, 2)
    put(INK, 597, 66, 339, 1, 8, 14, 30, 3, 2)


def _freight(at):
    # The handrail under the bed is kept clear of the pickup hitbox.
    put = at("sz1")
    put(DARK, 491, 65, 189, 0, 1, -1, 79, 9, 2)
    put("create:weathered_iron_block", 491, 65, 189, 0, 1, -1, 79, 9, 2, replaces=1)
    put(TEAK, 491, 65, 189, 0, 10, -1, 79, 5, 2)
    for x in (492, 495):
        put("yellow_terracotta", x, 65, 189, 0, 5, -2, 10, 2, 1)
    put = at("sz6")
    for i in (6, 22):
        put(DARK, 567, 65, 226, -1, i, -16, 1, 2, 32)
    put("smooth_quartz", 564, 66, 225, 4, 0, 1, 8, 1, 10)
    # The first case rests at pavement level and the second on the
    # netted stand. Both stay open, leaving a clear view of the charge.
    for key in ("sz3", "sz5"):
        put = at(key)
        x, y, z = POINTS[key]
        y += 1
        put(DARK, x, y, z, 1, 0, 1, 14, 1, 14)
        for edge in (1, 14):
            put("green_terracotta", x, y, z, 1, 1, edge, 14, 4, 1)
            put("green_terracotta", x, y, z, edge, 1, 2, 1, 4, 12)
        if key == "sz3":
            put(TEAK, x, y, z, 14, 5, 1, 1, 10, 14)
            put("stripped_oak_wood", x, y, z, 13, 6, 2, 1, 8, 12)
            put(IRON, x, y, z, 0, 3, 6, 1, 2, 4)
        else:
            put(TEAK, x, y, z, 1, 5, 1, 14, 10, 1)
            put("stripped_oak_wood", x, y, z, 2, 6, 2, 12, 8, 1)
            put(IRON, x, y, z, 6, 3, 15, 4, 2, 1)
    # Only the L-shaped desk holds a laptop. The chair faces the
    # screen, tucked under the table beside the pickup, not in the aisle.
    put = at("sz4")
    put("green_terracotta", 549, 66, 214, 0, 0, 0, 64, 1, 16)
    put("green_terracotta", 552, 66, 212, 0, 0, 0, 16, 1, 32)
    for x, z in ((549, 214), (551, 214), (552, 212), (552, 214)):
        for edge in (1, 14):
            put(IRON, x, 65, z, 2 if x != 552 else 13, 0, edge, 1, 8, 1)
    for mat, dx, dy, dz, h, d in (
            ("green_terracotta", 14, 2, 1, 10, 13), (DARK, 13, 3, 2, 8, 11),
            ("gray_concrete", 12, 4, 3, 6, 9), ("lime_terracotta", 11, 5, 4, 1, 1)):
        put(mat, 552, 66, 213, dx, dy, dz, 1, h, d)
    put(TEAL, 552, 66, 213, 3, 1, 1, 12, 1, 13)
    for offset in (5, 7, 9):
        put(INK, 552, 66, 213, offset, 2, 2, 1, 1, 11)
    put("yuushya:laptop", 552, 66, 213, 3, 1, 1, 12, 12, 12, facing="east", replaces=8)
    put(TEAK, 552, 65, 213, -5, 5, 6, 9, 1, 9)
    put(TEAK, 552, 65, 213, -6, 0, 6, 1, 13, 9)
    for edge in (7, 13):
        put(DARK, 552, 65, 213, 2, 0, edge, 1, 5, 1)
    put("yuushya:classroom_chair", 552, 65, 213, -8, 0, 5, 10, 10, 10, facing="west", replaces=4)
    put("smooth_quartz", 550, 66, 214, 6, 1, 2, 8, 1, 6)
    put("smooth_quartz", 552, 66, 212, 8, 1, 1, 6, 2, 9)
    put(RED, 551, 66, 214, 4, 1, 5, 3, 4, 3)
    put(DARK, 552, 66, 212, 5, 1, 8, 1, 9, 1)
    put(WHITE, 552, 66, 212, 3, 10, 6, 5, 2, 5)
    put("yuushya:desk_lamp_1", 552, 66, 212, -1, 1, 5, 10, 10, 10, facing="east", replaces=2)
    put("gray_terracotta", 552, 66, 214, 8, 1, 10, 8, 4, 6)
    put(INK, 552, 66, 214, 14, 5, 14, 1, 6, 1)
    # Field kettle on the short canteen table opposite the workstation.
    put("green_terracotta", 551, 66, 210, 4, 0, 5, 7, 8, 6)
    put(IRON, 551, 66, 210, 5, 8, 6, 5, 1, 4)
    put("yuushya:kettle", 551, 66, 210, 1, 0, 1, 14, 14, 14, facing="north", replaces=2)
    # The small canvas roof has two rear stanchions. Its two guy lines
    # hang at the ends of the table, never across the approach to the case.
    put = at("sz2")
    put("yuushya:desk_lamp_1", 509, 66, 179, 6, 1, 6, 12, 12, 12, facing="north")
    for x in (508, 512):
        put(DARK, x, 65, 179, 7, 0, 0, 2, 46, 2)
        put(TEAL, x, 67, 178, 7, 14, 0, 2, 2, 62)
    put(TEAL, 508, 67, 181, 6, 12, 14, 68, 4, 2)
    put(WHITE, 509, 66, 178, 1, 0, 1, 46, 25, 1)
    put("light_gray_concrete", 509, 66, 178, 1, 25, 1, 46, 2, 1)
    for x in (509, 510):
        put("stripped_birch_wood", x, 66, 179, 1, 1 if x == 509 else 0, 0, 8, 8, 6)
    put(TEAL, 509, 66, 179, 3, 9, 3, 6, 3, 3)
    # Pleats hang from the canvas against the entrance wall.
    put = at("sz3")
    for x in (548, 549):
        put("green_terracotta", x, 65, 210, 1, 1, 16, 13, 45, 1)
    # Two crates high in the narrow lane to the CAT. Model overlays
    # stand just proud of the solid crates and never extend into a doorway.
    put = at("heavy")
    for x in range(505, 510):
        z = 267 + (x - 505) // 3
        for y in range(65, 66 if x == 505 else 67):
            left = x in (505, 508) or x == 506 and y == 66
            right = x in (507, 509)
            # Stagger the upper faces where the rows overlap and
            # above the short stack. Coplanar crate skins flicker.
            joint = int(x in (506, 508))
            bottom = joint if y == 66 else -int(x == 508)
            top = 17 + int(x == 508) if y == 66 else 16 + int(x in (505, 506, 508))
            put("yuushya:crate", x, y, z, -int(left), bottom, -1, 16 + left + right,
                top - bottom, 34)
    for z in (275, 279):
        put("create:metal_girder", 508, 65, z, -1, 0, -1, 4, 72, 4)
    # The striped face is across the approach to the BRDM. Wrap
    # around the end so the barrel can be used from either side.
    put = at("kit")
    put("smooth_quartz", 481, 65, 255, 16, 0, -1, 1, 16, 50)
    for z in (0, 11, 22, 33):
        for row in range(3):
            put(INK, 481, 65, 255, 17, 1 + row * 5, 6 + z - row * 3, 1, 5, 9)
    put("smooth_quartz", 481, 65, 257, 0, 0, 16, 16, 16, 1)
    for z in (1, 9):
        put(INK, 481, 65, 257, z, 1, 17, 4, 14, 1)
    # Two low, staggered courses on the solid backing. A gap on
    # the short side leaves the armoured windscreen in sight.
    for i in range(3):
        for j in range(3 - i % 2):
            put("packed_mud", 480, 66, 255, 1 + i, 5 * i, j * 15 + 7 * (i % 2), 13, 4, 14)
    for x in (480, 481):
        put("packed_mud", x, 65, 254, 1, 8, 0, 14, 6, 15)
    put(INK, 481, 66, 257, 1, 0, 3, 14, 1, 11)
    put(DARK, 481, 66, 257, 2, 1, 3, 12, 2, 3)
    for dx in (4, 7, 10):
        put(IRON, 481, 66, 257, dx, 1, 6, 1, 1, 6)
    for z in (254, 256):
        put(IRON, 479, 66, z, 14, 4, 5, 3, 3, 5)


def _pump_front(at):
    # Sheet-metal cladding, ridge brace and window mullions. The leaves,
    # fault lamp and the schematic remain exposed on the same block face.
    put = at("drain")
    for x in (258, 260, 262, 263, 264, 265, 267, 271):
        # The lower two blocks at x=267 are both halves of the door.
        # Cover just the lintel, even when the leaves are open.
        y = 67 if x == POINTS["pump_gate"][0] else 65
        height = (68 - y) * 16
        put("light_blue_concrete_powder", x, y, 149, 0, 0, -1, 16, height, 1)
        put("cyan_terracotta", x, y, 149, 0, 0, -2, 1, height, 1)
    for x in (259, 262, 265, 267, 269, 270):
        put(IRON, x, 69, 148, 7, 0, -1, 1, 32 if x in (265, 267) else 16, 1)
    for x in (259, 265):
        put(TEAL, x, 69, 148, 1, -1, -3, 96, 2, 2)
    put("light_gray_concrete", 261, 65, 148, 1, 1, -1, 14, 30, 1)
    put(TEAL, 261, 66, 148, 10, 1, -2, 3, 3, 1)
    put("smooth_quartz", 269, 67, 149, 2, 0, -1, 12, 13, 1)
    for i in (3, 6, 9):
        put(TEAL, 269, 67, 149, 4, i, -2, i, 1, 1)
