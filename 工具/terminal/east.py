"""Playable interiors behind the surveyed port facades and the D3 security turn."""

from facade import paint_sign
from plan import LOCKERS
from kit import barricade, crate, desk, gate, railing, shelf, stripe, truck
from world import (
    AIR,
    BLUE,
    BOX,
    DARK,
    FRAME,
    GLASS,
    GOLD,
    GREEN,
    INK,
    IRON,
    LAMP,
    MIST,
    PALE,
    PAVE,
    RED,
    TEAK,
    TEAL,
    TRIM,
    WHITE,
    WOOD,
    slab,
    stair,
)


def panel_van(b, x, z):
    """Van with a windscreen, a gap between the rear leaves and a low step."""
    b.fill(x, 65, z, x + 2, 67, z + 5, AIR)
    b.fill(x + 1, 65, z, x + 1, 65, z + 5, DARK)
    for i in (x, x + 2):
        for j in (z + 1, z + 4):
            b.put(i, 65, j, "black_wool")
        b.fill(i, 66, z + 2, i, 67, z + 5, "light_gray_concrete")
        b.put(i, 66, z + 1, "gray_stained_glass")
        b.put(i, 66, z + 5, RED)
        b.put(i, 65, z + 5, IRON)
        b.put(i, 65, z, stair("smooth_quartz", "south"))
    b.fill(x, 66, z, x + 2, 66, z, "gray_stained_glass")
    b.put(x + 1, 65, z, FRAME)
    b.fill(x, 67, z, x + 2, 67, z + 1, slab("smooth_quartz"))
    b.fill(x, 67, z + 2, x + 2, 67, z + 5, WHITE)
    b.put(x + 1, 66, z + 2, PALE)
    b.put(x + 1, 66, z + 3, TEAK)
    b.put(x + 1, 66, z + 4, BOX)


def intake(b):
    # The western room of the terminal gatehouse looks onto the van apron.
    b.fill(900, 65, 368, 917, 68, 378, AIR)
    b.fill(900, 64, 368, 917, 64, 378, TRIM)
    b.rim(900, 65, 368, 917, 68, 378, TEAL)
    b.fill(900, 65, 378, 917, 68, 378, WHITE)
    b.fill(900, 69, 368, 917, 69, 378, TRIM)
    for x in range(902, 917, 4):
        for z in (370, 374, 376):
            b.put(x, 69, z, LAMP if x == 906 and z == 374 else "gray_concrete")
    b.fill(900, 66, 369, 900, 67, 372, MIST)
    b.fill(912, 66, 378, 916, 67, 378, MIST)
    # Two full window rows flank the inset western entry. Its centre is
    # Z=371, four metres north of the muster point inside the office.
    b.fill(893, 65, 368, 897, 68, 377, AIR)
    # Pale steel panels with a white sill, five upper lights and two benches.
    b.recolor((898, 65, 348), (943, 77, 385), {"light_blue_terracotta": "clay"})
    b.fill(898, 65, 364, 899, 71, 378, "clay")
    b.fill(898, 65, 364, 898, 65, 378, WHITE)
    b.fill(898, 68, 364, 898, 68, 378, WHITE)
    b.fill(898, 72, 364, 899, 72, 378, WHITE)
    for z in (365, 368, 371, 374, 377):
        b.fill(898, 69, z, 898, 70, z + 1, "light_gray_stained_glass")
        b.fill(899, 69, z, 899, 70, z + 1, "gray_concrete")
    for z in (365, 368, 373, 376):
        b.fill(898, 66, z, 899, 67, z + 1, "gray_stained_glass")
        b.fill(898, 65, z, 898, 65, z + 1, TRIM)
    b.fill(898, 66, 373, 898, 66, 374, "stripped_oak_wood")
    b.fill(900, 66, 373, 900, 67, 377, MIST)
    b.fill(898, 71, 364, 898, 71, 378, WHITE)
    b.fill(897, 65, 365, 897, 65, 366, stair("smooth_quartz", "east"))
    b.fill(897, 65, 376, 897, 65, 377, stair("smooth_quartz", "east"))
    for z in (364, 378):
        b.put(897, 68, z, IRON)
        b.put(897, 69, z, slab("smooth_stone"))
    # Sloping service roofs on the two inspection halls are grey ribbed metal.
    b.recolor((769, 78, 250), (866, 80, 343), {"gray_terracotta": "stone"})
    b.fill(896, 64, 370, 901, 64, 372, PAVE)
    # One checkpoint leaf. The freestanding map is walkable. The campaign
    # installs its timed lock in this frame and journals the green indicator.
    b.fill(898, 65, 371, 900, 67, 371, AIR)
    b.fill(899, 65, 370, 900, 67, 372, AIR)
    b.fill(898, 67, 370, 898, 67, 372, FRAME)
    b.put(898, 67, 371, GREEN)
    b.fill(896, 68, 370, 898, 68, 372, slab("polished_deepslate", top=True))
    for z in (369, 373):
        b.put(897, 65, z, stair("polished_andesite", "east"))
    b.put(910, 64, 375, "chiseled_quartz_block")
    for x in (909, 911):
        b.put(x, 64, 375, LAMP)
    # Metal aid and ration tables, an independent note stand and two rows
    # of seating. The aisle on Z=372 stays clear even with three players.
    b.fill(904, 65, 374, 906, 65, 374, IRON)
    b.put(904, 66, 374, "lantern")
    b.put(908, 65, 374, WOOD)
    b.put(908, 66, 374, "white_carpet")
    b.fill(910, 65, 371, 912, 65, 371, TEAL)
    b.put(911, 66, 371, "lantern")
    # Seven paired benches from the gatehouse. The two by the supplies
    # run across the room, on either side of the aid station. Keep chairs
    # parallel to their wall. Shift the loose pair one block from spawn.
    b.fill(899, 65, 370, 900, 67, 377, AIR)
    b.fill(899, 64, 370, 900, 64, 377, TRIM)
    # Dark painted panels over wood wainscoting. Keep the original
    # glazing and the sign hardware over the single west exit.
    b.fill(899, 65, 369, 915, 65, 369, "stripped_spruce_wood")
    b.fill(899, 66, 369, 915, 68, 369, TEAL)
    b.fill(899, 65, 378, 911, 65, 378, "stripped_spruce_wood")
    b.fill(899, 66, 378, 911, 68, 378, TEAL)
    b.fill(915, 65, 370, 916, 68, 377, TEAL)
    b.fill(915, 65, 370, 915, 65, 377, "stripped_spruce_wood")
    b.fill(899, 65, 370, 900, 67, 370, IRON)
    b.put(899, 68, 370, "red_terracotta")
    b.fill(899, 65, 373, 899, 65, 374, "stripped_spruce_wood")
    b.fill(899, 66, 373, 899, 67, 374, MIST)
    b.put(899, 68, 371, INK)
    for x, z, face in ((899, 376, "west"), (903, 375, "west"), (906, 375, "east")):
        b.fill(x, 65, z, x, 65, z + 1, stair("cherry", face))
    for x, z, face in ((902, 377, "south"), (907, 370, "north"), (909, 370, "north"),
                       (912, 375, "south")):
        b.fill(x, 65, z, x + 1, 65, z, stair("cherry", face))
    b.fill(904, 65, 375, 905, 65, 376, "moss_block")
    b.fill(904, 66, 375, 905, 66, 376, "heavy_weighted_pressure_plate")
    for x, z in ((900, 374), (906, 377), (914, 370)):
        b.put(x, 65, z, "composter")
        b.put(x, 66, z, "oak_leaves[persistent=true]")
        b.put(x, 67, z, "spruce_leaves[persistent=true]")
    b.fill(909, 65, 377, 910, 65, 377, WOOD)
    b.fill(914, 65, 372, 914, 65, 373, WOOD)
    b.put(913, 65, 372, stair("dark_oak", "west"))
    b.put(914, 66, 373, "potted_fern")
    b.fill(915, 66, 372, 915, 66, 373, "black_stained_glass")
    b.fill(908, 66, 369, 910, 67, 369, "stripped_oak_wood")
    b.put(909, 67, 369, WHITE)
    b.fill(912, 67, 369, 914, 67, 369, INK)
    b.fill(902, 66, 369, 905, 67, 369, GLASS)
    desk(b, 902, 370)
    b.sample("SPAWN", 910, 375)
    # Preserve the narrow zigzag into the inspection yard.
    b.fill(893, 65, 368, 895, 67, 377, AIR)
    b.fill(877, 65, 366, 894, 67, 368, AIR)
    b.fill(888, 65, 362, 891, 67, 369, AIR)
    b.fill(873, 65, 349, 875, 67, 369, AIR)
    b.fill(850, 65, 347, 875, 67, 349, AIR)
    stripe(b, 895, 370, 895, 372)
    # The first two white vans stand either side of the body and the short wall.
    b.fill(806, 65, 297, 819, 67, 306, AIR)
    b.fill(810, 65, 299, 815, 66, 299, PALE)
    panel_van(b, 806, 299)
    panel_van(b, 812, 300)
    b.fill(810, 65, 300, 812, 65, 300, "brown_wool")
    b.put(810, 65, 300, "gray_wool")
    b.put(811, 64, 301, "brown_terracotta")
    b.put(812, 64, 301, "brown_terracotta")
    crate(b, 816, 300, n=2, height=1)
    b.fill(819, 65, 300, 836, 67, 304, AIR)
    b.fill(835, 65, 303, 857, 67, 305, AIR)
    b.fill(846, 65, 299, 853, 67, 304, AIR)
    b.fill(852, 65, 303, 856, 67, 315, AIR)
    b.fill(855, 65, 311, 857, 67, 349, AIR)
    # Parked counterbalance truck facing the roller doors. A narrow
    # aisle remains between its two forks and the body beside the vans.
    b.fill(819, 65, 303, 823, 67, 307, AIR)
    b.fill(819, 64, 303, 823, 64, 307, PAVE)
    for x in (822, 823):
        b.put(x, 65, 303, "black_wool")
        b.put(x, 65, 304, RED)
        b.put(x, 65, 305, "black_wool")
        b.put(x, 66, 303, RED)
        b.put(x, 66, 304, "gray_stained_glass")
        b.put(x, 67, 304, slab("polished_blackstone"))
        b.fill(x, 66, 305, x, 67, 305, INK)
        b.put(x, 65, 306, slab("polished_blackstone"))
    b.put(824, 65, 304, RED)
    b.put(824, 66, 304, stair("polished_blackstone", "east"))
    b.fill(815, 66, 308, 819, 70, 308, TRIM)
    b.fill(815, 71, 308, 819, 71, 308, "lapis_block")
    for x in (814, 820):
        b.fill(x, 65, 308, x, 71, 308, "lapis_block")
    for x in (816, 818):
        b.put(x, 67, 308, "gray_stained_glass")
    b.fill(869, 65, 344, 873, 67, 348, AIR)
    # The gap between vans leads past the concrete screen. The sliding
    # metal gate at the west end of the alley is only partly withdrawn.
    b.fill(803, 65, 297, 818, 67, 298, AIR)
    b.fill(776, 65, 287, 782, 68, 291, AIR)
    b.fill(776, 64, 287, 782, 64, 291, PAVE)
    gate(b, 778, 289, "west", 3, 4, trim=TEAL)
    b.fill(778, 69, 284, 778, 69, 295, FRAME)
    b.lattice(778, 65, 292, 778, 68, 295)
    b.put(778, 68, 292, GOLD)
    # Paired roller shutters and a narrow pedestrian door facing the lane.
    b.fill(788, 65, 278, 795, 69, 278, IRON)
    b.fill(788, 70, 278, 795, 70, 278, TEAL)
    b.fill(788, 65, 277, 790, 68, 280, AIR)
    gate(b, 789, 278, "south", 3, 4, trim=BLUE)
    b.fill(782, 65, 299, 784, 67, 304, AIR)
    gate(b, 783, 301, "north", 3, 3, trim=TEAL)
    for x, z in ((797, 271), (801, 318)):
        shelf(b, x, z, 9, tall=4)
        crate(b, x + 12, z + 2, n=3, height=3)
    barricade(b, 864, 350, 5)
    b.sample("CHECKPOINT", 816, 303)
    # The loading shed is usable as a route back to the road from the substation.
    b.fill(826, 65, 361, 830, 69, 364, AIR)
    b.fill(847, 65, 380, 851, 69, 385, AIR)
    gate(b, 828, 362, "north", 5, 5)
    gate(b, 849, 382, "south", 5, 5)
    for x in (821, 835, 844):
        shelf(b, x, 367, 7, tall=5)
        crate(b, x + 4, 375, n=3, height=3)
    truck(b, 853, 372, cab=WHITE, flat=True)
    b.sample("CUSTOMS", 840, 373)


