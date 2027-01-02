"""Freight halls, the tank farm and the flooded pump-house service trench."""

import numpy as np
from apron import apron_masts, loading_apron
from bounds import warehouse_mask
from kit import desk, drums, gate, railing, shelf, stripe
from plan import (
    ACCESS,
    BUND_CROSSINGS,
    FAILURE,
    GATES,
    MESH,
    POINTS,
    PUMP_DRIVES,
    SALLY,
    SHAFT,
    SIDE_GATE,
    fuel_line,
    sump_left,
    sump_span,
)
from walk import TOUCH
from world import (
    AIR,
    BLUE,
    BOX,
    COPPER,
    DARK,
    DIRECTIONS,
    FRAME,
    GOLD,
    GREEN,
    INK,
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


def freight_road(b):
    # Follow the 15 degree rear walls (three closed hangars). Leave room
    # for a passing pair even with a full block of clearance from the eaves.
    def pave(x, z, u, w):
        b.fill(x, 65, z, u, 68, w, AIR)
        b.fill(x, 64, z, u, 64, w, PAVE)

    for x in range(504, 606):
        z = 310 + (x - 508) * 4 // 15
        pave(x, z, x, z + 3)
        if x % 8 in (0, 1, 2):
            b.put(x, 64, z + 3, WHITE)
    loading_apron(b)
    pave(499, 281, 502, 310)
    pave(500, 308, 503, 311)
    pave(503, 309, 509, 312)
    # Keep the retaining wall, including DoorLink 23. Enter and leave it
    # independently of the mesh cut and of the heavy gate on the next fence.
    b.fill(498, 65, 287, 498, 67, 290, TEAL)
    b.door(*SIDE_GATE, "east", "waxed_weathered_copper")
    b.lattice(498, 65, 286, 498, 67, 287)
    b.fill(498, 68, 286, 498, 68, 290, TEAL)
    # The mesh turns toward the yard. Keep its west side open all the
    # way from the barrier at 303 to the heavy gate, including the back
    # of the Hyundai. The second straight fence at X=494 did not exist.
    for z in range(274, 310):
        left = 494 if z < 280 else 493 if z < 286 else 492
        right = 497 if z <= 290 else 496 if z <= 294 else 495 if z <= 298 else 493
        pave(left, z, right, z)
    b.lattice(497, 65, 290, 498, 66, 290)
    b.lattice(497, 65, 291, 497, 67, 293)
    b.lattice(496, 65, 294, 496, 67, 297)
    b.lattice(495, 65, 298, 495, 67, 301)
    b.lattice(494, 65, 302, 494, 67, 303)
    b.lattice(495, 65, 303, 497, 67, 303)
    b.put(498, 67, 289, GOLD)
    pave(499, 272, 502, 281)
    # At the truck's nose the short mesh returns ONE block, leaving
    # a marked passage to the east of the barricade at the switchback.
    b.lattice(498, 65, 303, 499, 67, 303)
    b.fill(498, 65, 302, 498, 67, 303, IRON)
    # A returned mesh leaf and a striped Jersey barrier frame a two-wide
    # passage. The vehicle shutter stays solid on the opposite side.
    b.fill(502, 65, 303, 502, 68, 303, FRAME)
    b.lattice(502, 65, 304, 502, 67, 305)
    b.fill(503, 65, 303, 503, 68, 303, TEAL)
    b.fill(498, 68, 303, 502, 68, 303, TEAL)
    b.fill(500, 64, 303, 501, 64, 303, "gray_concrete")
    # The right turn in the footage looks past the truck into this lane.
    # The return must not cut diagonally from the bollard to its cab.
    pave(491, 304, 501, 304)
    b.put(498, 65, 303, RED)
    b.put(498, 66, 303, PALE)
    # The Hyundai points back toward the apron. A grey fabric bed and
    # yellow reflective stripe sit just above the rear axle. Keep the
    # entire lane in front of the short return at Z=304.
    for z in range(305, 311):
        left = 497 if z < 308 else 496
        for x in range(left, 499):
            b.put(x, 65, z, INK if z in (306, 310) else slab("polished_deepslate", True))
            b.put(x, 66, z, PALE if z < 309 else WHITE)
            b.put(x, 67, z, "light_gray_wool" if z < 309 else MIST)
            b.put(x, 68, z, slab("smooth_stone") if z < 309 else slab("polished_blackstone"))
    # Expose the white cab on the lane side, past the rear marker.
    b.fill(496, 65, 307, 496, 68, 307, AIR)
    b.put(496, 64, 307, PAVE)
    b.put(497, 65, 305, "red_terracotta")
    b.put(498, 65, 305, "cut_sandstone")
    b.put(497, 66, 311, FRAME)
    b.put(498, 66, 311, WHITE)
    b.put(495, 65, 308, "smooth_stone")
    # Trailer chassis across the lane from the mesh. Preserve the fence
    # behind it. Neither the cab nor the trailer spans the route.
    for z in range(301, 307):
        x = 487 if z < 303 else 488
        b.put(x, 65, z, INK if z in (302, 304, 306) else DARK)
        b.put(x, 66, z, slab("polished_blackstone"))
        b.fill(x, 67, z, x, 68, z, AIR)
    b.put(488, 66, 306, "red_terracotta")
    b.fill(499, 64, 305, 499, 64, 309, WHITE)
    pave(495, 273, 497, 289)
    b.fill(494, 65, 274, 494, 69, 274, TEAL)
    b.fill(495, 65, 273, 495, 69, 273, TEAL)
    b.put(495, 66, 273, RED)
    b.put(495, 69, 273, LAMP)
    # On the far side of the gate, the EP02 service lane and tent road
    # run between two fence returns. Fold the pallet back two blocks and
    # turn the single high sandbag off the centre line for passing players.
    pave(511, 229, 512, 230)
    pave(523, 219, 524, 221)
    pave(526, 219, 533, 220)
    # One low flapping edge of canvas sat at head height.
    b.fill(529, 68, 219, 533, 68, 219, "green_terracotta")
    b.fill(530, 67, 218, 533, 68, 218, "green_terracotta")
    b.put(526, 65, 218, "packed_mud")
    b.put(527, 65, 218, "packed_mud")
    # The wire spans the lane BETWEEN the administration building and
    # shed 3. In the model its two panels cross 595.5..602.9 / 324.9..326.8.
    # The uncut route instead turns the corner along the three rear aprons.
    yard_turn(b, pave)
    apron_masts(b)
    b.sample("FREIGHT-1", 502, 309)
    b.sample("FREIGHT-2", 545, 321)
    b.sample("FREIGHT-3", 599, 327)


def freight_pallets(b):
    # Just inside DoorLink 23, northbound. The real shelf is separate
    # from the closed hangar. Leave the aisle between shelf and pallets
    # and the second aisle past the crates on the forklift side.
    b.fill(502, 65, 265, 511, 69, 272, AIR)
    b.fill(502, 64, 265, 511, 64, 272, PAVE)
    b.fill(502, 65, 273, 509, 69, 284, AIR)
    b.fill(502, 64, 273, 509, 64, 284, PAVE)
    b.fill(502, 65, 275, 504, 66, 281, "stripped_oak_wood")
    b.fill(502, 65, 275, 504, 65, 281, WOOD)
    b.fill(503, 67, 277, 504, 67, 279, "stripped_spruce_wood")
    for x in (502, 504):
        b.put(x, 65, 282, "green_terracotta")
        b.put(x, 66, 282, slab("sandstone"))
    # Stacked skids face the open gate, the hydraulic lift to their right.
    for z in (292, 293):
        b.fill(502, 65, z, 503, 65, z, WOOD)
        b.put(502, 66, z, slab("spruce"))
    for z in (274, 278, 281):
        b.fill(508, 65, z, 508, 70, z, FRAME)
    for y in (65, 67, 69):
        b.fill(508, y, 274, 509, y, 281, slab("polished_andesite", top=True))
        for z in (275, 276, 279, 280):
            if y != 65 or z >= 279:
                b.put(509 if z == 275 else 508, y + 1, z, "stripped_oak_wood")
    # Two offset rows of timber cases. Make them inert freight, with
    # neither an inventory nor a mission interaction.
    for x in range(505, 510):
        z = 267 + (x - 505) // 3
        b.fill(x, 65, z, x, 65, z + 1, "stripped_spruce_log[axis=z]")
        if x != 505:
            b.fill(x, 66, z, x, 66, z + 1, "stripped_spruce_log[axis=z]")
    # CAT counterbalance truck at the end of the wall, mast to the north.
    b.fill(512, 65, 263, 513, 68, 267, AIR)
    b.fill(512, 64, 263, 513, 64, 267, PAVE)
    for x in (512, 513):
        b.put(x, 65, 263, slab("polished_deepslate"))
        b.fill(x, 65, 264, x, 68, 264, FRAME)
        b.fill(x, 65, 265, x, 65, 267, "black_wool")
        b.fill(x, 66, 266, x, 66, 267, GOLD)
        b.put(x, 67, 266, stair("polished_blackstone", "south"))
        b.fill(x, 68, 265, x, 68, 266, slab("polished_deepslate"))


def yard_turn(b, pave):
    # Top of the loading lane to the back of the administration complex.
    # Restore the shallow angle of the wall; it turns at (600.9,335.6).
    for z in range(237, 330):
        road = 599 + (325 - z) * 4 // 15
        pave(road - 1, z, road + 1, z)
        if z >= 295:
            edge = 603 + (325 - z) * 4 // 15
            pave(road - 1, z, edge - 1, z)
    for z in range(317, 336):
        x = 603 + (325 - z) * 4 // 15
        b.fill(x, 65, z, x + 1, 69, z, "clay")
        b.put(x, 65, z, PALE)
        if z % 4 in (2, 3):
            b.fill(x, 66, z, x, 67, z, "gray_stained_glass")
    # Keep a continuous lane between the building and the railway fence.
    # The wall line rises from Z=335 to 342, then bends towards the lobby.
    for x in range(601, 624):
        edge = 335 + (x - 600) * 4 // 15
        b.fill(x, 65, edge - 1, x, 69, edge, "clay")
        b.put(x, 65, edge, PALE)
        if x % 4 in (1, 2):
            b.fill(x, 66, edge, x, 67, edge, "gray_stained_glass")
        pave(x, edge + 1, x, edge + 4 if x < 608 else 345)
    pave(608, 346, 619, 351)
    pave(595, 327, 600, 336)
    pave(598, 337, 600, 338)
    pave(604, 235, 623, 237)
    b.lattice(595, 65, 326, 602, 67, 326)
    b.fill(595, 68, 326, 602, 68, 326, TEAL)
    mx, my, mz = MESH
    gate(b, mx, mz, "south", 3, 3, y=my)
    b.lattice(mx - 1, my, mz, mx + 1, my + 2, mz)
    # The low side door of the office wing and a timber stack mark the cut.
    b.fill(605, 65, 313, 605, 65, 315, stair("polished_andesite", "east"))
    b.fill(606, 65, 312, 606, 67, 314, TEAL)
    b.fill(606, 66, 312, 606, 67, 313, PALE)
    b.fill(606, 68, 311, 606, 68, 315, "clay")
    b.fill(605, 68, 311, 605, 68, 315, slab("smooth_stone", True))
    for z in range(316, 325):
        x = 597 + (325 - z) * 4 // 15
        b.put(x, 65, z, "stripped_oak_wood")
        b.put(x, 66, z, slab("oak"))
    for x in (596, 597):
        b.put(x, 65, 328, BOX)
        b.put(x, 66, 328, WOOD)
    for x in range(595, 608):
        start = 336 + max(0, (x - 600) * 4 // 15)
        pave(x, start, x, 339 + (x - 595) // 2)
    yard_vehicles(b)


def yard_vehicles(b):
    # The three vehicles beside the glass exit face the diagonal loading
    # bays. The small truck, bus and lift are distinct pieces of cover.
    # Keep two players abreast between the bus and the office window line.
    # The Gazel windshield occupies the high-X, low-Z end. Boxes sit in
    # the opposite end of the bed, below the cab roof. The curb at 347
    # stays clear for the turn from the glass doors.
    for z, x in enumerate((615, 614, 613, 612, 612), 342):
        for u in (x, x + 1):
            b.put(u, 65, z, "black_wool" if z in (342, 345) else slab("polished_deepslate", True))
            if z <= 343:
                b.put(u, 66, z, "gray_stained_glass")
                b.put(u, 67, z, slab("smooth_stone"))
            else:
                b.put(u, 66, z, PALE)
                b.put(u, 67, z, AIR)
    for x, z in ((614, 344), (613, 345)):
        b.put(x, 66, z, "stripped_oak_wood")
        b.put(x, 67, z, slab("oak"))
    b.put(612, 65, 346, "red_terracotta")
    # Remove a vertical strip of the previous bus beside the new wheels.
    b.fill(602, 65, 343, 602, 67, 343, AIR)
    b.put(602, 64, 343, PAVE)
    for z, x in enumerate((606, 605, 604, 603, 602, 602), 340):
        for u in range(x, x + 3):
            b.fill(u, 65, z, u, 68, z, AIR)
            b.put(u, 64, z, PAVE)
            wheel = z in (341, 344) and u != x + 1
            b.put(u, 65, z, "black_wool" if wheel else "red_terracotta")
            b.put(u, 66, z, WHITE)
            b.put(u, 67, z, "gray_stained_glass")
            b.put(u, 68, z, slab("smooth_stone"))
    # Forklift facing the loading lane, fork tips on the inside of the bend.
    b.fill(597, 65, 337, 598, 65, 339, DARK)
    b.fill(597, 66, 337, 598, 66, 338, GOLD)
    for x in (597, 598):
        b.put(x, 65, 337, "black_wool")
        b.put(x, 65, 339, "black_wool")
        b.put(x, 67, 338, "black_stained_glass")
        b.put(x, 68, 338, slab("polished_blackstone"))
        b.fill(x, 66, 339, x, 67, 339, "chain[axis=y]")
        b.put(x, 68, 339, slab("polished_blackstone", True))
        b.put(x, 65, 340, slab("polished_blackstone"))


def field_tables(b):
    # Model loose-loot locations. Only the selected position receives a
    # charge. Keep the approach at pavement level even by the flatbed.
    for i in range(1, 7):
        x, y, z = POINTS[f"sz{i}"]
        d = -1 if i == 1 else 1
        b.fill(x - 2, 65, z + min(-d, 2 * d), x + 2, 67, z + max(-d, 2 * d), AIR)
        b.fill(x - 2, 64, z + min(-d, 2 * d), x + 2, 64, z + max(-d, 2 * d), PAVE)
        if i in (3, 4):
            continue
        b.fill(x - 1, y, z, x + 1, y, z, WOOD)
        b.put(x - 1, 66, z, "white_carpet")
        b.put(x + 1, 66, z, "lantern")
        b.put(x - 2, 65, z, BOX)
    # First location on the edge of the tractor's flatbed. A timber
    # deck, raised yellow drawbar and separate cab follow the wall.
    # The original voxel shell at Z=190 reached the roof, hiding the
    # driver's window from the flatbed. The perimeter is behind the cab.
    b.fill(496, 65, 190, 501, 68, 190, AIR)
    b.fill(496, 64, 190, 501, 64, 190, PAVE)
    b.fill(494, 66, 191, 498, 68, 192, AIR)
    b.fill(493, 66, 189, 495, 66, 189, AIR)
    b.fill(493, 65, 190, 495, 65, 190, WOOD)
    b.put(495, 66, 190, "yellow_terracotta")
    b.fill(494, 66, 191, 495, 66, 191, "yellow_terracotta")
    for x in range(496, 502):
        tire = x in (496, 500)
        b.fill(x, 65, 191, x, 65, 192, INK if tire else slab("polished_deepslate", True))
        b.fill(x, 66, 191, x, 66, 192, DARK if x < 499 else PALE)
    b.fill(495, 67, 191, 498, 67, 191, slab("mud_brick"))
    b.fill(499, 67, 191, 501, 67, 192, "gray_stained_glass")
    b.fill(499, 68, 191, 501, 68, 192, slab("smooth_stone"))
    b.put(501, 66, 191, WHITE)
    b.put(501, 66, 192, FRAME)
    # Fabric sunshade over the stand at the red and green containers.
    # Rig it to the rear of the workbench to leave two clear approach rows.
    b.fill(508, 68, 178, 512, 68, 180, "green_terracotta")
    b.fill(508, 68, 181, 512, 68, 181, "green_wool")
    for x in (508, 512):
        b.fill(x, 65, 178, x, 67, 178, TEAL)
    for x in (509, 511):
        b.put(x, 64, 181, GOLD)
        b.put(x + 1, 64, 182, GOLD)
    # A low tent behind the sandbags. The model has an open case on
    # the ground outside, then a separate L of folding tables inside.
    b.fill(545, 65, 209, 555, 68, 216, AIR)
    b.fill(545, 64, 210, 555, 64, 216, PAVE)
    b.fill(548, 65, 216, 558, 67, 217, AIR)
    b.fill(545, 65, 209, 555, 66, 209, "brown_mushroom_block")
    for z in range(209, 217):
        edge = z in (209, 216)
        y = 67 if edge else 68
        b.fill(548, y, z, 558, y, z, "green_wool" if edge else "green_terracotta")
    for x in (548, 553, 558):
        for z in (209, 216):
            b.fill(x, 65, z, x, 67, z, FRAME)
    b.fill(546, 65, 214, 548, 66, 214, "mud_bricks")
    for x in (546, 548):
        b.put(x, 67, 214, slab("mud_brick"))
    b.fill(544, 65, 214, 545, 65, 214, "mud_bricks")
    b.fill(548, 65, 210, 549, 67, 210, "green_wool")
    b.put(547, 65, 210, BOX)
    b.put(*POINTS["sz3"], WOOD)
    b.fill(549, 65, 215, 553, 65, 215, TRIM)
    b.fill(549, 66, 215, 553, 67, 215, "green_wool")
    b.put(552, 66, 215, BOX)
    b.fill(553, 65, 212, 553, 67, 214, PALE)
    b.fill(549, 65, 214, 552, 65, 214, slab("spruce", top=True))
    b.fill(552, 65, 212, 552, 65, 213, slab("spruce", top=True))
    b.fill(550, 65, 210, 551, 65, 210, WOOD)
    b.put(550, 66, 210, "lantern")
    for z in (211, 214):
        b.fill(554, 65, z, 556, 65, z, "mud_bricks")
        b.put(555, 66, z, slab("mud_brick"))
    b.fill(556, 65, 206, 559, 67, 208, AIR)
    # Folded awning over the equipment table. Approach from the road.
    b.fill(555, 68, 204, 559, 68, 206, "green_wool")
    b.fill(555, 65, 204, 555, 67, 204, FRAME)
    b.fill(559, 65, 204, 559, 67, 204, FRAME)
    b.fill(556, 65, 204, 558, 65, 204, "green_terracotta")
    b.fill(564, 65, 226, 566, 67, 229, AIR)
    # Last cache is at the end of a pallet, between the open container
    # and forklift. Offset the double stack one block from the pickup.
    b.fill(564, 66, 225, 566, 66, 225, AIR)
    b.fill(564, 65, 224, 566, 65, 224, WOOD)
    for x, z in ((566, 225), (567, 225), (567, 226), (567, 227)):
        b.put(x, 65, z, "oxidized_copper")
        if x == 567 and z != 227:
            b.put(x, 66, z, COPPER)
            b.put(x, 67, z, slab("waxed_weathered_cut_copper"))
    # Keep each work surface intact. Widen the passing side around the
    # truck, the west post of the tent and the end of the red container.
    for x, z, u, w in ((540, 212, 543, 216), (544, 212, 548, 213),
                       (551, 204, 554, 206), (552, 206, 557, 207),
                       (559, 222, 562, 227), (561, 226, 565, 227)):
        b.fill(x, 65, z, u, 67, w, AIR)
        b.fill(x, 64, z, u, 64, w, PAVE)


def close_freight_walls(b):
    # The voxel scan has gaps at shallow angles, including an open
    # seam beside the north shutter of shed 2. Back the existing facade
    # on the *inside* of its footprint, retaining doors, trim and glazing.
    shape = warehouse_mask(b.blocks.shape[1:])
    inset = shape.copy()
    for dx in (-1, 1):
        for dz in (-1, 1):
            inset &= np.roll(shape, (dz, dx), (0, 1))
    for z, x in np.argwhere(shape & ~inset):
        blue = x > 620  # both dispatch sheds beside the D3 approach
        for y in range(65, 76):
            if b.at(x, y, z) != AIR:
                continue
            if 71 <= y <= 73:
                material = "gray_stained_glass" if y == 72 else "light_gray_stained_glass"
            elif blue:
                material = "tuff" if y == 65 else "lapis_block"
            else:
                material = "cyan_terracotta" if y == 75 else "smooth_sandstone"
            b.put(x, y, z, material)


def freight_facades(b):
    """Metal cladding, high glazing and real closed roller shutters at both yard fronts."""
    cs, sn = .965926, .258819
    for cx, cz in ((699.76, 356.55), (710.15, 317.8)):
        for x in range(int(cx) - 35, int(cx) + 36):
            for z in range(int(cz) - 23, int(cz) + 24):
                u, v = (x + .5 - cx) * cs + (z + .5 - cz) * sn, (z + .5 - cz) * cs - (x + .5 - cx) * sn
                if abs(u) > 32.95 or abs(v) > 14.65:
                    continue
                # The paired sheds have shallow blue roofs. Retain the
                # measured ridges, purlins and the floor inside the shell.
                for y in (75, 76, 77):
                    if b.at(x, y, z) in (TEAL, "blue_terracotta", "lapis_block", "gray_concrete"):
                        b.put(x, y, z, "light_blue_concrete" if int(u + 33) % 4 else TEAL)
                if abs(v) < 12.6:
                    continue
                for y in range(66, 75):
                    if b.at(x, y, z) not in ("lapis_block", "gray_stained_glass", MIST):
                        continue
                    mat = BLUE if int(u + 33) % 6 == 0 else "lapis_block"
                    if 71 <= y <= 72 and abs(u) < 30 and int(u + 33) % 6:
                        mat = "gray_stained_glass" if y == 71 else MIST
                    b.put(x, y, z, mat)
        # Four six-metre loading bays on each east gable. Fill through
        # the reveal without turning the truck apron into another wall.
        for z in range(round(cz) - 5, round(cz) + 19):
            i = z - round(cz) + 5
            end = int(cx + 32 / cs - (z + .5 - cz) * sn / cs)
            for x in range(end - 2, end + 2):
                if b.at(x, 66, z) not in ("lapis_block", PALE, PAVE, TRIM, TEAL, BLUE):
                    # Trim the old stepped roof skin above the crates.
                    for y in range(67, 72):
                        if b.at(x, y, z) == "lapis_block":
                            b.put(x, y, z, TRIM if b.at(x, 66, z) != AIR else AIR)
                    continue
                b.fill(x, 65, z, x, 71, z, "smooth_stone" if i % 6 else PAVE)
                if i % 6 in (1, 3, 5):
                    b.put(x, 66, z, "gray_stained_glass")
                b.put(x, 72, z, "lapis_block")
    # The three long halls face across the lane, at ninety degrees to
    # the blue loading bays. Mark only shutter material, never an opening.
    for n in range(3):
        cx, cz = 527.5865 + 32.3586 * n, 267.7908 + 8.6706 * n
        for side in (-1, 1):
            mid = round(cx - side * sn * 44.05)
            for x in range(mid - 5, mid + 5):
                end = round(cz + side * 44.05 / cs + (x + .5 - cx) * sn / cs - .5)
                for z in range(end - 2, end + 3):
                    if b.at(x, 66, z) not in (PALE, "smooth_sandstone", TRIM):
                        # At an oblique edge the top of a panel projects
                        # a cell farther than its base. Stop at the lintel.
                        if b.at(x, 66, z) == AIR:
                            for y in range(67, 72):
                                if b.at(x, y, z) == "smooth_sandstone":
                                    b.put(x, y, z, AIR)
                        continue
                    edge = x in (mid - 5, mid + 4)
                    b.fill(x, 65, z, x, 71, z, PAVE if edge else TRIM)
                    if not edge and (x - mid) % 2 == 0:
                        b.put(x, 66, z, "gray_stained_glass")
                    b.put(x, 72, z, PAVE)


def freight_trailer(b):
    # The parked trailer runs diagonally from the south roller door.
    # Keep its footprint, set the pallet load up off the road and expose
    # the windscreen and tyres at the end closest to the shutter.
    for x in range(734, 748):
        for z in range(358, 373):
            if abs((x - 735) - .78 * (z - 359)) > 2.8:
                continue
            if b.at(x, 66, z) not in ("andesite", PALE, PAVE, "black_concrete", TRIM):
                continue
            if z <= 360:
                b.put(x, 65, z, "black_concrete" if z == 360 else TEAL)
                b.put(x, 66, z, WHITE)
                b.put(x, 67, z, "gray_stained_glass")
                b.put(x, 68, z, slab("smooth_stone"))
                if z == 358:
                    b.put(x, 65, z, "cut_sandstone")
            else:
                b.put(x, 65, z, "black_concrete" if z in (364, 365, 369, 370) else DARK)
                b.put(x, 66, z, PAVE)
                b.fill(x, 67, z, x, 68, z, WOOD if z % 3 else "stripped_spruce_wood")
                b.put(x, 69, z, slab("spruce"))


def warehouses(b):
    b.recolor((502, 74, 220), (616, 78, 331), {"gray_concrete": "cyan_terracotta"})
    freight_road(b)
    field_tables(b)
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
    # the running beam. Only a manual push moves the entire 9 x 5 leaf.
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
    freight_pallets(b)
    b.sample("heavy", 495, 268)
    service_bay(b)
    # The metal fence continues on both sides of the electrical closet.
    b.fill(499, 65, 228, 510, 68, 230, AIR)
    b.fill(551, 65, 222, 553, 67, 226, AIR)
    b.fill(551, 65, 222, 556, 67, 223, AIR)
    b.fill(555, 65, 229, 560, 68, 231, AIR)


def service_bay(b):
    # Right turn after the heavy leaf. In front of the BRDM, a low
    # striped concrete block supports the kit. Its aisle runs behind
    # the long barrier, between the nose and the roller shutter.
    b.fill(475, 65, 253, 483, 68, 260, AIR)
    b.fill(475, 64, 253, 483, 64, 260, PAVE)
    b.fill(475, 65, 254, 479, 65, 256, DARK)
    for x in (475, 478):
        for z in (254, 256):
            b.put(x, 65, z, "black_wool")
    b.fill(475, 66, 254, 478, 66, 256, "green_terracotta")
    b.fill(479, 66, 254, 479, 66, 256, stair("mud_brick", "west"))
    b.fill(476, 67, 254, 478, 67, 256, slab("mud_brick"))
    b.fill(478, 67, 255, 478, 67, 256, "black_stained_glass")
    b.fill(477, 67, 255, 477, 68, 255, "green_terracotta")
    b.fill(478, 68, 255, 479, 68, 255, "chain[axis=x]")
    b.lattice(480, 65, 253, 482, 65, 253)
    b.fill(477, 65, 257, 478, 65, 258, "packed_mud")
    b.fill(478, 65, 259, 479, 65, 259, PAVE)
    # The black and white divider faces the approach from the fuel
    # gate, lengthwise across the troop carrier. Kit remains at its
    # southern end. A low western stack leaves the windscreen visible.
    b.fill(480, 65, 255, 480, 65, 257, "packed_mud")
    b.fill(481, 65, 255, 481, 65, 257, TRIM)
    b.put(480, 66, 256, slab("sandstone"))
    b.put(480, 65, 254, slab("sandstone"))
    b.put(481, 65, 254, slab("sandstone"))
    b.put(479, 65, 258, slab("sandstone"))
    # White and black concrete traffic dividers in the outer lane.
    for x in range(486, 493):
        b.put(x, 65, 263, DARK if x % 3 == 0 else PALE)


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
        b.lattice(x, 70, 257, x, 70, 267)
        for i in range(5):
            for z in (252 + i, 272 - i):
                b.fill(x, 65, z, x, 65 + i, z, "iron_bars[north=true,south=true]")
                b.put(x, 65 + i, z, BLUE)
                b.put(x, 66 + i, z, "iron_bars[north=true,south=true]")
        for z in (257, 262, 267):
            b.put(x, 70, z, BLUE)
            b.put(x, 69, z, BLUE)
    b.stairs(365, 64, 252, "south", 5)
    b.stairs(365, 64, 272, "north", 5)
    for z in (257, 267):
        stripe(b, 365, z, 367, z, base=69)
    # Keep the metal wire on the two balustrades, not in the center
    # aisle. The visual and both sides of the slowing strip line up.
    for x in (364, 368):
        for z in (252, 254, 256, 268, 270, 272):
            height = 67 + min(z - 252, 272 - z)
            b.put(x, height, z, "cobweb")
    for z in (251, 273):
        stripe(b, 365, z, 367, z)
    b.put(364, 70, 266, UNLIT)
    b.sample("pipe-stair", 366, 264, 71)


def bund_crossing(b, cx, cz, facing):
    """Two parallel steel flights with a single landing across the bund."""
    dx, dz = DIRECTIONS[facing]
    rail = "iron_bars[east=true,west=true]" if dx else "iron_bars[north=true,south=true]"
    end = "iron_bars[north=true,south=true]" if dx else "iron_bars[east=true,west=true]"

    def pos(i, side):
        return cx + i * dx + side * abs(dz), cz + i * dz + side * abs(dx)

    for side in range(-2, 3):
        for i in range(-4, 2):
            x, z = pos(i, side)
            b.fill(x, 65, z, x, 70, z, AIR)
            b.put(x, 64, z, PAVE)
            if i >= 0:
                b.put(x, 67, z, IRON)
                if i == 1 or abs(side) == 2:
                    b.put(x, 68, z, end if i else rail)
                if side == 0 or i == 0 and abs(side) == 2:
                    b.fill(x, 65, z, x, 66, z, BLUE)
            elif side % 2 == 0 and (i != -4 or not side):
                top = max(65, 68 + i)
                b.fill(x, 65, z, x, top, z, rail)
                b.put(x, top, z, BLUE if i != -4 else GOLD)
                b.put(x, top + 1, z, rail)
    # The two flights face the same way, but each is entered from its
    # own side. Leave a turning bay where the sloping parapet would clip
    # the lower step or trap a player between the two railing posts.
    for side in (-1, 1):
        for k in (2, 3):
            x, z = pos(-4, side * k)
            b.fill(x, 65, z, x, 67, z, AIR)
            b.put(x, 64, z, PAVE)
        x, z = pos(-3, side)
        b.stairs(x, 64, z, facing, 3, width=1, material="polished_deepslate")
        u, w = pos(0, side)
        b.put(u, 67, w, IRON)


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
    # DoorLink 37 sits in the fence at the turn. Keep the fence itself,
    # take out the two protruding stones and give each bend a passing bay.
    b.fill(280, 65, 191, 284, 67, 194, AIR)
    b.fill(281, 68, 192, 283, 68, 192, TEAL)
    b.fill(282, 65, 191, 282, 68, 191, FRAME)
    b.fill(282, 65, 194, 282, 68, 194, FRAME)
    b.fill(282, 68, 191, 282, 68, 194, TEAL)
    b.fill(299, 65, 204, 303, 67, 205, AIR)
    b.fill(269, 65, 186, 270, 67, 190, AIR)
    b.fill(268, 65, 188, 269, 67, 190, AIR)
    for x, z in ((400, 223), (434, 237), (364, 215)):
        drums(b, x, z, n=3, color=TEAL)
    pipe_crossing(b)
    for crossing in BUND_CROSSINGS:
        bund_crossing(b, *crossing)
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
    b.sample("oil-exit", 384, 280)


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
            if x == start and z % 5:
                b.put(x, 68, z, MIST)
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
    # Flush with the jamb: the old pillar blocked the sight line from the
    # striped road to the diagram and caused the adjacent panel to win.
    b.put(268, 66, 149, "smooth_stone")
    b.put(268, 65, 149, IRON)
    # A recessed, readable workbench beside (not on) EP01. Keep the
    # diagram accessible while the pump house itself is locked.
    b.put(269, 65, 149, WOOD)
    b.put(269, 66, 149, "white_carpet")
    b.put(269, 67, 149, "birch_planks")
    b.fill(269, 65, 150, 269, 68, 150, TEAL)
    # Returning from the basin, the foldout and notice can also be
    # read on the cart inside. This is on the other side of EP01.
    b.put(270, 65, 150, "gray_concrete")
    b.put(270, 66, 150, "white_carpet")
    b.fill(264, 69, 146, 270, 72, 148, AIR)
    # Boarded exterior with a glazed, braced gable. Keep the rain cover
    # on the long hall, even across the steps of its diagonal roof.
    b.fill(257, 69, 145, 272, 73, 148, AIR)
    b.fill(258, 69, 148, 271, 69, 148, "light_blue_stained_glass")
    for x in range(258, 272):
        ridge = pitch[min(x - 258, 271 - x)]
        b.put(x, ridge, 148, "cyan_concrete")
        for h in range(69, ridge):
            mat = PAVE if x in (261, 264, 268) else "light_blue_stained_glass"
            b.put(x, h, 148, mat)
            b.put(x, h, 149, mat)
        if x not in (258, 271):
            b.put(x, 68, 148, "cyan_concrete")
    b.fill(260, 65, 149, 260, 67, 149, BLUE)
    b.fill(263, 65, 149, 263, 67, 149, "cyan_concrete")
    b.fill(271, 65, 149, 271, 67, 149, "cyan_concrete")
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
    b.fill(259, 66, 150, 261, 68, 150, WHITE)
    b.fill(260, 66, 150, 261, 66, 150, "red_terracotta")
    b.fill(263, 65, 150, 264, 65, 150, "blue_terracotta")
    b.put(263, 66, 150, "cauldron")
    b.put(264, 66, 150, "heavy_weighted_pressure_plate")
    b.sample("PS-control", 268, 152)
    pump_floor(b)
    pump_windows(b)


def pump_windows(b):
    # Ten narrow frames on the tank side, five with damaged glazing.
    # The first pair above the stair land on staggered wall corners.
    # A half-block slit preserves the shot both ways but excludes even
    # a crawling player. Keep the lintel and the locked stair below it.
    for z in (153, 154, 156, 157, 162, 165, 170, 173, 179, 182, 188, 190):
        x = sump_left(z) + 11
        slit = z <= 157 or z in (162, 165, 179, 188, 190)
        b.put(x, 66, z, slab() if slit else MIST)
        b.put(x, 67, z, MIST)
        if sump_left(z) != sump_left(z - 1):
            # Return the sill around a step too. Leaving this corner
            # open would connect the two cells diagonally at jump height.
            b.put(x + 1, 66, z, slab() if slit else MIST)
            b.put(x + 1, 67, z, MIST)
    b.put(270, 66, 158, slab())
    b.put(270, 67, 158, MIST)
    # Cut the bush back to the sill and restore the opening under the
    # overhead pipe bridge (Y=70) on the approach to the first bund.
    b.recolor((271, 66, 157), (272, 68, 159), {"moss_block": AIR})
    b.recolor((275, 68, 170), (277, 69, 176), {DARK: AIR})


def pump_floor(b):
    # Upper apron Y=65, exposed pump floor Y=63. The wet stair landing
    # is behind a two-wide grille; neither a dry ledge nor a diagonal jump
    # can reach the wet side before the last water layer has been removed.
    (_, _, first), (_, _, last) = SHAFT
    b.fill(249, 61, first - 1, 269, 62, last + 1, TEAL)
    rails = set()
    wet = set()
    for z in range(first, last + 1):
        left, right = sump_span(z)
        wet.update((x, z) for x in range(left, right + 1))
        b.fill(left, 62, z, right, 62, z, "polished_deepslate")
        b.fill(left, 63, z, right, 64, z, WATER)
        b.fill(left, 65, z, right, 68, z, AIR)
        if z % 5 == 0:
            b.fill(left - 1, 69, z, right + 1, 69, z, slab("smooth_stone", top=True))
        if z not in (153, 158, 159, 186, 187, 188):
            b.put(left + 1, 62, z, "waxed_oxidized_copper_grate[waterlogged=true]")
    for x, z in wet:
        for dx in (-1, 0, 1):
            for dz in (-1, 0, 1):
                if (x + dx, z + dz) not in wet:
                    rails.add((x + dx, z + dz))
    for x, z in sorted(rails):
        b.fill(x, 63, z, x, 64, z, TEAL)
        if (x, z) in ((267, 158), (268, 158)):
            continue
        # Full-height stops on the outside of every bend. Keep the hall's
        # white wall intact where the end of a rail butts into the shell.
        if b.at(x, 65, z) == AIR:
            post = z % 5 == 0 or z in (152, 190)
            b.put(x, 65, z, IRON if post else "iron_bars[north=true,south=true]")
        for y in range(66, 70):
            if b.at(x, y, z) == AIR:
                b.put(x, y, z, "barrier")
    for x, z in PUMP_DRIVES:
        b.fill(x, 62, z, x + 2, 62, z, FRAME)
        b.fill(x, 63, z, x + 2, 63, z, TEAL)
        b.put(x, 64, z, "chiseled_copper")
        # A waterloggable slab turns into a source on refill. It then
        # re-floods the basin during the following two-stage drain.
        b.put(x + 1, 64, z, "polished_andesite")
        b.put(x + 2, 64, z, COPPER)
        b.put(x + 2, 65, z, "polished_blackstone_wall")
    # A free-standing safe against the panelled return (not a recess
    # in a bank of iron). The low control cabinet overhangs the floor
    # at its end. Keep two full water layers to drain in the open aisle.
    b.fill(251, 62, 186, 255, 62, 188, "polished_diorite")
    b.fill(251, 63, 186, 251, 65, 189, WHITE)
    b.fill(252, 63, 189, 252, 65, 189, PALE)
    b.put(253, 64, 189, PALE)
    b.put(252, 63, 187, BOX)
    b.fill(250, 66, 189, 256, 67, 189, MIST)
    b.fill(250, 68, 189, 256, 69, 189, FRAME)
    b.fill(267, 62, 155, 268, 64, 158, FRAME)
    b.fill(267, 63, 156, 268, 68, 157, AIR)
    b.fill(267, 65, 153, 268, 68, 155, AIR)
    b.stairs(267, 62, 157, "north", 2, width=2)
    for x in (266, 269):
        b.fill(x, 63, 156, x, 64, 158, TEAL)
        railing(b, x, 155, x, 158)
    b.fill(*ACCESS[0], *ACCESS[1], IRON)
    b.fill(267, 66, 158, 268, 69, 158, "barrier")
    b.put(266, 64, 158, LAMP)
    stripe(b, 267, 155, 268, 155)
    # Two continuous overhead conduits with flanged drops by the motors.
    # They stop outside the wet layers and never occupy either stair lane.
    for z in range(153, 190):
        x = sump_left(z)
        for xx in (x, x + 7):
            mat = TEAL if z % 6 else TRIM
            b.put(xx, 68, z, mat)
            if sump_left(z - 1) != x:
                b.put(xx + 1, 68, z, mat)
        if z % 5 == 0:
            for i in (1, 5, 9, 12):
                b.put(x + i - 2, 69, z, "iron_bars[east=true,west=true]")
        if z % 6 == 3:
            b.fill(x, 66, z, x, 67, z, "chain")
            b.put(x, 65, z, "polished_blackstone_wall")
        if z >= 162 and z % 6 == 1:
            b.fill(x + 7, 66, z, x + 7, 67, z, "chain")
    b.fill(252, 67, 189, 255, 67, 189, TEAL)
    b.fill(255, 65, 189, 255, 67, 189, TEAL)
    b.put(255, 65, 188, "polished_blackstone_wall")
    b.sample("PS-stair", 267, 159, 64)
    b.sample("PS-safe", 253, 187, 64)


def supplies(b):
    for key, (x, y, z) in POINTS.items():
        if key.startswith("ep"):
            b.fill(x, y, z, x, y + 2, z, BLUE)
            b.put(x, y + 1, z, RED if key == FAILURE else GREEN)
            b.put(x, y + 3, z, LAMP if key == FAILURE else UNLIT)
        elif key.startswith("key") or key in ("emergency", "kit"):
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
    close_freight_walls(b)
    freight_facades(b)
    freight_trailer(b)
