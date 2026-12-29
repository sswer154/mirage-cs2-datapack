"""Entry yard, armory, passenger terminal and the D1–D5 transfer between site grids."""

from facade import paint_sign, tilted
from kit import (
    CARGO,
    awning,
    barricade,
    container,
    crate,
    desk,
    drums,
    gate,
    hall,
    railing,
    shelf,
    stripe,
    tent,
    truck,
    yard_fence,
)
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
    RUST,
    TEAK,
    TEAL,
    TRIM,
    UNLIT,
    WHITE,
    WOOD,
    stair,
)


def intake(b):
    # A night watch booth. The working room measures 13 × 9 including its masonry.
    hall(b, "INFILTRATION", 788, 319, 13, 9, 70, band="green_terracotta", wall="white_terracotta")
    gate(b, 788, 323, "west", 2, 3, trim=WHITE)
    b.fill(788, 66, 325, 788, 67, 326, MIST)
    b.fill(790, 66, 327, 796, 67, 327, MIST)
    # The floor lamps flank the white deployment tile. Do not move the tile to the roof.
    b.put(794, 64, 323, "chiseled_quartz_block")
    for x in (793, 795):
        b.put(x, 64, 323, LAMP)
    b.fill(792, 65, 320, 797, 65, 320, WOOD)
    b.put(796, 66, 320, "heavy_weighted_pressure_plate")
    b.put(797, 66, 320, "lantern")
    b.put(796, 65, 321, stair("dark_oak", "south"))
    for z in (321, 323, 325):
        b.fill(799, 65, z, 799, 67, z, TEAL)
        b.put(798, 66, z, "iron_trapdoor[half=top]")
    b.fill(791, 65, 326, 795, 65, 326, stair("spruce", "south"))
    b.fill(785, 69, 320, 788, 69, 325, DARK)
    b.posts(((785, 320), (785, 325)), 65, 68, IRON)
    b.sample("SPAWN", 794, 323)
    stripe(b, 779, 319, 779, 326)
    yard_fence(b, 778, 307, 778, 317)
    yard_fence(b, 778, 328, 778, 336)
    truck(b, 764, 315)
    truck(b, 750, 326, cab=PALE, body=TEAL, left=False)
    barricade(b, 756, 317, 6)
    crate(b, 776, 303, n=3)
    for a in range(724, 765, 13):
        b.fill(a, 65, 334, a + 7, 65, 334, PALE)
        b.put(a + 2, 66, 334, UNLIT)
    # Lean-to stores behind the inspection hut and the barracks where the keys split.
    hall(b, "CUSTOMS", 736, 275, 24, 22, 73, wall="white_terracotta", band=RED)
    gate(b, 747, 296, "south", 4)
    gate(b, 736, 285, "west")
    shelf(b, 739, 277, 17, tall=4)
    desk(b, 743, 285)
    b.fill(739, 65, 286, 741, 65, 286, TEAK)
    crate(b, 754, 292, n=3)
    hall(b, "CHECKPOINT", 714, 253, 19, 16, 73, wall=PALE, band="green_terracotta")
    gate(b, 724, 268, "south", 4, trim=TEAL)
    gate(b, 714, 260, "west", 3)
    desk(b, 725, 255)
    b.fill(718, 65, 258, 722, 65, 258, "green_terracotta")
    b.put(718, 65, 258, "gray_wool")
    b.fill(718, 64, 259, 721, 64, 259, "brown_terracotta")
    shelf(b, 717, 266, 6, tall=3)
    hall(b, "SUPPLY", 752, 252, 28, 18, 74, wall=TEAL, band=GOLD, windows=False)
    gate(b, 766, 269, "south", 5)
    shelf(b, 755, 254, 21)
    crate(b, 755, 261, n=3)
    crate(b, 769, 261, n=3)
    awning(b, 760, 270, 13, d=4)
    tent(b, 770, 282)
    truck(b, 721, 299, flat=True)
    for z in (280, 286, 292):
        container(b, 791, z, CARGO[z % 7])
    truck(b, 745, 241, flat=True, cab=TEAL)
    barricade(b, 711, 282, 9, vertical=True)
    # A workshop with partly open shutter, accessible from the angled inspection road.
    depot = tilted(b, "MOTOR", 695, 294, 38, 21, 74, band=GOLD)
    depot.entrance(b, "east", 298, 5, 5)
    depot.entrance(b, "north", 688)
    truck(b, 688, 293, cab=RED, flat=True)
    shelf(b, 685, 288, 9)
    drums(b, 701, 298)
    for x, z in ((714, 309), (683, 265), (730, 238), (780, 295)):
        crate(b, x, z, n=3)