def armory(b):
    # Thin white spandrels alternate with the four dark office window bands.
    # Use the nearest face of the slanted wall. Leave the roof and rear stair alone.
    for z in range(246, 287):
        facade = round(753 - (z - 247) * 0.268)
        for y in range(70, 82):
            for x in range(facade + 1, facade - 2, -1):
                if b.at(x, y, z) in (AIR, LAMP, "ochre_froglight"):
                    continue
                wall = WHITE if y % 3 == 0 else INK if z % 5 in (0, 2) else "gray_stained_glass"
                b.put(x, y, z, wall)
                break
    # Work in half-open rows through the measured 15-degree wall lines.
    # A and C are on the same public side. Only B cuts the cross-wall.
    b.fill(750, 65, 258, 763, 68, 274, AIR)
    b.fill(750, 64, 258, 763, 64, 274, PAVE)
    for z in range(258, 275):
        left = 753 if z < 261 or z >= 272 else 752 if z < 264 else 751 if z < 267 else 750
        right = 762 if z < 263 else 761 if z < 268 else 760
        if z == 258:
            right = 757
        if z == 259:
            right = 761
        b.fill(left, 64, z, right, 64, z, "polished_granite")
        b.fill(left, 69, z, right, 69, z, TRIM)
        for x in (left, right):
            b.fill(x, 65, z, x, 68, z, WHITE)
            b.fill(x, 65, z, x, 66, z, "waxed_weathered_copper")
    b.fill(753, 65, 258, 757, 68, 258, WHITE)
    b.fill(757, 65, 259, 761, 68, 259, WHITE)
    b.fill(754, 65, 265, 760, 68, 265, WHITE)
    b.fill(754, 65, 266, 754, 68, 269, PALE)
    # Fill the diagonal reveals too. Otherwise a diagonal jump may clip
    # into the safe room beside a window or around the corridor corner.
    for x, z in ((753, 270), (761, 268)):
        b.fill(x, 65, z, x, 68, z, WHITE)
    b.fill(750, 65, 271, 752, 68, 271, WHITE)
    for x, z, u, w in ((753, 258, 757, 258), (757, 259, 761, 259),
                       (754, 265, 760, 265), (754, 266, 754, 269), (753, 270, 753, 273),
                       (753, 274, 760, 274), (750, 271, 752, 271)):
        b.fill(x, 65, z, u, 66, w, "waxed_weathered_copper")
        b.fill(x, 67, z, u, 68, w, WHITE)
    for x, z in ((757, 262), (753, 265), (754, 261), (756, 271)):
        b.put(x, 69, z, TEAL)
    b.fill(761, 66, 263, 761, 67, 264, MIST)
    b.fill(760, 66, 267, 760, 67, 268, MIST)
    b.fill(760, 65, 266, 760, 68, 266, PALE)
    b.fill(759, 65, 266, 759, 67, 266, IRON)
    b.put(758, 65, 266, "stripped_spruce_wood")
    # Water bottles sit on a low cabinet beside the window desk.
    # A second full-height box here would hide the desk from B.
    b.put(758, 66, 266, AIR)
    b.fill(756, 66, 274, 757, 67, 274, MIST)
    # The broad administration steps run ACROSS the door on the
    # right as you go in. Keep the three-wide approach to A on grade.
    # The landing rises westward to the adjacent office, with a return
    # step down to its threshold at 752/252.
    b.fill(754, 65, 254, 761, 68, 257, AIR)
    b.fill(758, 65, 258, 762, 68, 258, AIR)
    b.fill(754, 64, 255, 761, 64, 258, DARK)
    b.fill(754, 65, 245, 756, 67, 257, AIR)
    b.fill(754, 64, 245, 756, 64, 257, PAVE)
    b.fill(754, 65, 254, 755, 65, 257, "smooth_stone")
    b.fill(756, 65, 245, 756, 65, 257, stair("polished_andesite", "west"))
    b.fill(754, 66, 257, 754, 67, 257, FRAME)
    b.fill(753, 65, 257, 753, 66, 257, TEAL)
    b.fill(757, 65, 259, 761, 66, 259, PALE)
    b.fill(754, 65, 258, 757, 66, 258, PALE)
    b.fill(754, 67, 258, 757, 68, 258, WHITE)
    b.fill(758, 65, 259, 758, 66, 259, AIR)
    b.put(758, 67, 259, FRAME)
    b.put(760, 66, 259, "oak_planks")
    b.put(760, 65, 258, "cauldron")
    b.put(761, 65, 258, stair("spruce", "south"))
    b.put(758, 64, 259, DARK)
    b.fill(757, 64, 260, 759, 64, 261, "gray_concrete")
    # Folding table, briefing board, hanging coats, switch box and crates.
    b.fill(754, 65, 260, 756, 65, 260, WOOD)
    b.put(755, 66, 260, "white_carpet")
    b.put(756, 66, 260, "lantern")
    b.put(756, 65, 261, stair("polished_blackstone", "south"))
    b.fill(760, 65, 260, 760, 66, 260, "brown_wool")
    b.put(759, 67, 259, WHITE)
    b.fill(759, 65, 263, 760, 65, 264, "green_terracotta")
    b.put(760, 66, 264, BOX)
    b.put(759, 66, 264, BOX)
    b.fill(755, 65, 264, 757, 65, 264, "blue_terracotta")
    b.fill(755, 66, 264, 757, 66, 264, "heavy_weighted_pressure_plate")
    b.put(753, 65, 261, "moss_block")
    b.put(753, 66, 261, "green_terracotta")
    b.put(753, 65, 262, stair("dark_oak", "north"))
    # The three seats share B's wall. Keep the two parallel walking
    # lanes to C and the extinguisher on the opposite side.
    b.fill(753, 65, 267, 753, 65, 269, stair("cherry", "east"))
    b.fill(751, 64, 269, 752, 64, 270, "gray_concrete")
    b.put(751, 65, 270, RED)
    b.put(751, 66, 270, "lightning_rod[facing=up]")
    # The green exit is outside the lockers. No connection to the
    # adjacent office (DoorLinks 31/32) is created by taking equipment.
    b.fill(752, 65, 271, 752, 66, 271, AIR)
    b.put(752, 67, 271, GREEN)
    b.fill(748, 65, 272, 752, 68, 277, AIR)
    b.fill(748, 64, 272, 752, 64, 277, DARK)
    b.fill(749, 65, 275, 757, 67, 277, AIR)
    b.fill(749, 65, 271, 751, 66, 271, PALE)
    b.put(750, 66, 271, "oak_planks")
    b.put(754, 65, 275, stair("spruce", "north"))
    # The rehearsal has an iron lock. The campaign places its hinged
    # wooden leaf here; there is no second opening behind the cabinets.
    b.put(754, 67, 266, TEAK)
    b.door(754, 65, 266, "east")
    # Near desk with the port note and a light by the case on the other
    # side. Leave a view through the narrow gaps between the camo panels.
    b.fill(755, 65, 268, 756, 65, 268, "oak_planks")
    b.put(755, 66, 268, "white_carpet")
    b.put(756, 66, 268, AIR)
    # The case has its own desk facing the window. Do not let a locker
    # or its interaction cell double as either of the two desks.
    b.put(759, 65, 267, "oak_planks")
    b.put(759, 66, 267, "white_carpet")
    # The clickable case is a slim display on top of the desk. Keep its
    # barrel in the desk base, so it doesn't obscure the blind and files.
    b.put(759, 65, 268, BOX)
    b.fill(754, 64, 269, 759, 64, 273, "gray_concrete")
    b.fill(755, 64, 266, 757, 64, 267, "red_terracotta")
    b.fill(755, 68, 269, 759, 68, 269, "chain[axis=x]")
    for x, z, _, _ in LOCKERS:
        b.fill(x, 65, z, x, 66, z, IRON)
        if (x, z) != (754, 269):
            b.put(x, 67, z, slab("smooth_stone"))
    b.recolor((750, 65, 258), (763, 66, 274), {"waxed_weathered_copper": "green_terracotta"})
    # Continue the window into its frame. The rear grille, front counter
    # and two banks are deliberately separate from the desk next to B.
    b.fill(753, 67, 271, 753, 68, 272, MIST)
    b.put(756, 69, 262, LAMP)
    b.put(757, 69, 268, LAMP)
    b.fill(763, 65, 264, 767, 68, 267, AIR)
    b.fill(763, 64, 264, 767, 64, 267, PAVE)
    b.fill(766, 65, 265, 770, 67, 267, AIR)
    # The seated RUAF search point leans against the short wall just
    # east of A. Keep the pavement clear up to the vest and under its feet.
    b.fill(764, 65, 260, 765, 67, 261, AIR)
    b.fill(764, 64, 260, 765, 64, 261, PAVE)
    b.fill(764, 65, 262, 765, 67, 262, PALE)
    b.fill(764, 68, 262, 765, 68, 262, slab("smooth_stone"))
    # Hedge, opened mesh leaves and the raised orange arm at the road.
    b.fill(763, 65, 259, 763, 65, 263, "oak_leaves[persistent=true]")
    b.fill(769, 65, 263, 769, 66, 263, "orange_terracotta")
    b.fill(770, 66, 263, 773, 66, 263, "orange_terracotta")
    b.put(772, 66, 263, WHITE)
    b.fill(778, 65, 264, 778, 70, 264, "orange_terracotta")
    b.put(778, 69, 264, WHITE)
    for x, z in ((771, 265), (777, 267)):
        b.lattice(x, 65, z, x, 67, z + 2)
        b.fill(x, 65, z, x, 67, z, TEAL)
        b.fill(x, 68, z, x, 68, z + 2, TEAL)
    old_office(b)
    b.sample("ARMORY", 755, 263)
    b.sample("ARMORY-unlock", 753, 266)
    b.sample("ARMORY-exit", 752, 270)


