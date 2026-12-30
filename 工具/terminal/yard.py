"""Warehouse gangways, the west inspection booth and the T9 boarding ladder."""

from kit import crate, desk, drums, gate, railing, shelf, stripe
from plan import BERTHS, pavement
from rail import tracks
from world import (
    AIR,
    DARK,
    FRAME,
    GOLD,
    GREEN,
    IRON,
    LAMP,
    LETTERS,
    MIST,
    PALE,
    PAVE,
    RED,
    ROAD,
    TEAL,
    TRIM,
    WARM,
    WHITE,
    slab,
    stair,
)


def offices_and_sheds(b):
    b.recolor((91, 84, 434), (191, 88, 520), {"gray_terracotta": "stone"})
    # Two short sheds and the long transfer hall on the M1/M2 quays.
    for x in (305, 323):
        for z in (329, 367):
            b.fill(x - 2, 65, z - 3, x + 2, 69, z + 3, AIR)
            gate(b, x, z, "north" if z == 329 else "south", 5, 5)
        shelf(b, x - 5, 340, 5, tall=4)
        crate(b, x + 2, 350, n=3, height=2)
    for x, z in ((347, 332), (406, 358)):
        b.fill(x - 3, 65, z - 4, x + 3, 69, z + 4, AIR)
        gate(b, x, z, "north" if z == 332 else "south", 7, 5, trim=TEAL)
    for x in (359, 376, 392):
        shelf(b, x, 342, 10, tall=5)
        crate(b, x, 351, n=3, height=4)
    for x, z in ((95, 346), (67, 324)):
        b.fill(x - 3, 65, z - 2, x + 3, 69, z + 2, AIR)
        gate(b, x, z, "east" if x == 95 else "west", 5, 5)
    for z in (329, 339, 350):
        shelf(b, 72, z, 8, tall=4)
        crate(b, 84, z, n=3, height=2)
    # The L-shaped loading shed and the smaller open-sided return.
    # The twelve loaded bays have closed roller shutters, not three giant
    # openings. A separate personnel passage leads into the north aisle.
    for x in (96, 104, 112, 121, 129, 137, 146, 154, 162, 170, 179, 187):
        b.fill(x - 2, 65, 442, x + 2, 70, 443, WHITE)
        b.fill(x - 2, 65, 442, x + 1, 68, 443, TRIM)
        b.fill(x - 2, 66, 442, x + 1, 66, 442, PALE)
        b.fill(x - 2, 69, 441, x + 1, 69, 441, slab("smooth_stone", top=True))
        b.fill(x + 2, 65, 442, x + 2, 71, 442, "lapis_block")
        b.put(x + 1, 69, 442, RED)
        # Loading lights, inspection slits and the apron markings stop
        # short of the separate personnel opening between bays.
        b.put(x - 1, 66, 442, "gray_stained_glass")
        b.put(x + 1, 66, 442, "gray_stained_glass")
        for i in range(3):
            if b.at(x - 2 + i, 65, 440 - i) == AIR:
                b.put(x - 2 + i, 64, 440 - i, GOLD)
    b.fill(156, 65, 439, 159, 69, 446, AIR)
    gate(b, 158, 442, "north", 4, 5, trim=TEAL)
    for x in (105, 121, 148, 176):
        b.fill(x - 3, 65, 475, x + 3, 71, 481, AIR)
        gate(b, x, 478, "south", 7, 7, trim=TEAL)
    for x, z, face in ((92, 462, "west"), (191, 454, "east"), (129, 497, "east")):
        b.fill(x - 3, 65, z - 3, x + 4, 70, z + 3, AIR)
        gate(b, x, z, face, 7, 6)
    b.fill(103, 65, 517, 111, 71, 523, AIR)
    gate(b, 107, 520, "south", 9, 7)
    for i, x in enumerate(range(100, 187, 14)):
        for z in (449, 467):
            b.fill(x, 65, z, x, 77, z, FRAME)
            b.put(x, 66, z, GOLD)
            if i % 2:
                shelf(b, x + 1, z, 8, tall=5)
            else:
                crate(b, x + 2, z, n=3, height=3)
        b.fill(x, 76, 449, x, 76, 467, FRAME)
        if i in (1, 4):
            b.ceiling(x, 73, 458, chain=2)
    for z in (488, 502, 513):
        crate(b, 95, z, n=4, height=3)
        drums(b, 116, z)
        shelf(b, 117, z + 2, 8, tall=4)
    # Dispatch counter on the south return with a small glazed office above.
    b.fill(96, 69, 481, 107, 69, 487, TRIM)
    b.posts(((96, 481), (96, 487), (107, 481), (107, 487)), 65, 68, IRON)
    b.fill(96, 70, 481, 107, 73, 487, AIR)
    b.rim(96, 70, 481, 107, 73, 487, MIST)
    b.fill(96, 74, 481, 107, 74, 487, TEAL)
    b.fill(107, 70, 483, 107, 72, 485, AIR)
    b.fill(108, 65, 483, 114, 73, 485, AIR)
    b.stairs(112, 64, 483, "west", 5)
    desk(b, 98, 483, y=70)
    desk(b, 99, 483)
    b.sample("M2-COLD", 83, 346)
    b.sample("M1-TRANSFER", 378, 346)
    b.sample("CANOPY-1", 145, 472)
    b.sample("CANOPY-2", 106, 499)
    b.sample("fork", 263, 416)
    b.sample("west-yard", 154, 481)
    # Glazing, wheel hubs, step and counterweight of the yellow reach
    # stacker. Keep the road side clear of the raised, black spreader.
    for x, z in ((262, 419), (261, 423), (267, 425), (268, 422)):
        b.put(x, 65, z, "black_wool")
        b.put(x, 66, z, DARK)
    b.fill(264, 67, 421, 265, 68, 421, MIST)
    b.fill(264, 69, 421, 265, 69, 421, GOLD)
    b.put(265, 67, 422, MIST)
    b.fill(263, 66, 420, 264, 66, 420, GOLD)
    b.put(266, 66, 421, "polished_blackstone")
    b.put(268, 66, 423, RED)
    b.put(268, 67, 423, GOLD)
    # Foot crossing between the diagonal fence and the yellow reach stacker.
    b.fill(258, 65, 413, 264, 67, 415, AIR)
    b.fill(258, 64, 413, 264, 64, 415, PAVE)
    b.fill(419, 65, 489, 421, 67, 494, AIR)
    b.fill(310, 65, 463, 315, 67, 465, AIR)


