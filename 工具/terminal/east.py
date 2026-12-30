"""Playable interiors behind the surveyed port facades and the D3 security turn."""

from facade import paint_sign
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
        b.fill(i, 66, z + 2, i, 67, z + 5, WHITE)
        b.put(i, 66, z + 1, MIST)
        b.put(i, 66, z + 5, RED)
        b.put(i, 65, z + 5, IRON)
    b.fill(x, 66, z, x + 2, 66, z, WHITE)
    b.put(x + 1, 66, z, FRAME)
    b.fill(x, 67, z, x + 2, 67, z, MIST)
    b.fill(x, 67, z + 1, x + 2, 67, z + 5, WHITE)
    b.put(x + 1, 66, z + 2, PALE)
    b.put(x + 1, 66, z + 3, TEAK)
    b.put(x + 1, 66, z + 4, BOX)


def intake(b):
    # The western room of the terminal gatehouse looks onto the van apron.
    b.fill(900, 65, 368, 917, 68, 378, AIR)
    b.fill(900, 64, 368, 917, 64, 378, TRIM)
    b.rim(900, 65, 368, 917, 68, 378, PALE)
    b.fill(900, 69, 368, 917, 69, 378, DARK)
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
        b.fill(899, 69, z, 899, 70, z + 1, TEAL)
    for z in (365, 368, 373, 376):
        b.fill(898, 66, z, 899, 67, z + 1, "gray_stained_glass")
        b.fill(898, 65, z, 898, 65, z + 1, TRIM)
    b.fill(898, 66, 373, 898, 66, 374, "stripped_oak_wood")
    b.fill(897, 65, 365, 897, 65, 366, stair("smooth_quartz", "east"))
    b.fill(897, 65, 376, 897, 65, 377, stair("smooth_quartz", "east"))
    for z in (364, 378):
        b.put(897, 68, z, IRON)
        b.put(897, 69, z, slab("smooth_stone"))
    # Sloping service roofs on the two inspection halls are grey ribbed metal.
    b.recolor((769, 78, 250), (866, 80, 343), {"gray_terracotta": "stone"})
    b.fill(896, 64, 370, 901, 64, 372, PAVE)
    b.fill(898, 65, 370, 900, 67, 372, AIR)
    gate(b, 900, 371, "west", 3, 3, trim=WHITE)
    b.fill(896, 68, 370, 898, 68, 372, slab("polished_deepslate", top=True))
    for z in (369, 373):
        b.fill(897, 65, z, 897, 65, z, stair("polished_andesite", "east"))
    b.put(910, 64, 375, "chiseled_quartz_block")
    for x in (909, 911):
        b.put(x, 64, 375, LAMP)
    b.fill(906, 65, 372, 910, 65, 372, WOOD)
    b.put(909, 66, 372, "heavy_weighted_pressure_plate")
    b.put(906, 66, 372, "lantern")
    b.fill(916, 65, 370, 916, 67, 374, TEAL)
    b.fill(907, 65, 377, 913, 65, 377, stair("spruce", "south"))
    desk(b, 902, 369)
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
    b.fill(822, 65, 303, 823, 67, 306, AIR)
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
    # The small annex and the adjoining officer's office share a vestibule.
    # The lower tier is a continuous sealed box until the east lock opens.
    b.fill(737, 65, 252, 750, 68, 263, AIR)
    b.rim(737, 65, 252, 750, 68, 263, PALE)
    b.fill(737, 69, 252, 750, 69, 263, TRIM)
    b.fill(749, 65, 258, 761, 68, 272, AIR)
    b.rim(749, 65, 258, 761, 68, 272, WHITE)
    b.fill(749, 69, 258, 761, 69, 272, TRIM)
    b.fill(737, 64, 252, 750, 64, 263, PAVE)
    b.fill(749, 64, 258, 761, 64, 272, PAVE)
    b.fill(748, 65, 259, 751, 67, 261, AIR)
    gate(b, 749, 260, "west", 2, 3, trim=TEAL)
    b.fill(745, 65, 256, 745, 68, 263, PALE)
    gate(b, 745, 260, "west", 2, 3)
    for x in (738, 743):
        b.fill(x, 65, 254, x, 67, 257, TEAL)
        b.put(x, 68, 255, DARK)
    desk(b, 739, 261, south=False)
    b.fill(747, 65, 254, 749, 65, 254, TEAK)
    b.put(748, 66, 254, "lantern")
    # Street-side reveal, two doors in the internal cage and two locker rows.
    b.fill(760, 65, 264, 765, 68, 267, AIR)
    b.fill(761, 65, 263, 761, 68, 268, WHITE)
    gate(b, 761, 266, "east", 1, 2, trim=TEAL)
    b.door(761, 65, 266, "east")
    b.put(762, 66, 265, RED)
    b.fill(762, 65, 264, 767, 65, 264, TEAL)
    b.put(762, 67, 265, TEAL)
    # The street entrance is part of a single-storey white annex.
    b.fill(762, 68, 263, 763, 68, 269, TRIM)
    b.fill(761, 65, 259, 761, 67, 263, WHITE)
    b.fill(761, 66, 260, 761, 67, 262, MIST)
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
    b.fill(758, 65, 260, 758, 68, 272, PALE)
    for z in (265, 269):
        gate(b, 758, z, "east", 1, 2, trim=TEAL)
    for x in range(751, 758):
        b.fill(x, 65, 261, x, 67, 261, TEAL if x % 2 else IRON)
        b.put(x, 68, 261, DARK)
    b.put(753, 65, 262, BOX)
    b.put(753, 66, 261, GREEN)
    shelf(b, 750, 271, 4, tall=3)
    b.fill(753, 65, 269, 756, 65, 269, WOOD)
    b.put(755, 66, 269, BOX)
    b.put(753, 66, 269, "lantern")
    b.put(754, 65, 270, stair("dark_oak", "south"))
    # Rear exit releases with the gear. The blast wall outside screens it from MS.
    b.fill(735, 65, 247, 742, 68, 251, AIR)
    b.fill(739, 65, 253, 740, 67, 255, AIR)
    gate(b, 739, 252, "north", 1, 2)
    b.fill(737, 68, 250, 741, 68, 252, TEAL)
    b.door(739, 65, 252, "north")
    b.put(739, 67, 252, RED)
    b.fill(731, 65, 242, 733, 67, 255, AIR)
    b.fill(722, 65, 256, 722, 69, 277, WHITE)
    b.fill(722, 65, 256, 729, 69, 256, WHITE)
    b.fill(722, 69, 256, 722, 69, 277, INK)
    b.fill(725, 65, 248, 737, 67, 249, AIR)
    # Continue through the lobby below the old offices. The second
    # threshold looks east across the parked vans to the passenger building.
    b.fill(737, 65, 248, 755, 68, 251, AIR)
    b.fill(737, 64, 248, 755, 64, 251, TRIM)
    b.fill(751, 65, 250, 757, 68, 253, AIR)
    b.fill(751, 64, 250, 757, 64, 253, TRIM)
    b.fill(751, 65, 246, 752, 68, 250, MIST)
    gate(b, 752, 252, "east", 2, 3, trim=TEAL)
    b.fill(751, 68, 249, 754, 68, 254, FRAME)
    b.fill(753, 65, 241, 755, 67, 252, AIR)
    b.fill(738, 65, 247, 748, 67, 247, PALE)
    b.fill(739, 66, 247, 744, 67, 247, MIST)
    b.fill(739, 65, 248, 742, 65, 248, stair("spruce", "north"))
    b.sample("ARMORY", 755, 264)
    b.sample("ARMORY-unlock", 762, 266)
    b.sample("ARMORY-rear", 739, 250)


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
        for i in (-2, 2):
            b.fill(x + i, 65, z - 6, x + i, 67, z - 6, IRON)
            b.put(x + i, 67, z - 5, GREEN)
            b.fill(x + i, 65, z - 5, x + i, 65, z - 2, TEAL)
        b.fill(x - 2, 68, z - 6, x + 2, 68, z - 6, FRAME)
        stripe(b, x - 1, z - 5, x + 1, z - 5)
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
    b.put(790, 65, 190, BOX)
    # Pharmacy glazing, security mesh, a blue seat and the adjacent poster cases.
    b.fill(786, 65, 188, 789, 67, 188, AIR)
    b.fill(787, 65, 187, 790, 67, 187, WHITE)
    b.fill(787, 66, 187, 790, 66, 187, "lime_stained_glass")
    b.put(789, 67, 187, GREEN)
    b.fill(785, 65, 195, 788, 65, 195, stair("polished_blackstone", "south"))
    for x in (754, 761, 772):
        b.fill(x, 65, 185, x + 4, 65, 185, stair("polished_blackstone", "north"))
        b.fill(x, 65, 186, x + 4, 65, 186, stair("polished_blackstone", "south"))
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
    b.posts(((775, 182), (775, 193), (786, 185), (793, 193)), 65, 68, WHITE)
    b.fill(786, 70, 185, 786, 73, 185, WHITE)
    b.fill(786, 68, 188, 786, 68, 191, slab("smooth_quartz", top=True))
    b.fill(786, 70, 188, 786, 70, 190, INK)
    for x, z in ((788, 184), (787, 186)):
        b.fill(x, 70, z, x, 71, z, BLUE)
        b.put(x - 1, 71, z, GLASS)
        b.put(x - 1, 70, z, INK)
    railing(b, 776, 193, 783, 193, 70)
    railing(b, 775, 185, 775, 192, 70)
    b.stairs(769, 64, 182, "east", 5)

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
    b.sample("MS", 769, 195)
    b.sample("MS-desk", 790, 189)
    b.sample("MS-gallery", 775, 184, 71)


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
    b.fill(638, 68, 362, 645, 70, 362, "brown_terracotta")
    b.fill(638, 65, 369, 644, 70, 369, MIST)
    b.fill(644, 65, 368, 645, 70, 368, MIST)
    b.fill(646, 65, 363, 646, 70, 367, MIST)
    for x, z in ((638, 369), (641, 369), (644, 369), (645, 368), (646, 367), (646, 363)):
        b.fill(x, 65, z, x, 70, z, WHITE)
    b.fill(638, 68, 369, 644, 68, 369, WHITE)
    b.fill(646, 68, 364, 646, 68, 366, slab("smooth_quartz", top=True))
    b.fill(646, 65, 364, 646, 67, 365, AIR)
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
    b.fill(631, 69, 354, 641, 69, 356, IRON)
    b.fill(630, 65, 348, 630, 68, 360, PALE)
    b.fill(630, 66, 349, 630, 67, 352, MIST)
    gate(b, 630, 355, "west", 3, 3, trim=TEAL)
    b.fill(610, 65, 351, 625, 68, 355, AIR)
    b.fill(610, 64, 351, 625, 64, 355, PAVE)
    b.fill(621, 65, 347, 621, 68, 360, FRAME)
    gate(b, 621, 353, "west", 5, 4)
    b.fill(620, 69, 350, 625, 69, 356, TEAL)
    desk(b, 624, 349)
    shelf(b, 624, 359, 5, tall=3)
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
            b.fill(x, 65, z + 1, x, 68, z + 1, PALE)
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
    b.put(632, 66, 353, GLASS)
    b.fill(634, 65, 354, 636, 65, 354, stair("smooth_quartz", "north"))
    b.fill(634, 66, 353, 636, 67, 353, "light_blue_concrete")
    b.fill(635, 66, 353, 636, 66, 353, IRON)
    b.fill(632, 64, 354, 634, 64, 355, "green_terracotta")
    b.put(637, 65, 357, BLUE)
    b.put(641, 65, 357, WOOD)
    b.put(641, 66, 357, "stripped_spruce_log")
    b.put(641, 65, 356, WOOD)
    b.put(625, 64, 354, BLUE)
    b.put(626, 64, 354, WHITE)
    b.sample("D3-reader", 640, 362)
    b.sample("D3", 625, 354)
    b.sample("D3-west", 617, 353)
    # The rear of D3 leads to the northern yard beyond the dispatch ramp.
    b.fill(613, 65, 334, 617, 68, 352, AIR)
    b.fill(613, 64, 334, 617, 64, 352, PAVE)
    gate(b, 615, 343, "north", 5, 4)
    # Shutter at the side of the southern dispatch hangar, near EP08.
    b.fill(729, 65, 350, 737, 69, 354, AIR)
    gate(b, 734, 352, "east", 5, 5)
    b.fill(666, 65, 345, 673, 69, 350, AIR)
    gate(b, 669, 348, "west", 5, 5)


def eastern_quarter(b):
    intake(b)
    armory(b)
    passenger(b)
    administration(b)