def old_office(b):
    # Keep the north block closed. The original metal leaves are at
    # 752/252 and 734/257, not at the far end of the empty 724/248 room.
    for x in range(724, 736):
        z = 249 + round((x - 724) * .268)
        b.fill(x, 65, z, x, 68, z, PALE)
        b.put(x, 68, z, TRIM)
    b.fill(735, 65, 249, 738, 68, 252, PALE)
    b.fill(739, 65, 248, 746, 68, 248, WHITE)
    b.fill(739, 66, 248, 744, 67, 248, MIST)
    # Follow the two bends through the original ground floor lobby.
    for x, z, u, w in ((747, 250, 754, 253), (739, 249, 748, 251),
                       (739, 252, 741, 254), (735, 253, 740, 255), (731, 256, 738, 258)):
        b.fill(x, 65, z, u, 68, w, AIR)
        b.fill(x, 64, z, u, 64, w, TRIM if x != 731 else PAVE)
        if x != 731:
            b.fill(x, 68, z, u, 68, w, WHITE)
    b.fill(742, 65, 252, 746, 68, 252, PALE)
    b.fill(742, 66, 252, 745, 67, 252, GLASS)
    b.fill(734, 65, 252, 734, 68, 255, PALE)
    b.fill(735, 65, 252, 738, 68, 252, WHITE)
    b.fill(735, 65, 259, 739, 68, 259, TEAL)
    b.fill(739, 65, 256, 739, 68, 258, PALE)
    b.fill(740, 65, 249, 743, 65, 249, stair("spruce", "north"))
    b.fill(751, 65, 246, 752, 68, 250, MIST)
    b.fill(748, 65, 254, 752, 68, 254, FRAME)
    b.fill(753, 65, 244, 755, 67, 252, AIR)
    gate(b, 752, 252, "east", 2, 3, trim=TEAL)
    b.fill(754, 65, 245, 755, 65, 253, "smooth_stone")
    b.fill(753, 68, 245, 757, 68, 257, AIR)
    b.fill(753, 69, 245, 757, 69, 257, WHITE)
    b.fill(757, 69, 245, 757, 69, 257, "red_terracotta")
    for z in (245, 257):
        b.fill(754, 66, z, 754, 68, z, FRAME)
    for z in (249, 254):
        b.put(755, 69, z, TRIM)
    b.fill(753, 65, 251, 753, 65, 252, stair("polished_andesite", "east"))
    gate(b, 734, 257, "west", 2, 3, trim=TEAL)
    for x, z in ((741, 250), (736, 255), (750, 252)):
        b.put(x, 68, z, LAMP)
    # The gate opens onto a car and the return of a hedge. Keep the
    # lane between them. No extra white screen across the courtyard.
    b.fill(728, 65, 255, 731, 67, 258, AIR)
    b.fill(728, 64, 255, 731, 64, 258, PAVE)
    # The west approach has one shallow riser and a rail on both
    # sides. The return step keeps the rear metal threshold on grade.
    b.fill(731, 65, 256, 731, 65, 257, stair("polished_andesite", "east"))
    b.fill(732, 65, 256, 732, 65, 257, TRIM)
    b.fill(733, 65, 256, 733, 65, 257, stair("polished_andesite", "west"))
    for z in (255, 258):
        b.fill(731, 65, z, 733, 65, z, DARK)
        b.lattice(731, 66, z, 733, 66, z)
        b.fill(731, 67, z, 733, 67, z, slab("spruce"))
    b.fill(732, 68, 255, 733, 68, 258, slab("polished_deepslate", top=True))