def armory(b):
    # One exterior lock and a second interior corridor. Its reverse shutter is sealed.
    tilted(b, "ARMORY", 644, 232, 44, 29, 75, wall=WHITE, band=INK, lit=True)
    b.fill(661, 65, 235, 669, 68, 237, AIR)
    b.fill(665, 65, 232, 665, 70, 240, PALE)
    for z in (233, 234, 238, 239):
        b.fill(661, 65, z, 669, 69, z, DARK)
    b.fill(661, 68, 234, 669, 69, 238, FRAME)
    gate(b, 665, 236, "east", 1, 2)
    b.door(665, 65, 236, "east")
    b.put(666, 66, 235, RED)
    stripe(b, 667, 234, 669, 234)
    b.fill(665, 70, 224, 668, 74, 248, WHITE)
    for i in (226, 236, 245):
        b.fill(660, 71, i, 665, 72, i, WHITE)
    paint_sign(b, "ARMORY", 669, 70, 247, "east", WHITE, INK)
    b.fill(657, 65, 226, 657, 69, 247, PALE)
    gate(b, 657, 236, "east", 2, 3, trim=TEAL)
    gate(b, 657, 241, "east", 2, 3, trim=TEAL)
    # Lockers face the clear aisle. Their desk holds the evidence case.
    for x in range(635, 649):
        b.fill(x, 65, 230, x, 67, 230, TEAL if x % 2 else IRON)
        b.put(x, 68, 230, DARK)
    b.put(641, 65, 231, BOX)
    b.put(641, 66, 230, GREEN)
    b.fill(639, 65, 235, 646, 65, 235, WOOD)
    b.put(644, 66, 235, BOX)
    b.put(639, 66, 235, "lantern")
    b.put(645, 65, 236, stair("dark_oak", "south"))
    b.fill(647, 65, 240, 650, 68, 240, IRON)
    b.fill(629, 65, 223, 630, 68, 223, FRAME)
    shelf(b, 627, 226, 6)
    # Short mezzanine overlooking the lockers, with a full-width landing at the top.
    b.mezzanine(628, 70, 223, 641, 234, PAVE)
    b.posts([(629, 233), (640, 224)], 65, 69, IRON)
    b.stairs(647, 64, 224, "west", 6)
    railing(b, 628, 234, 641, 234, h=71)
    railing(b, 641, 228, 641, 233, h=71)
    desk(b, 631, 229, y=71)
    b.sample("ARMORY-gallery", 637, 228, 72)
    b.sample("ARMORY-unlock", 666, 236)
    b.fill(623, 65, 217, 623, 68, 222, TEAL)
    for z in (219, 221):
        b.fill(623, 66, z, 623, 67, z, MIST)
    # A long white blast wall, two angles of cover and a truck cab across the lane.
    b.fill(605, 65, 224, 605, 70, 253, WHITE)
    b.fill(605, 65, 224, 615, 70, 224, WHITE)
    b.fill(605, 70, 224, 605, 70, 253, INK)
    for z in (229, 234, 240, 248):
        b.fill(606, 65, z, 606, 68, z, TRIM)
    truck(b, 612, 244, left=False, cab=PALE)
    truck(b, 672, 233)
    crate(b, 612, 230, n=3)
    drums(b, 672, 243)
    barricade(b, 684, 231, 9, vertical=True)
    awning(b, 677, 217, 17, d=6)
    b.fill(676, 65, 217, 693, 69, 217, TEAL)
    crate(b, 690, 218, n=2)
    for x in range(616, 666):
        if x % 3:
            b.put(x, 64, 253, "moss_block")
            b.put(x, 65, 253, "short_grass")
    tent(b, 690, 246, w=9, d=10)
    container(b, 622, 257, CARGO[3], opened=True)