def berth_number(b, berth):
    """Non-luminous deck stencils, read on approach before each bollard or turn."""
    x, z = BERTHS[berth]
    dx, dz = (0, 1) if berth == "T5" else (1, 0)
    for ahead in range(-3, 4):
        for side in range(-3, 4):
            u = x + (ahead - 8) * dx - side * dz
            w = z + (ahead - 8) * dz + side * dx
            y = pavement(u, w)
            if b.at(u, y + 1, w) != AIR:
                continue
            paint = ROAD
            if abs(ahead) < 3 and side:
                letter = berth[int(side > 0)]
                if int(LETTERS[letter][2 - ahead]) & (4 >> ((side + 3) % 4)):
                    paint = WHITE if side < 0 else GOLD
            b.put(u, y, w, paint)


def hull_mark(b):
    """Three high rather than five. Half-block strokes keep 728 above the skirt."""
    b.fill(307, 63, 667, 319, 65, 667, PALE)
    b.fill(307, 63, 666, 319, 65, 666, AIR)
    for x in (319, 315, 311):
        b.fill(x - 2, 65, 666, x, 65, 666, slab("smooth_quartz", top=True))
        b.put(x - 2, 65, 666, stair("smooth_quartz", "west", top=True))
        if x == 319:
            b.fill(x - 2, 63, 666, x - 2, 64, 666, WHITE)
        else:
            b.fill(x - 2, 64, 666, x, 64, 666, slab("smooth_quartz", top=True))
            b.put(x, 64, 666, stair("smooth_quartz", "east", top=True))
            b.fill(x - 2, 63, 666, x, 63, 666, slab("smooth_quartz"))
            b.put(x, 63, 666, stair("smooth_quartz", "east"))
            if x == 311:
                b.put(x, 65, 666, stair("smooth_quartz", "east", top=True))
                b.put(x, 64, 666, WHITE)
                b.put(x - 2, 64, 666, WHITE)
                b.put(x - 2, 63, 666, stair("smooth_quartz", "west"))
    for x in (306, 320, 326, 335):
        b.put(x, 64, 667, "orange_terracotta")