def admin_road(b):
    # Broken_brick 420/421 flank a breach at 725/231. Rubble is flush,
    # with a short stagger in the hedge behind it. Keep the old pillars.
    b.fill(724, 65, 229, 725, 67, 235, AIR)
    b.fill(724, 64, 229, 725, 64, 235, "packed_mud")
    for x, z in ((724, 230), (725, 231), (724, 232), (723, 231)):
        b.put(x, 64, z, "bricks")
    for x, z in ((723, 230), (726, 231)):
        b.fill(x, 65, z, x, 66, z, "bricks")
        b.put(x, 67, z, slab("brick"))
    b.fill(724, 65, 236, 725, 67, 238, AIR)
    b.fill(724, 64, 236, 725, 64, 238, PAVE)
    # Avoid the tanker, barriers, sandbags, military lorries and both
    # dispatch sheds. On the surveyed road the first truck's right side
    # has a walkable gap next to the field shelter. Do not level the hedge.
    for z in range(290, 331):
        if z < 295:
            x, u = 676, 679
        elif z < 302:
            x, u = 678, 680
        elif z < 305:
            x, u = 674, 679
        elif z < 309:
            x, u = 672, 676
        elif z < 316:
            x = 672 - (z - 309) // 4
            u = x + 2
        else:
            x, u = 670, 673 if z <= 323 else 672
        b.fill(x, 65, z, u, 68, z, AIR)
        b.fill(x, 64, z, u, 64, z, "gray_concrete")
    service_vehicles(b)
    # Keep the second lorry and outer fence legible from D3.
    b.fill(670, 65, 322, 672, 68, 329, AIR)
    b.fill(666, 65, 328, 672, 67, 330, AIR)
    b.fill(666, 64, 328, 672, 64, 330, "gray_concrete")


def service_vehicles(b):
    # Surveyed road vehicles in driving order. The two Urals are parked
    # nose-to-side. The first cab is at Z=315, the second at X=667.
    # The outside mirrors stop short of the three-wide passage.
    for z in range(309, 317):
        edge = 671 - (z - 309) // 4
        for x in (edge - 1, edge):
            b.put(x, 65, z, INK if z in (310, 312, 315) else DARK)
            b.put(x, 66, z, "green_terracotta")
            b.put(x, 67, z, "green_wool" if z < 314 else MIST)
        if z < 314:
            b.put(edge - 1, 68, z, slab("mud_brick"))
        elif z < 316:
            b.fill(edge - 1, 68, z, edge, 68, z, slab("polished_blackstone"))
    b.fill(669, 67, 316, 670, 68, 316, AIR)
    b.put(670, 66, 316, FRAME)
    b.put(669, 66, 316, "cut_sandstone")
    for x in (670, 671):
        b.put(x, 65, 309, "red_terracotta" if x == 670 else DARK)
        b.put(x, 67, 309, "green_terracotta")
    for x in range(662, 670):
        for z in range(324, 327):
            if x == 669 and z == 326:
                continue
            b.put(x, 65, z, INK if x in (663, 665, 668) and z != 325 else DARK)
            b.put(x, 66, z, "green_terracotta")
            b.put(x, 67, z, "green_wool" if x <= 665 else MIST if x <= 667 else AIR)
            b.put(x, 68, z, slab("polished_blackstone") if x in (666, 667) else AIR)
    b.put(669, 66, 324, "cut_sandstone")
    b.put(669, 66, 325, FRAME)
    b.put(669, 65, 325, IRON)
    # The shorter UAZ angles out from the hedge. Keep the footway in
    # front of it and the hedge behind it, including the gap to D3.
    for z in range(335, 339):
        left = 662 if z < 337 else 663
        for x in (left, left + 1):
            b.put(x, 65, z, INK if z in (336, 338) else DARK)
            b.put(x, 66, z, MIST if z == 336 else "green_terracotta")
            b.put(x, 67, z, AIR if z == 335 else slab("mud_brick"))
    b.put(662, 66, 335, FRAME)
    b.put(663, 66, 335, "cut_sandstone")
    # Open the street-side window and clear the remnant behind the tail.
    b.put(664, 66, 336, AIR)
    b.put(663, 66, 339, AIR)