def passenger(b):
    main = tilted(b, "MS", 670, 172, 89, 30, 79, glass=True, band=WHITE, lit=True)
    main.entrance(b, "south", 677, 6, 6, trim=WHITE)
    main.entrance(b, "south", 646, 4, 4)
    main.entrance(b, "east", 184, 3, 4)
    # The diagonally stepped concourse leaves an orthogonal room at the ticket machines.
    b.rim(663, 65, 159, 680, 70, 168, WHITE)
    b.fill(664, 70, 160, 679, 70, 167, TEAL)
    gate(b, 674, 168, "south", 3, 4, trim=TEAL)
    b.fill(665, 66, 168, 669, 68, 168, MIST)
    b.fill(665, 65, 163, 670, 65, 164, TEAK)
    b.fill(666, 65, 163, 666, 66, 164, IRON)
    b.fill(672, 65, 162, 674, 65, 162, DARK)
    b.put(674, 66, 162, GLASS)
    b.put(671, 65, 164, BOX)
    b.put(671, 66, 164, GREEN)
    b.ceiling(673, 69, 166)
    b.sample("MS-card", 671, 165)
    for x in (656, 661, 666, 671, 676, 681):
        b.fill(x, 65, 176, x, 68, 176, IRON)
        b.fill(x + 3, 65, 176, x + 3, 68, 176, IRON)
        b.fill(x, 68, 176, x + 3, 68, 176, FRAME)
        b.put(x + 1, 68, 176, LAMP if x in (661, 676) else UNLIT)
        b.fill(x, 65, 173, x, 65, 175, DARK)
        b.put(x, 66, 174, BOX)
    for x, z in ((652, 160), (639, 168), (650, 170), (681, 170), (690, 185)):
        b.fill(x, 65, z, x + 7, 65, z, stair("polished_andesite", "north"))
    for x, z in ((644, 161), (686, 173), (701, 182)):
        b.fill(x, 65, z, x, 78, z, WHITE)
        b.fill(x - 2, 76, z, x + 2, 78, z, WHITE)
    b.mezzanine(689, 71, 169, 706, 180, TRIM)
    b.stairs(682, 64, 177, "east", 7)
    railing(b, 689, 180, 706, 180, h=72)
    railing(b, 689, 169, 689, 175, h=72)
    desk(b, 693, 175, y=72)
    b.fill(664, 71, 184, 687, 75, 184, TEAL)
    b.fill(667, 74, 180, 668, 74, 183, TEAL)
    paint_sign(b, "MS", 672, 71, 185, "south", TEAL, WHITE)
    awning(b, 670, 190, 17, y=70, d=6)
    truck(b, 651, 188, body=BLUE, cab=PALE)
    truck(b, 688, 201, flat=True)
    barricade(b, 631, 185, 9)
    b.sample("MS-inspection", 677, 175)