def hovercraft(b):
    """Three seven-block ducts with the rotors recessed into the aft plane."""
    # The metre drawing also contains the old shafts. Clear the entire length
    # back to the transom before drawing the three slimmer engine pods.
    # The dark skirt stays below the grey hull plates and the lighter bridge.
    b.recolor((291, 63, 666), (347, 78, 687), {TEAL: "clay", ROAD: PAVE})
    b.fill(291, 66, 666, 302, 74, 687, AIR)
    b.fill(291, 63, 669, 292, 65, 684, PALE)
    for z in (670, 683):
        b.fill(290, 62, z - 1, 291, 62, z + 1, PAVE)
        b.put(290, 63, z, IRON)
        b.put(290, 64, z, slab("smooth_stone"))
    for z in (676, 677):
        b.fill(290, 63, z, 290, 64, z, IRON)
    for c in (670, 677, 684):
        for y in range(67, 74):
            for z in range(c - 3, c + 4):
                r2 = (y - 70) ** 2 + (z - c) ** 2
                if 8 <= r2 <= 10:
                    b.fill(299, y, z, 300, y, z, IRON if y == 73 else "clay")
                elif r2 == 13 and abs(y - 70) == 3:
                    lip = stair("polished_andesite", "south" if z < c else "north", top=y < 70)
                    b.fill(299, y, z, 300, y, z, lip)
        # Curved vanes recessed inside a hollow shroud, with a narrow dorsal
        # support and a silver hub that stays legible against the night sky.
        for dy, dz in (
            (1, 0),
            (2, 1),
            (1, 1),
            (0, 1),
            (-1, 2),
            (-1, 1),
            (-1, 0),
            (-2, -1),
            (-1, -1),
            (0, -1),
            (1, -2),
            (1, -1),
        ):
            b.put(300, 70 + dy, c + dz, TEAL)
        b.fill(292, 70, c, 300, 70, c, PAVE)
        b.put(291, 70, c, IRON)
        b.put(293, 70, c, TEAL)
        b.put(301, 70, c, PALE)
        b.fill(295, 66, c, 296, 69, c, "clay")
        b.fill(293, 66, c, 293, 67, c, PALE)
        for z in (c - 1, c + 1):
            b.fill(299, 65, z, 300, 66, z, TEAL)
    # The wheelhouse is set into a red deck apron. The pairs of low
    # air intakes sit outboard of the bridge on either side.
    for x in range(307, 326):
        for z in (673, 680):
            if b.at(x, 65, z) != AIR:
                b.put(x, 65, z, "red_terracotta")
    for x in (310, 320):
        for z in (671, 683):
            b.fill(x - 1, 65, z - 1, x + 1, 65, z + 1, PALE)
            b.put(x, 66, z, FRAME)
            for i, j in ((-1, 0), (1, 0), (0, -1), (0, 1)):
                b.put(x + i, 66, z + j, slab("smooth_stone"))
    b.fill(311, 68, 675, 320, 69, 678, "clay")
    for z in (674, 679):
        b.fill(312, 67, z, 320, 67, z, TEAL)
        b.fill(313, 68, z, 320, 68, z, "gray_stained_glass")
        b.fill(313, 69, z, 320, 69, z, PALE)
        b.put(316, 68, z, TEAL)
    # Radar mast, transverse aerial and pedestal above the bridge.
    b.fill(310, 70, 677, 310, 78, 677, PAVE)
    b.fill(310, 74, 675, 310, 74, 679, PALE)
    b.put(310, 79, 677, "chain")
    hull_mark(b)
    b.fill(315, 70, 677, 315, 73, 677, TEAL)
    b.fill(314, 74, 677, 316, 74, 677, TRIM)
    b.fill(322, 68, 675, 324, 69, 679, "clay")
    b.fill(324, 68, 676, 324, 68, 678, "gray_stained_glass")