def forecourt(b):
    # Retain the sawtooth outline along the two long south-facing wings.
    b.recolor((721, 65, 154), (834, 87, 216), {"white_terracotta": WHITE})
    b.recolor((721, 77, 154), (834, 88, 216), {"light_gray_terracotta": TRIM, "terracotta": PALE})
    for x in range(756, 792):
        z = round(x * 0.268 - 3.2)
        for y in range(70, 85):
            # There are recessed fins every two metres. The windows behind
            # them have suspended spandrels and a patched central bay.
            if "barrier" in (b.at(x, y, z - 2), b.at(x, y, z - 1)):
                continue
            pane = "cyan_stained_glass"
            if 771 <= x <= 776 and y < 75:
                pane = TRIM if (x + 2 * y) % 5 < 2 else TEAL
            b.put(x, y, z - 2, pane)
            b.put(x, y, z - 1, TEAL if x % 2 else AIR)
            if 771 <= x <= 776 and y in (73, 79) and x % 2 == 0:
                b.put(x, y, z - 2, "gray_stained_glass")
        b.put(x, 85, z - 1, TRIM)

    # Curbside minibus, 8 by 3 metres, facing down the street beside the crossing.
    b.fill(774, 65, 209, 782, 68, 213, AIR)
    for i in range(8):
        x, z = 775 + i, 210 + (i + 1) // 4
        b.fill(x, 65, z, x, 65, z + 2, GOLD)
        b.fill(x, 66, z, x, 66, z + 2, "gray_stained_glass")
        b.put(x, 66, z + 1, INK)
        b.fill(x, 67, z, x, 67, z + 2, GOLD)
        if 0 < i < 7:
            b.fill(x, 68, z, x, 68, z + 2, slab("smooth_quartz"))
        for edge in (z, z + 2):
            if i in (1, 6):
                b.put(x, 65, edge, "black_wool")
            if i in (0, 7):
                b.put(x, 66, edge, GOLD)
            if i == 7:
                b.put(x, 65, edge, RED)
    b.fill(774, 65, 210, 774, 65, 211, GOLD)
    b.fill(774, 66, 209, 774, 66, 211, "gray_stained_glass")
    b.fill(774, 67, 209, 774, 67, 211, GOLD)
    b.put(775, 65, 211, FRAME)
    b.put(775, 66, 211, "gray_stained_glass")


def passenger(b):
    forecourt(b)
    # The central glazed entry faces a striped pedestrian crossing and bus stop.
    for z in range(205, 220, 2):
        for x in range(767, 776):
            if b.at(x, 65, z) == AIR:
                b.put(x, 64, z, WHITE)
    # Two glazed entrances lead through screening to a common ticket lobby.
    for x, z in ((769, 200), (780, 203)):
        b.fill(x - 2, 64, z - 8, x + 2, 64, z + 5, TRIM)
        b.fill(x - 2, 65, z - 9, x + 2, 68, z + 5, AIR)
        gate(b, x, z, "south", 5, 4, trim=TEAL)
        b.fill(x - 4, 69, z, x + 4, 69, z + 2, FRAME)
        for i in (-3, 3):
            b.fill(x + i, 65, z, x + i, 68, z, MIST)
            b.fill(x + i, 65, z + 2, x + i, 68, z + 2, IRON)
    b.fill(765, 65, 188, 791, 68, 191, AIR)
    b.fill(765, 64, 188, 791, 64, 191, "gray_terracotta")
    b.fill(766, 65, 191, 772, 67, 193, AIR)
    b.fill(778, 65, 189, 781, 67, 196, AIR)
    b.fill(769, 65, 199, 769, 69, 202, AIR)
    # Low fascia crossing both entries. The blue glass curtain wall above
    # stays continuous across the broad upper floors.
    for x in range(756, 792):
        z = round(x * 0.268 - 3.2)
        b.fill(x, 69, z - 1, x, 69, z, WHITE)
        if 759 <= x <= 787 and x % 9 != 0:
            b.put(x, 69, z, "red_terracotta")
    # The two kiosks are on one line. The first is on its side with its
    # display facing the concourse, the second stands against the back wall.
    b.fill(785, 65, 187, 790, 67, 195, AIR)
    b.fill(783, 64, 187, 791, 64, 195, "gray_terracotta")
    b.fill(790, 65, 193, 790, 66, 193, "light_blue_concrete")
    b.put(789, 66, 193, GLASS)
    b.put(790, 67, 193, TEAL)
    b.fill(790, 65, 191, 790, 65, 192, "light_blue_concrete")
    b.put(789, 65, 192, INK)
    b.put(789, 65, 191, GLASS)
    b.put(790, 65, 190, AIR)
    # Pharmacy glazing, security mesh, a blue seat and the adjacent poster cases.
    b.fill(786, 65, 188, 789, 67, 188, AIR)
    b.fill(787, 65, 187, 790, 67, 187, WHITE)
    b.fill(787, 66, 187, 790, 66, 187, "lime_stained_glass")
    b.put(789, 67, 187, GREEN)
    b.fill(785, 65, 195, 788, 65, 195, stair("polished_blackstone", "south"))
    for x in (754, 761, 772):
        b.fill(x, 65, 185, x + 4, 65, 185, stair("polished_blackstone", "north"))
        b.fill(x, 65, 186, x + 4, 65, 186, stair("polished_blackstone", "south"))
    b.fill(772, 65, 185, 776, 65, 185, stair("polished_andesite", "south"))
    b.fill(772, 65, 186, 776, 65, 186, stair("polished_andesite", "north"))
    b.fill(750, 65, 186, 765, 67, 189, AIR)
    b.fill(751, 65, 181, 766, 67, 183, AIR)
    for x in (751, 757, 763):
        desk(b, x, 181)
        b.fill(x, 66, 180, x + 3, 67, 180, MIST)
        b.put(x + 1, 66, 180, AIR)
    # Public gallery above the ticket desks. Leave the sawtooth outer walls intact.
    b.fill(766, 65, 181, 780, 68, 184, AIR)
    # The card lies under a gallery. Preserve the double-height void looking
    # across the flower stand to the opposite railing and two upper cash machines.
    b.fill(774, 68, 181, 793, 73, 194, AIR)
    b.fill(774, 74, 181, 793, 74, 194, WHITE)
    # Thin out the glazing on the harbour side so daylight reaches the gallery.
    # The perimeter behind the curtain remains sealed.
    for x in range(777, 794):
        exterior = 179 + (x - 776) // 4
        for z in range(exterior - 4, exterior):
            for y in range(66, 74):
                if b.at(x, y, z) != "barrier":
                    b.put(x, y, z, AIR)
    for z in (182, 187, 192):
        b.fill(774, 74, z, 793, 74, z, "orange_terracotta")
    b.fill(775, 65, 185, 783, 68, 188, AIR)
    b.fill(775, 64, 185, 784, 64, 188, "gray_terracotta")
    # The north curtain wall follows the quay. Keep the original port glazing
    # outside these panels and the dark bands between storeys.
    for x in range(777, 794):
        z = 179 + (x - 776) // 4
        if b.at(x, 69, z) == "barrier":
            continue
        b.fill(x, 65, z, x, 73, z, MIST if x % 4 else WHITE)
        b.put(x, 69, z, WHITE)
        if x % 4 == 1:
            b.fill(x, 70, z, x, 73, z, TEAL)
    b.fill(774, 69, 182, 775, 69, 193, PAVE)
    b.fill(774, 70, 182, 775, 72, 193, AIR)
    b.fill(774, 69, 193, 786, 69, 194, WHITE)
    for z in range(183, 195):
        x = 786 - (z - 186) // 4
        b.fill(x, 69, z, 793, 69, z, WHITE)
        if z < 194:
            b.put(x, 70, z, "gray_stained_glass")
    b.posts(((775, 182), (786, 185), (793, 193)), 65, 68, WHITE)
    b.fill(786, 70, 185, 786, 73, 185, WHITE)
    b.fill(786, 68, 188, 786, 68, 191, slab("smooth_quartz", top=True))
    b.fill(786, 70, 188, 786, 70, 190, INK)
    for x, z in ((788, 184), (787, 186)):
        b.fill(x, 70, z, x, 71, z, BLUE)
        b.put(x - 1, 71, z, GLASS)
        b.put(x - 1, 70, z, INK)
    railing(b, 776, 193, 783, 193, 70)
    railing(b, 775, 185, 775, 192, 70)
    # The gallery now turns back above the vestibule.

    # Shallow shop pavilion at the foot of the gallery. Its flat roof is
    # below the upper sill, leaving a long view over the central atrium.
    b.fill(780, 65, 182, 784, 67, 185, AIR)
    b.fill(780, 64, 182, 784, 64, 185, TRIM)
    b.fill(780, 65, 182, 784, 65, 185, "spruce_planks")
    b.rim(780, 66, 182, 784, 67, 185, MIST)
    b.posts(((780, 182), (780, 185), (784, 182), (784, 185)), 65, 67, WOOD)
    b.fill(780, 68, 182, 784, 68, 185, IRON)
    b.fill(781, 67, 185, 783, 67, 185, "red_terracotta")
    for x, z in ((780, 186), (782, 186), (785, 183)):
        b.put(x, 65, z, "oak_leaves[persistent=true]")
        b.put(x, 66, z, "flowering_azalea_leaves[persistent=true]")
    # Low central fountain, with blue glass in place of flowing water.
    b.put(778, 65, 186, GLASS)
    for x, z in ((777, 186), (779, 186), (778, 185), (778, 187)):
        b.put(x, 65, z, slab("smooth_quartz"))
    # The corridor continues behind the fallen cash machine. Its shutter
    # takes up the right half of the passage, leaving a route on the left.
    b.fill(791, 65, 187, 791, 68, 195, WHITE)
    b.fill(791, 65, 188, 791, 67, 191, AIR)
    b.fill(790, 68, 187, 791, 68, 195, WHITE)
    b.fill(791, 64, 188, 791, 64, 191, "gray_terracotta")
    for x in range(792, 803):
        z = 188 + (x - 791) // 4
        b.fill(x, 64, z + 1, x, 64, z + 3, "gray_terracotta")
        b.fill(x, 65, z, x, 67, z + 4, WHITE)
        b.fill(x, 65, z + 1, x, 67, z + 3, AIR)
        b.fill(x, 68, z, x, 68, z + 4, TRIM)
        if x % 4 == 0:
            b.put(x, 66, z, "blue_terracotta")
            b.put(x, 67, z, "yellow_terracotta")
            b.put(x, 68, z + 2, WHITE)
    b.fill(803, 65, 190, 803, 68, 194, DARK)
    b.fill(793, 65, 191, 793, 67, 192, "polished_deepslate")
    b.fill(792, 65, 191, 792, 67, 191, "iron_bars[north=true,south=true]")
    b.put(791, 67, 192, "light_gray_terracotta")
    b.fill(790, 65, 194, 790, 65, 195, stair("smooth_quartz", "east"))
    b.fill(785, 68, 187, 790, 68, 187, WHITE)
    concourse(b)
    b.sample("MS", 768, 195)
    b.sample("MS-desk", 790, 189)
    b.sample("MS-gallery", 775, 184, 71)