def offices(b):
    # D1 carries the angle from the passenger hall. D3 reverts to a straight sill.
    d1 = tilted(b, "D1", 583, 260, 26, 22, 76, wall="white_terracotta", glass=True)
    d1.entrance(b, "east", 263)
    desk(b, 578, 258)
    shelf(b, 577, 252, 9)
    b.fill(584, 65, 256, 584, 70, 264, PALE)
    gate(b, 584, 261, "west", 2, 3)
    hall(b, "D2", 571, 275, 37, 19, 76, wall=PALE, band="green_terracotta")
    gate(b, 586, 293, "south", 3, trim=GREEN)
    gate(b, 607, 284, "east", 3, trim=TEAL)
    b.fill(575, 65, 281, 589, 68, 281, WHITE)
    b.fill(575, 66, 281, 584, 67, 281, GLASS)
    desk(b, 580, 285)
    shelf(b, 595, 278, 8)
    crate(b, 601, 289)
    b.mezzanine(573, 70, 277, 590, 284, TRIM)
    b.stairs(596, 64, 283, "west", 6)
    railing(b, 573, 284, 588, 284, h=71)
    desk(b, 576, 279, y=71)
    b.posts([(574, 283), (586, 278)], 65, 69, FRAME)
    b.fill(596, 65, 296, 596, 69, 309, WHITE)
    b.fill(596, 65, 301, 596, 67, 303, AIR)
    b.fill(596, 68, 301, 596, 68, 303, LAMP)
    # The lobby and safe room divide the two halves at X=564.
    hall(b, "D3", 539, 299, 49, 28, 77, wall=WHITE, band=TEAL, glazing=True)
    gate(b, 587, 315, "east", 4, 4, trim=WHITE)
    gate(b, 539, 313, "west", 3, 4, trim=WHITE)
    b.fill(564, 65, 299, 564, 76, 326, FRAME)
    b.fill(564, 66, 304, 564, 68, 310, GLASS)
    b.fill(564, 66, 320, 564, 68, 324, GLASS)
    gate(b, 564, 315, "east", 1, 2, trim=GREEN)
    b.door(564, 65, 315, "east")
    b.put(565, 66, 314, RED)
    b.fill(565, 68, 315, 565, 69, 315, LAMP)
    paint_sign(b, "D3", 565, 70, 318, "east", DARK, WHITE)
    b.fill(567, 65, 309, 575, 65, 309, TEAK)
    b.fill(577, 65, 318, 577, 66, 323, TEAL)
    b.fill(577, 67, 318, 577, 68, 323, MIST)
    desk(b, 581, 303)
    b.fill(548, 64, 318, 551, 64, 320, "green_terracotta")
    b.fill(544, 65, 303, 558, 68, 303, PALE)
    b.fill(544, 66, 303, 548, 67, 303, GLASS)
    desk(b, 546, 307)
    desk(b, 554, 322, south=False)
    shelf(b, 542, 324, 8, tall=3)
    b.fill(561, 65, 320, 561, 67, 323, WHITE)
    b.put(561, 67, 321, RED)
    b.put(557, 64, 315, LAMP)
    b.sample("D3-safe", 549, 319)
    b.mezzanine(569, 70, 301, 585, 307, PAVE)
    b.stairs(579, 64, 313, "north", 6)
    railing(b, 569, 307, 578, 307, h=71)
    railing(b, 582, 307, 585, 307, h=71)
    b.posts([(572, 306), (583, 303)], 65, 69, DARK)
    desk(b, 572, 304, y=71)
    b.fill(565, 69, 301, 565, 73, 307, TEAL)
    paint_sign(b, "D3", 588, 70, 318, "east", TEAL, WHITE)
    # Reinforced retaining wall at the rail throat. No opening south of D3.
    for a, c in ((252, 298), (327, 423)):
        b.fill(564, 65, a, 564, 70, c, TRIM)
        b.fill(564, 69, a, 564, 70, c, FRAME)
        for z in range(a, c + 1, 7):
            b.fill(563, 65, z, 565, 70, z, DARK)
            b.put(565, 68, z, WHITE)
    for z in (343, 350, 357, 364):
        for x in (563, 565):
            b.fill(x, 65, z - 2, x, 69, z + 2, INK)
            b.fill(x, 65, z - 1, x, 68, z + 1, "gray_concrete")
            b.put(x, 69, z, RED)
    for tag, z in (("D4", 369), ("D5", 397)):
        hall(b, tag, 570, z, 29, 17, 75, band=TEAL)
        gate(b, 598, z + 8, "east", 3, 4)
        gate(b, 588, z, "north", 3, 4)
        b.fill(577, 65, z + 5, 590, 69, z + 5, PALE)
        gate(b, 583, z + 5, "south", 2, 3)
        desk(b, 577, z + 10)
        shelf(b, 573, z + 14, 12)
        paint_sign(b, tag, 599, 70, z + 11, "east", BLUE, WHITE)
    truck(b, 600, 310, body=TEAL)
    barricade(b, 604, 300, 9)
    tent(b, 611, 318, 11, 11)
    for x in (621, 636, 657):
        truck(b, x, 363, flat=True, left=x != 636)
        crate(b, x, 371, n=3)
    for i, x in enumerate((676, 695, 719, 735, 754, 792, 809, 826)):
        container(b, x, 407, CARGO[i])
        if i % 3 == 1:
            container(b, x, 407, CARGO[3], y=68)
    for x, z in ((637, 380), (698, 397), (748, 392), (802, 376)):
        truck(b, x, z, cab=TEAL, left=x % 2 == 0)
        drums(b, x, z + 6)
    hall(b, "S-CUSTOMS", 658, 376, 31, 16, 73, wall=RUST, windows=False)
    gate(b, 673, 376, "north", 5)
    shelf(b, 661, 389, 21)
    crate(b, 681, 380, n=3)
    yard_fence(b, 634, 402, 667, 402)
    tent(b, 609, 369)
    # Dense eastern siding, paired stacks and a short loading dock.
    for i, x in enumerate((653, 675, 701, 782, 806)):
        container(b, x, 332, CARGO[(i + 1) % 8], opened=i == 2)
        if i % 2 == 0:
            container(b, x, 332, CARGO[(i + 3) % 8], y=68)
    for x, z in [(625, 303), (650, 287), (700, 317), (765, 353), (827, 370)]:
        crate(b, x, z, n=3)
        drums(b, x - 4, z + 5)


def eastern_quarter(b):
    intake(b)
    armory(b)
    passenger(b)
    offices(b)