def checkpoint_cargo(b):
    """Corrugated boxes on and beside the booth, then the raised scissor lift."""
    for x, z, y, length, color, rib in (
        (67, 550, 65, 6, "light_gray_terracotta", PAVE),
        (67, 550, 68, 6, "gray_concrete", TEAL),
        (73, 550, 68, 6, "dark_prismarine", TEAL),
        (78, 547, 65, 12, "light_gray_terracotta", PAVE),
    ):
        b.fill(x, y, z, x + length - 1, y + 2, z + 2, color)
        for u in range(x, x + length):
            if (u - x) % 2:
                for w in (z, z + 2):
                    b.fill(u, y, w, u, y + 2, w, rib)
        b.fill(x, y, z, x + length - 1, y, z, color)
        b.fill(x, y + 2, z, x + length - 1, y + 2, z, color)
        for w in (z, z + 2):
            b.put(x, y + 1, w, "waxed_cut_copper")
            b.put(x + length - 1, y + 1, w, DARK)
    # Twelve-metre blue box running along the approach. Remove the
    # infill from its roof so the transverse stack is visible behind it.
    b.fill(72, 65, 538, 74, 67, 549, "cyan_terracotta")
    for z in range(538, 550, 2):
        b.fill(74, 65, z, 74, 67, z, "warped_planks")
    b.fill(74, 65, 538, 74, 65, 549, TEAL)
    b.fill(74, 67, 538, 74, 67, 549, TEAL)
    b.fill(72, 68, 549, 78, 70, 549, AIR)
    # The platform, folded arms and rollers stay on the T5 side of the gate.
    b.fill(71, 65, 553, 74, 69, 555, AIR)
    b.fill(71, 65, 553, 73, 65, 555, TEAL)
    for z in (553, 555):
        for x in (71, 73):
            b.put(x, 65, z, "black_wool")
            b.put(x, 66, z, GOLD)
        b.put(72, 66, z, "yellow_terracotta")
        b.put(72, 67, z, GOLD)
        b.put(71, 67, z, slab("cut_sandstone", top=True))
        b.put(73, 67, z, slab("cut_sandstone", top=True))
        b.lattice(71, 69, z, 73, 69, z)
    b.fill(71, 68, 553, 73, 68, 555, slab("smooth_stone", top=True))
    for x in (71, 73):
        b.put(x, 69, 554, "iron_bars[north=true,south=true]")
    b.fill(74, 65, 553, 74, 65, 555, "iron_bars[north=true,south=true]")
    # Bay lines run along the traversable gap, capped by the inspection desk.
    for x in (75, 77):
        for z in (*range(539, 549), *range(553, 561)):
            b.put(x, 64, z, WHITE)