def concourse(b):
    # The two banks are independently aligned with their entrance. Metal
    # detectors are paired: a center post and two jambs, not one wide gate.
    for x, z in ((769, 195), (780, 202)):
        b.fill(x - 2, 64, z - 1, x + 2, 64, z + 1, TRIM)
        b.fill(x - 2, 65, z - 1, x + 2, 68, z + 1, AIR)
        for dx in (-2, 0, 2):
            b.fill(x + dx, 65, z, x + dx, 67, z, IRON)
            b.put(x + dx, 65, z, TEAL)
        for dx in (-1, 1):
            b.put(x + dx, 67, z, GREEN)
            b.put(x + dx, 64, z, DARK)
        b.fill(x - 2, 68, z, x + 2, 68, z, FRAME)
    # Ticket-hall chairs and flower stand. Break up the old straight run
    # under the balcony, with space around both ends for the ATM approach.
    b.fill(776, 65, 189, 778, 65, 189, stair("polished_andesite", "south"))
    b.fill(776, 65, 190, 778, 65, 190, stair("polished_andesite", "north"))
    b.fill(780, 65, 186, 780, 65, 188, stair("polished_andesite", "east"))
    b.fill(781, 65, 186, 781, 65, 188, stair("polished_andesite", "west"))
    b.put(780, 66, 186, AIR)
    # Leave the secure remote storefront at Link 21 separate. Link 20
    # serves the small pharmacy, not a third route into the terminal.
    b.fill(787, 64, 183, 790, 64, 187, TRIM)
    b.fill(787, 65, 183, 790, 67, 186, AIR)
    b.fill(787, 65, 182, 790, 68, 182, WHITE)
    b.fill(787, 66, 182, 790, 67, 182, MIST)
    b.fill(786, 65, 183, 786, 67, 186, PALE)
    b.fill(791, 65, 183, 791, 67, 187, PALE)
    b.fill(787, 65, 186, 790, 67, 186, "lime_stained_glass")
    b.fill(788, 65, 186, 788, 66, 187, AIR)
    b.fill(790, 65, 183, 790, 67, 185, WHITE)
    b.put(790, 66, 184, GREEN)
    b.put(787, 65, 183, BOX)
    # Three-riser center flight, full-width intermediate landing, and
    # independent two-riser returns to the upper gallery on BOTH sides.
    b.fill(771, 65, 196, 778, 73, 200, AIR)
    b.fill(771, 64, 196, 778, 64, 200, TRIM)
    b.fill(771, 74, 193, 778, 74, 200, WHITE)
    b.fill(771, 65, 199, 778, 67, 200, WHITE)
    b.fill(771, 65, 196, 772, 68, 198, WHITE)
    b.fill(771, 65, 195, 771, 67, 195, IRON)
    b.fill(777, 65, 196, 778, 68, 198, WHITE)
    b.fill(771, 69, 193, 778, 69, 196, PAVE)
    b.fill(771, 70, 193, 778, 73, 196, AIR)
    b.fill(773, 69, 196, 776, 69, 196, AIR)
    # Leave the full width of the flight visible from the seats, including
    # the former support at 775/193. Both jambs sit outside those sight lines.
    b.fill(772, 65, 191, 777, 68, 195, AIR)
    b.fill(772, 64, 191, 777, 64, 195, "gray_concrete")
    b.fill(772, 69, 194, 777, 69, 195, WHITE)
    for x in (772, 777):
        b.fill(x, 65, 194, x, 68, 194, WHITE)
        b.fill(x, 66, 195, x, 67, 195, "red_terracotta")
    b.fill(773, 68, 194, 776, 68, 194, slab("smooth_quartz", top=True))
    b.fill(773, 70, 194, 776, 70, 194, "brown_terracotta")
    b.fill(772, 65, 201, 777, 73, 201, WHITE)
    b.fill(772, 68, 201, 777, 72, 201, MIST)
    b.fill(771, 68, 201, 771, 73, 201, WHITE)
    b.fill(778, 68, 201, 778, 73, 201, WHITE)
    b.stairs(773, 64, 196, "south", 3, width=4, material="polished_blackstone")
    for x in (771, 777):
        b.fill(x, 68, 197, x + 1, 73, 200, AIR)
        b.fill(x, 69, 196, x + 1, 73, 196, AIR)
        b.stairs(x, 67, 198, "north", 2, width=2, material="polished_blackstone")
    # Screens between the upper landing and the stairwell. The ends
    # continue directly to Z=194 along the gallery edge.
    railing(b, 773, 195, 776, 195, 70)
    for x in (770, 779):
        b.fill(x, 69, 196, x, 69, 200, TRIM)
        b.lattice(x, 70, 196, x, 70, 200)
    b.put(775, 74, 198, LAMP)
    b.fill(773, 68, 201, 776, 68, 201, WOOD)
    b.fill(773, 70, 201, 776, 70, 201, WOOD)
    # The red and blue ad bays at the west entrance flank the security lane.
    b.fill(772, 65, 203, 775, 68, 203, "white_terracotta")
    b.fill(772, 65, 204, 775, 68, 205, AIR)
    b.fill(772, 65, 203, 775, 65, 203, PAVE)
    b.fill(766, 65, 203, 766, 68, 203, "white_terracotta")
    b.fill(767, 68, 203, 771, 68, 203, "white_terracotta")
    b.fill(767, 64, 202, 771, 64, 207, TRIM)
    b.fill(783, 65, 193, 785, 67, 193, AIR)
    b.fill(784, 64, 192, 785, 64, 194, "gray_terracotta")
    b.fill(789, 65, 193, 790, 66, 193, "light_blue_concrete")
    b.put(790, 67, 193, "light_blue_concrete")
    b.put(789, 65, 191, "light_blue_concrete")
    # A display alone can't be targeted with an empty hand. Give both
    # ends of the search case a physical surface above the fallen ATM.
    b.fill(789, 66, 191, 790, 66, 191, slab("polished_blackstone"))


