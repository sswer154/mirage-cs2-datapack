"""Z01–04. Arrivals, the stores, the passenger hall and the two office wings."""

from kit import (
    awning,
    barricade,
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
    COPPER,
    CRATE,
    DARK,
    GOLD,
    INK,
    IRON,
    LAMP,
    MIST,
    PALE,
    PAVE,
    POST,
    RED,
    RUST,
    TEAK,
    TEAL,
    TRIM,
    WARM,
    WHITE,
    WOOD,
    slab,
    stair,
)


def intake(b):
    hall(b, "INFILTRATION", 546, 206, 26, 26, 74, wall="white_terracotta", band=GOLD)
    gate(b, 546, 219, "west", 4)
    gate(b, 559, 231, "south", 5)
    gate(b, 571, 213, "east", 3)
    awning(b, 554, 231, 12, d=2)
    b.fill(557, 65, 213, 557, 69, 225, WOOD)
    b.fill(557, 67, 214, 557, 68, 224, MIST)
    gate(b, 557, 219, "east", 3, 3)
    for z in (209, 227):
        shelf(b, 549, z, 9)
        desk(b, 563, z, south=z < 220)
    for x in (560, 566):
        for z in (213, 223):
            b.fill(x, 65, z, x + 2, 65, z, "green_terracotta")
            b.put(x + 1, 66, z, "white_carpet")
    b.fill(561, 64, 217, 563, 64, 219, "polished_diorite")
    b.put(562, 64, 218, "chiseled_quartz_block")
    b.put(561, 64, 218, LAMP)
    b.put(563, 64, 218, LAMP)
    b.sample("spawn", 562, 218)
    # Gatehouse with a break between a sliding fence and a barrier rail.
    hall(b, "POST", 518, 200, 14, 18, 71, band=RUST)
    gate(b, 525, 217, "south")
    desk(b, 523, 207)
    yard_fence(b, 518, 178, 518, 199)
    yard_fence(b, 518, 218, 518, 231)
    yard_fence(b, 518, 246, 518, 269)
    b.fill(518, 65, 232, 518, 71, 232, DARK)
    b.fill(518, 65, 245, 518, 71, 245, DARK)
    b.fill(518, 71, 232, 518, 72, 245, TEAL)
    b.fill(518, 71, 236, 518, 71, 241, LAMP)
    for z in range(232, 238):
        b.put(518, 66, z, RED if z % 2 else WHITE)
    truck(b, 526, 220)
    desk(b, 535, 224, width=5)
    stripe(b, 522, 227, 538, 227)
    barricade(b, 541, 214, 9, vertical=True)
    for i, (x, z, w, d) in enumerate(((483, 178, 33, 24), (476, 208, 36, 24), (480, 238, 34, 20)), 1):
        hall(b, f"DEPOT-{i}", x, z, w, d, 75, wall=PALE, band=RUST, vault=True, windows=False)
        gate(b, x + w - 1, z + d // 2, "east", 5)
        gate(b, x, z + d // 2, "west", 4)
        gate(b, x + w - 9, z + d - 1, "south", 4)
        shelf(b, x + 4, z + 3, w - 10)
        for j in range(x + 4, x + w - 12, 7):
            crate(b, j, z + d - 6, n=3, height=2 + i % 2)
            drums(b, j + 3, z + 6, n=2)
        b.fill(x + 2, 64, z + d // 2, x + w - 2, 64, z + d // 2, PAVE)
    tent(b, 503, 153, 11, 14)
    crate(b, 527, 188, n=3)
    barricade(b, 537, 235, 7)
    truck(b, 549, 242, cab=TEAL, flat=True)
    stripe(b, 501, 199, 513, 199)


def armory(b):
    hall(b, "ARMORY", 446, 142, 36, 42, 76, wall=WHITE, band=INK)
    gate(b, 475, 183, "south", 5)
    gate(b, 460, 142, "north", 4)
    gate(b, 481, 165, "east", 4)
    awning(b, 469, 183, 12)
    # Isolate the five-pixel legend from the dark roof band and light the entry.
    b.fill(449, 69, 183, 473, 75, 183, WHITE)
    b.letters("ARMORY", 450, 70, 184, "south", INK)
    b.fill(448, 76, 184, 474, 76, 185, DARK)
    for x in range(449, 474, 5):
        b.put(x, 76, 185, WARM)
    for x in (448, 455, 462, 469):
        b.fill(x, 64, 186, x, 64, 194, WHITE)
        b.fill(x, 64, 186, x + 3, 64, 186, WHITE)
        b.put(x, 65, 186, POST)
        b.put(x, 66, 186, GOLD)
    stripe(b, 473, 188, 477, 189)
    truck(b, 450, 188, body=TEAL, left=False)
    crate(b, 463, 188, n=3)
    drums(b, 460, 191, n=2)
    b.fill(471, 64, 190, 478, 64, 199, TRIM)
    b.rim(454, 65, 152, 472, 70, 173, PALE)
    b.rim(454, 69, 152, 472, 69, 173, DARK)
    b.mezzanine(454, 71, 152, 472, 173, PAVE)
    b.door(472, 65, 166, "east")
    b.put(472, 67, 166, WARM)
    # Personal lockers along the left wall and a bench with the evidence case.
    for z in range(154, 167):
        b.fill(455, 65, z, 455, 67, z, TEAL if z % 3 else IRON)
        b.put(455, 66, z, "barrel[facing=east]")
    desk(b, 456, 169, width=6)
    b.put(457, 66, 169, BOX)
    b.fill(464, 65, 157, 465, 65, 167, TEAK)
    for z in (158, 163, 166):
        b.put(465, 66, z, "stone_pressure_plate")
    for x in (458, 468):
        for z in (156, 164, 171):
            b.ceiling(x, 70, z, True)
    for x in (449, 476):
        for z in (148, 156, 173):
            crate(b, x, z, n=2, height=3)
    b.sample("armory-lockers", 458, 160)
    shelf(b, 450, 180, 15)
    b.fill(434, 65, 122, 449, 68, 122, WHITE)
    b.fill(434, 65, 123, 434, 67, 144, WHITE)
    b.fill(434, 65, 133, 434, 67, 135, AIR)
    for x in range(440, 466, 3):
        b.put(x, 64, 139, "grass_block")
        b.put(x, 65, 139, "short_grass")
        if x % 2:
            b.put(x, 65, 140, "oak_leaves[persistent=true]")
    truck(b, 452, 128, cab=RUST, body=TEAL)
    crate(b, 470, 134, n=3)
    desk(b, 485, 168)
    barricade(b, 439, 148, 7, vertical=True)


def passenger(b):
    hall(b, "MS", 438, 86, 80, 34, 80, wall=WHITE, band=TEAL, glazing=True)
    for x in (451, 474, 506):
        gate(b, x, 119, "south", 5, 5, trim=WHITE)
    for x in (449, 494):
        gate(b, x, 86, "north", 5, 4, trim=BLUE)
    b.fill(466, 72, 120, 482, 78, 120, TEAL)
    b.letters("MS", 470, 73, 121, "south")
    for x in (445, 464, 497):
        awning(b, x, 119, 15)
    # North gallery, balcony above the east lounge, two usable staircases.
    b.mezzanine(439, 72, 87, 516, 94, TRIM)
    b.mezzanine(509, 72, 95, 516, 118, TRIM)
    for x in (443, 458, 478, 496, 514):
        b.fill(x, 65, 93, x, 71, 93, IRON)
    for x, u in ((439, 445), (449, 501), (505, 509)):
        railing(b, x, 94, u, 94, 73)
    railing(b, 509, 95, 509, 118, 73)
    for x in (446, 502):
        b.stairs(x, 64, 102, "north", 8)
        for k in (x - 1, x + 3):
            for i in range(8):
                b.put(k, 66 + i, 102 - i, POST)
                b.put(k, 65 + i, 102 - i, DARK)
    for x in (454, 477, 493):
        desk(b, x, 90, y=73)
        b.ceiling(x, 77, 91, chain=2)
    b.sample("MS-gallery", 481, 92, 74)
    # Baggage conveyors and walk-through security frames.
    for x in range(456, 484, 7):
        b.fill(x, 65, 103, x + 1, 65, 112, INK)
        b.fill(x, 66, 103, x + 1, 66, 112, slab("polished_deepslate"))
        b.put(x, 66, 107, CRATE)
        for j in (x + 2, x + 5):
            b.fill(j, 65, 107, j, 68, 107, IRON)
        b.fill(x + 3, 68, 107, x + 4, 68, 107, LAMP)
        stripe(b, x + 2, 109, x + 5, 109)
    for z in (105, 110, 115):
        for x in (442, 450, 503):
            b.fill(x, 65, z, x + 3, 65, z, stair("quartz", "north"))
    # A small equipment room opens to the security area. The six by two case is flat.
    b.rim(487, 65, 96, 499, 69, 111, PALE)
    b.rim(487, 67, 96, 499, 68, 111, MIST)
    b.fill(487, 70, 96, 499, 70, 111, TEAL)
    gate(b, 487, 104, "west", 3, 3)
    gate(b, 494, 111, "south", 3, 3)
    b.fill(489, 65, 102, 494, 65, 103, TEAK)
    b.fill(489, 65, 99, 492, 65, 100, DARK)
    b.put(491, 66, 99, INK)
    b.put(492, 66, 99, "light_blue_stained_glass")
    b.put(492, 65, 102, BOX)
    b.ceiling(494, 69, 104)
    b.sample("MS-case", 493, 104)
    truck(b, 482, 124, body=RUST)
    barricade(b, 501, 128, 12)
    for z in (93, 110):
        desk(b, 512, z)
    for x in range(440, 515, 9):
        b.fill(x, 64, 114, x + 2, 64, 114, GOLD)


def offices(b):
    hall(b, "D1-D3", 384, 188, 24, 66, 78, wall="white_terracotta", band=COPPER)
    for z in (199, 218, 244):
        gate(b, 407, z, "east", 3, 4)
    gate(b, 394, 188, "north", 3)
    gate(b, 384, 228, "west", 4)
    gate(b, 403, 253, "south", 4)
    for i, z in enumerate((199, 218, 244), 1):
        b.letters(f"D{i}", 408, 71, z + 3, "east", TEAL)
        stripe(b, 409, z - 1, 410, z + 1)
        b.fill(407, 69, z - 4, 411, 69, z + 4, TEAL)
        for j in (z - 4, z + 4):
            b.fill(411, 65, j, 411, 68, j, IRON)
            b.put(408, 67, j, LAMP)
    # Staff floor overlooks the main hall and connects to the rear fire stair.
    b.mezzanine(385, 71, 189, 406, 207, TRIM)
    b.mezzanine(385, 71, 208, 393, 252, TRIM)
    b.mezzanine(394, 71, 234, 406, 252, TRIM)
    b.stairs(398, 64, 214, "north", 7)
    b.stairs(387, 64, 217, "south", 7)
    b.fill(387, 72, 224, 387, 77, 224, AIR)
    railing(b, 393, 208, 393, 233, h=72)
    railing(b, 394, 207, 397, 207, h=72)
    railing(b, 401, 207, 406, 207, h=72)
    railing(b, 394, 234, 406, 234, h=72)
    for z in (194, 202, 237, 247):
        for x in (388, 399):
            desk(b, x, z, y=72)
            b.ceiling(x + 1, 76, z, True, 1)
    for z in (211, 226):
        desk(b, 388, z, y=72)
        b.ceiling(389, 76, z, True, 1)
    b.sample("D1-mezzanine", 398, 198, 73)
    for z in (196, 203, 213, 229):
        desk(b, 392, z)
    shelf(b, 388, 191, 9)
    # The D3 card reader is on the public side of the east-facing threshold.
    b.rim(388, 65, 236, 400, 70, 249, TEAL)
    b.rim(388, 68, 236, 400, 68, 249, MIST)
    b.door(400, 65, 244, "east")
    b.put(400, 67, 244, LAMP)
    b.put(401, 66, 243, BLUE)
    b.fill(389, 64, 237, 399, 64, 248, "green_terracotta")
    b.ceiling(395, 70, 242, True)
    desk(b, 390, 238)
    b.sample("D3", 395, 242)
    for z in (240, 243, 246):
        b.fill(389, 65, z, 391, 65, z, WHITE)
        b.put(389, 66, z, "white_carpet")
    # D4/D5 form the return wing with a connected elbow.
    hall(b, "D4", 392, 262, 22, 34, 76, band=TEAL)
    hall(b, "D5", 392, 296, 42, 14, 75, band=TEAL)
    for t in (295, 296):
        gate(b, 402, t, "south", 7)
    gate(b, 404, 262, "north", 5)
    gate(b, 413, 280, "east", 3)
    gate(b, 392, 280, "west", 3)
    gate(b, 433, 302, "east", 3)
    gate(b, 420, 309, "south", 4)
    b.letters("D4", 414, 70, 279, "east")
    b.letters("D5", 395, 69, 310, "south")
    for z in (268, 283, 291):
        desk(b, 396, z)
        shelf(b, 405, z, 6)
    for x in range(394, 430, 8):
        desk(b, x, 305, south=False)
    b.fill(435, 65, 188, 435, 68, 231, WHITE)
    b.fill(435, 65, 205, 435, 68, 209, AIR)
    for z in (204, 210):
        b.put(435, 68, z, LAMP)
        b.put(435, 67, z, "lime_stained_glass")
        b.put(435, 66, z, AIR)
    b.fill(435, 65, 209, 435, 65, 209, "andesite_slab")
    truck(b, 408, 256, body=TEAL)
    barricade(b, 398, 260, 8)
    tent(b, 440, 252, 12, 14)
    for x in (443, 459, 469):
        tent(b, x, 217, 9, 10)
        barricade(b, x, 232, 6)
    b.fill(416, 65, 282, 416, 67, 290, WHITE)
    b.fill(416, 68, 282, 416, 68, 290, COPPER)
    b.put(416, 68, 284, LAMP)
    crate(b, 448, 275, n=3)
    drums(b, 455, 270)
    for z in (195, 222, 248):
        b.fill(414, 64, z, 435, 64, z + 1, TRIM)


def eastern_quarter(b):
    intake(b)
    armory(b)
    passenger(b)
    offices(b)