def evacuation(b):
    # The check post is an adapted 6.4 m steel cabin under a transverse
    # container. Keep both adjacent containers, the raised spreader and
    # the flanking water tanks. Only the central lane crosses the lock.
    b.fill(75, 65, 540, 77, 67, 559, AIR)
    b.fill(75, 64, 540, 77, 64, 559, PAVE)
    b.fill(73, 65, 550, 79, 67, 552, PALE)
    b.fill(74, 65, 551, 78, 66, 551, AIR)
    for z in (550, 552):
        b.fill(73, 65, z, 79, 65, z, IRON)
        for x in (73, 77, 79):
            b.put(x, 66, z, IRON)
        b.fill(73, 67, z, 79, 67, z, TRIM)
        b.fill(76, 65, z, 76, 66, z, AIR)
        b.fill(74, 66, z, 75, 66, z, MIST)
        b.put(78, 66, z, MIST)
        b.put(76, 67, z, WHITE)
        b.put(77, 66, z, "birch_planks")
    b.fill(73, 65, 551, 79, 66, 551, FRAME)
    for x in (74, 75, 78):
        b.put(x, 66, 551, MIST)
    gate(b, 76, 551, "south", 1, 2, trim=WHITE)
    b.door(76, 65, 551, "south")
    b.put(75, 66, 550, RED)
    b.put(75, 65, 550, IRON)
    b.fill(75, 67, 549, 77, 67, 549, TRIM)
    b.put(76, 67, 549, LAMP)
    # Sandbags on the exit side keep the dock lane narrow and legible.
    for x in (73, 78):
        b.fill(x, 65, 553, x, 65, 560, "packed_mud")
        b.put(x, 66, 554, "brown_wool")
    stripe(b, 75, 549, 77, 549)
    checkpoint_cargo(b)
    b.sample("EVAC", 76, 546)
    # Quantise the gentle fall along T5 to one broad stair. Both landings
    # remain usable even with the barriers at the start of the low quay.
    b.stairs(125, 63, 645, "west", 1, width=8)
    # The finger pier already carries the service vehicles and the ambush cover.
    # Stencil berth numbers onto unoccupied paving only.
    for name in ("T5", "T6", "T7", "T8", "T9"):
        berth_number(b, name)
        x, z = BERTHS[name]
        b.sample(name, x, z, pavement(x, z) + 2)
        for w in (z - 4, z + 4):
            for u in range(x - 2, x + 3):
                y = pavement(u, w)
                if b.at(u, y + 1, w) == AIR:
                    b.put(u, y, w, GOLD)
    b.sample("quay-corner", 78, 631)
    hovercraft(b)
    # The boarding stair ends in front of the wheelhouse, beside the forward intake.
    b.fill(321, 63, 658, 325, 64, 667, FRAME)
    b.fill(322, 63, 658, 324, 63, 665, TRIM)
    b.fill(321, 64, 657, 325, 69, 669, AIR)
    b.fill(322, 66, 669, 324, 68, 676, AIR)
    b.fill(321, 65, 666, 325, 65, 671, TRIM)
    b.fill(322, 65, 670, 324, 65, 676, PAVE)
    for x in (321, 325):
        b.fill(x, 62, 661, x, 63, 661, DARK)
        b.fill(x, 62, 666, x, 64, 666, DARK)
        railing(b, x, 659, x, 663, 64)
        b.fill(x, 64, 664, x, 64, 668, FRAME)
        b.fill(x, 65, 665, x, 65, 668, PAVE)
        b.put(x, 65, 664, IRON)
        railing(b, x, 665, x, 668, 66)
        b.put(x, 66, 666, WARM)
    b.fill(322, 64, 666, 324, 64, 669, FRAME)
    b.stairs(322, 63, 664, "south", 2)
    stripe(b, 322, 659, 324, 659, base=63)
    for x in range(321, 326):
        for z in range(672, 677):
            if b.at(x, 66, z) == AIR:
                b.put(x, 65, z, GREEN if abs(x - 323) == 2 or abs(z - 674) == 2 else TRIM)
    b.put(323, 65, 674, GREEN)
    b.put(323, 65, 672, LAMP)
    b.sample("boarding", 323, 663, 65)
    b.sample("T9-deck", 323, 674, 67)


def intermodal(b):
    tracks(b)
    offices_and_sheds(b)
    evacuation(b)