def administration(b):
    # Blue-grey sheet metal on both wings and the covered passage.
    b.recolor((601, 71, 290), (680, 86, 496), {"light_blue_terracotta": "clay"})
    # Long front with a pair of wings. Only the third entrance crosses customs.
    for n, x, z in ((1, 662, 301), (2, 654, 326), (4, 666, 438), (5, 675, 466)):
        b.fill(x - 1, 65, z - 4, x, 73, z + 4, FRAME)
        b.fill(x, 65, z - 2, x, 68, z + 2, IRON)
        b.fill(x + 1, 69, z - 4, x + 1, 73, z + 4, AIR)
        paint_sign(b, "D" + str(n), x, 69, z + 3, "east", TEAL)
        b.fill(x, 68, z - 3, x, 68, z + 3, TRIM)
    # East vestibule, card reader on the south face and a separate west opening.
    b.fill(639, 65, 363, 658, 68, 366, AIR)
    b.fill(652, 65, 365, 661, 68, 369, AIR)
    b.fill(638, 65, 362, 643, 68, 364, AIR)
    b.fill(647, 65, 362, 647, 67, 362, MIST)
    b.fill(621, 65, 361, 649, 69, 361, FRAME)
    b.fill(622, 66, 361, 636, 67, 361, MIST)
    gate(b, 640, 361, "north", 2, 2, trim=TEAL)
    b.door(639, 65, 361, "north")
    b.door(640, 65, 361, "north", hinge="right")
    b.put(641, 66, 362, RED)
    b.put(641, 65, 362, IRON)
    # The east glazing turns the corner above a recessed two-storey atrium.
    # Keep the inner reader and both controlled leaves on the original seam.
    b.fill(637, 65, 363, 646, 70, 368, AIR)
    b.fill(637, 64, 362, 648, 64, 368, TRIM)
    b.fill(637, 71, 362, 646, 71, 369, PALE)
    b.fill(637, 65, 362, 637, 70, 369, "brown_terracotta")
    b.fill(638, 68, 362, 645, 70, 362, "gray_terracotta")
    b.fill(637, 65, 362, 637, 70, 366, "gray_terracotta")
    b.fill(638, 67, 361, 642, 68, 361, "gray_terracotta")
    b.put(640, 67, 361, LAMP)
    b.fill(638, 65, 369, 644, 70, 369, MIST)
    b.fill(644, 65, 368, 645, 70, 368, MIST)
    b.fill(646, 65, 363, 646, 70, 367, MIST)
    for x, z in ((638, 369), (641, 369), (644, 369), (645, 368), (646, 367), (646, 363)):
        b.fill(x, 65, z, x, 70, z, WHITE)
    b.fill(638, 68, 369, 644, 68, 369, WHITE)
    b.fill(646, 68, 364, 646, 68, 366, slab("smooth_quartz", top=True))
    b.fill(646, 65, 364, 646, 67, 365, AIR)
    for z in (363, 366):
        b.put(647, 65, z, stair("polished_andesite", "west"))
        b.put(648, 65, z, slab("polished_andesite"))
    b.fill(646, 65, 363, 646, 70, 363, "gray_stained_glass")
    b.fill(646, 65, 367, 646, 70, 367, "gray_stained_glass")
    b.fill(646, 69, 365, 646, 70, 365, "white_stained_glass_pane[north=true,south=true]")
    b.fill(647, 65, 363, 650, 70, 367, AIR)
    b.fill(647, 64, 363, 650, 64, 367, PAVE)
    b.fill(647, 65, 367, 649, 65, 367, TRIM)
    # Blue return and strip windows north of the main entrance. The
    # vertical partition still extends to the floor behind the glazing.
    for y in range(65, 74):
        b.fill(647, y, 357, 647, y, 362, "clay")
        b.fill(648, y, 357, 649, y, 362, AIR)
        if y in (66, 67, 70, 71):
            b.fill(647, y, 358, 647, y, 360, "gray_stained_glass")
    b.fill(646, 65, 362, 646, 70, 362, "clay")
    b.fill(648, 65, 362, 649, 65, 362, TRIM)
    # Glazed security booth and the two waist-high lanes alongside.
    b.fill(637, 65, 367, 639, 67, 369, TEAL)
    b.fill(637, 66, 367, 639, 67, 367, MIST)
    b.fill(639, 66, 368, 639, 67, 368, MIST)
    b.fill(637, 68, 367, 639, 68, 369, PALE)
    for z in (366, 368):
        b.fill(640, 65, z, 641, 65, z, TEAL)
        b.put(641, 65, z, "blue_terracotta")
    b.fill(639, 65, 364, 639, 65, 365, TEAL)
    b.put(639, 66, 365, MIST)
    # Coffee machine, row of waiting seats and water cooler against the wall.
    b.fill(642, 65, 362, 642, 66, 362, "brown_terracotta")
    b.put(642, 67, 362, "orange_terracotta")
    b.put(643, 65, 362, "blue_terracotta")
    b.fill(644, 65, 362, 645, 65, 362, stair("polished_andesite", "north"))
    b.put(645, 65, 363, WHITE)
    b.put(645, 66, 363, GLASS)
    b.put(638, 65, 363, WOOD)
    b.put(638, 66, 363, "oak_leaves[persistent=true]")
    b.put(641, 71, 364, LAMP)

    b.fill(622, 65, 348, 646, 68, 360, AIR)
    b.fill(622, 64, 348, 646, 64, 360, TRIM)
    b.fill(622, 65, 347, 646, 68, 347, PALE)
    b.fill(622, 69, 347, 646, 69, 360, TRIM)
    for x in (631, 634, 637, 640):
        b.fill(x, 69, 355, x + 1, 69, 355, IRON)
        b.put(x, 69, 356, "gray_concrete")
    b.fill(630, 65, 348, 630, 68, 360, PALE)
    b.fill(630, 66, 349, 630, 67, 352, MIST)
    gate(b, 630, 355, "west", 3, 3, trim=TEAL)
    # Glazing at the end of the lift corridor, not an exit to the yard.
    b.fill(621, 65, 347, 621, 69, 360, FRAME)
    b.fill(621, 66, 350, 621, 67, 355, MIST)
    b.fill(621, 69, 350, 625, 69, 356, TEAL)
    desk(b, 624, 349)
    for i in (633, 640):
        desk(b, i, 349)
        b.fill(i, 65, 352, i + 2, 65, 352, stair("spruce", "north"))
    b.fill(644, 65, 354, 644, 67, 359, TEAL)
    # Back-to-back service wall and paired closed lift doors. The main aisle
    # wraps around them, between the two slanting faces of the lobby.
    for x in range(631, 644):
        z = 352 + (x - 630) // 4
        b.fill(x, 65, z, x, 68, z, PALE)
        if x in (633, 637, 641):
            b.put(x, 67, z, "gray_concrete")
    b.fill(642, 65, 355, 642, 68, 360, PALE)
    # Recess the lift fronts by one block. Leave three clear rows for
    # the waiting area and the security turn, including beside the cooler.
    b.fill(630, 65, 357, 633, 68, 360, PAVE)
    b.fill(634, 65, 358, 638, 68, 360, PAVE)
    for x, z in ((632, 357), (635, 358)):
        b.fill(x - 1, 65, z, x + 1, 67, z, TEAL)
        b.fill(x - 1, 65, z, x, 67, z, "gray_concrete")
        b.put(x + 1, 66, z, "polished_blackstone")
        b.put(x, 68, z, INK)
    b.fill(628, 65, 351, 628, 68, 354, PALE)
    b.put(628, 67, 354, "light_gray_stained_glass")
    b.fill(632, 65, 353, 632, 66, 353, WHITE)
    b.fill(634, 65, 354, 636, 65, 354, stair("smooth_quartz", "north"))
    b.fill(634, 66, 353, 636, 67, 353, "light_blue_concrete")
    b.fill(635, 66, 353, 636, 66, 353, IRON)
    b.fill(632, 64, 354, 634, 64, 355, "green_terracotta")
    b.put(637, 65, 357, "light_blue_stained_glass")
    b.put(641, 65, 357, WOOD)
    b.put(641, 66, 357, "stripped_spruce_log")
    b.put(641, 65, 356, WOOD)
    # Folding ladder just outside the lift door, not a climbable wall.
    # The two clear rows pass north of it. Cooler behind the benches.
    b.fill(631, 65, 352, 631, 68, 352, PALE)
    b.fill(632, 65, 356, 632, 66, 356, "iron_bars[south=true]")
    b.put(632, 67, 353, "light_blue_stained_glass")
    b.put(635, 65, 354, WOOD)
    b.put(635, 66, 354, "white_carpet")
    exit_hall(b)
    b.sample("D3-reader", 640, 362)
    b.sample("D3", 633, 355)
    b.sample("D3-west", 617, 360)


def exit_hall(b):
    # From the safe room face +Z through the two independent leaves (27/28).
    # The return runs through the turnstiles and THEN turns to the truck court.
    b.fill(621, 64, 358, 630, 64, 367, TRIM)
    b.fill(622, 65, 359, 629, 68, 366, AIR)
    b.fill(621, 69, 358, 630, 69, 367, TRIM)
    b.rim(621, 65, 358, 630, 68, 367, PALE)
    b.fill(622, 66, 367, 628, 67, 367, MIST)
    b.fill(622, 65, 358, 626, 67, 358, "brown_terracotta")
    b.fill(627, 65, 358, 628, 67, 358, TEAK)
    b.door(628, 65, 358, "south", "spruce")
    b.door(627, 65, 358, "south", "spruce", hinge="right")
    b.put(628, 68, 358, GREEN)
    # Glass guard kiosk in the rear hall. The center lane is at Z=362.
    b.fill(624, 65, 364, 626, 67, 366, TEAL)
    b.fill(624, 66, 364, 626, 67, 364, MIST)
    b.fill(626, 66, 365, 626, 67, 366, MIST)
    b.put(625, 66, 365, AIR)
    b.put(625, 67, 365, AIR)
    b.fill(624, 68, 364, 626, 68, 366, WHITE)
    for z in (361, 363):
        b.fill(625, 65, z, 626, 65, z, TEAL)
        b.put(626, 65, z, "green_terracotta")
        b.put(625, 66, z, "heavy_weighted_pressure_plate")
    b.fill(625, 65, 359, 625, 67, 359, "gray_stained_glass")
    b.fill(625, 64, 360, 626, 64, 360, "green_terracotta")
    b.fill(625, 64, 362, 626, 64, 362, "green_terracotta")
    b.put(627, 69, 362, LAMP)
    # Tall vending machine opposite the guard booth.
    b.fill(622, 65, 364, 622, 66, 364, INK)
    b.put(622, 66, 364, "blue_terracotta")
    # DoorLinks 33/34. Two open glass leaves rest against the jambs.
    b.fill(613, 65, 334, 617, 68, 360, AIR)
    b.fill(613, 64, 334, 620, 64, 360, PAVE)
    b.fill(613, 65, 357, 620, 70, 365, AIR)
    b.fill(613, 64, 357, 620, 64, 365, PAVE)
    b.fill(621, 65, 356, 621, 71, 365, "clay")
    b.fill(621, 65, 357, 621, 70, 364, "gray_stained_glass")
    b.fill(621, 68, 357, 621, 68, 364, WHITE)
    b.fill(621, 65, 360, 621, 67, 361, AIR)
    for z in (357, 364):
        b.fill(621, 65, z, 621, 70, z, WHITE)
    for z in (359, 362):
        b.fill(621, 65, z, 622, 67, z, "light_blue_stained_glass")
        b.fill(621, 69, z, 621, 70, z, "gray_concrete")
    b.fill(619, 64, 357, 621, 64, 364, TRIM)
    for z in (357, 358, 363, 364):
        b.put(619, 65, z, slab("smooth_stone"))
        b.put(620, 65, z, stair("polished_andesite", "east"))
    b.fill(616, 64, 359, 618, 64, 362, TRIM)
    gate(b, 615, 343, "north", 5, 4)
    # Keep both surveyed ends of Warehouse_07_02 sealed. EP08 lives outside.


def eastern_quarter(b):
    intake(b)
    armory(b)
    passenger(b)
    administration(b)
    admin_road(b)
