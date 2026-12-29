"""Z05–07. Freight sheds, bunded fuel tanks and the two-level pump station."""

from kit import (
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
from plan import POINTS, SHAFT, TANKS
from world import (
    AIR,
    BLUE,
    BOX,
    COPPER,
    DARK,
    FRAME,
    GOLD,
    GREEN,
    INK,
    IRON,
    LAMP,
    MIST,
    PALE,
    PAVE,
    POST,
    RED,
    TEAL,
    TRIM,
    UNLIT,
    WARM,
    WATER,
    WHITE,
)


def warehouses(b):
    for i, x in enumerate((328, 356), 1):
        hall(
            b,
            f"WH-{i}",
            x,
            144,
            20,
            68,
            79,
            wall=PALE,
            band=BLUE if i == 1 else RED,
            vault=True,
            windows=False,
        )
        for z in (144, 211):
            gate(b, x + 10, z, "south", 7, 6)
        for z in (159, 193):
            gate(b, x, z, "west", 4, 4)
            gate(b, x + 19, z, "east", 4, 4)
        b.letters(f"0{i}", x + 7, 72, 212, "south", BLUE if i == 1 else RED)
        for z in (151, 163, 178, 200):
            for a in (x + 2, x + 13):
                shelf(b, a, z, 5, tall=5)
                if z != 200:
                    crate(b, a, z + 2, n=3, height=3)
                    crate(b, a + 3, z + 3, n=2, height=2)
        for a in (x + 6, x + 13):
            for z in range(146, 207, 7):
                b.fill(a, 64, z, a, 64, z + 4, GOLD)
        desk(b, x + 3, 186)
        # A raised dispatch office with a view along the central aisle.
        b.mezzanine(x + 1, 71, 165, x + 7, 185, DARK)
        b.rim(x + 1, 72, 165, x + 7, 74, 177, MIST)
        b.rim(x + 1, 72, 165, x + 7, 72, 177, TEAL)
        b.fill(x + 1, 75, 165, x + 7, 75, 177, WHITE)
        b.fill(x + 3, 72, 177, x + 5, 74, 177, AIR)
        for z in (166, 176, 185):
            b.fill(x + 7, 65, z, x + 7, 70, z, IRON)
        b.stairs(x + 3, 64, 189, "north", 7)
        railing(b, x + 7, 178, x + 7, 185, 72)
        desk(b, x + 2, 168, y=72)
        b.put(x + 3, 75, 173, LAMP)
        b.sample(f"WH-{i}-office", x + 4, 172, 73)
    tent(b, 306, 146, 16, 18)
    tent(b, 312, 172, 14, 14)
    truck(b, 350, 195, cab=TEAL, flat=True)
    # Loading cage, L-shaped pallet stack, clerk booth and break in the fence.
    yard_fence(b, 379, 153, 379, 181)
    yard_fence(b, 379, 188, 379, 213)
    yard_fence(b, 380, 153, 399, 153)
    for z in range(160, 178, 4):
        crate(b, 381, z, n=3, height=2 + (z // 4) % 2)
    for x in range(384, 396, 4):
        crate(b, x, 176, n=3)
    desk(b, 391, 166)
    drums(b, 394, 167)
    # Oil-yard partition. A full door leaf spans the seven-block opening.
    # Keep all seven charge racks on the warehouse side, wrapping both supply tents.
    yard_fence(b, 315, 105, 315, 145, h=4)
    yard_fence(b, 305, 145, 315, 145, h=4)
    yard_fence(b, 305, 145, 305, 186, h=4)
    yard_fence(b, 305, 186, 315, 186, h=4)
    for z, w in ((186, 188), (196, 218)):
        yard_fence(b, 315, z, 315, w, h=4)
    for z in (188, 196):
        b.fill(314, 65, z, 316, 71, z, FRAME)
        for h in (66, 69):
            b.fill(314, h, z, 316, h, z, GOLD)
        b.put(317, 68, z, RED)
    b.fill(314, 70, 188, 316, 71, 196, FRAME)
    b.fill(315, 65, 189, 315, 69, 195, IRON)
    for z in range(189, 196):
        for y in (65, 69):
            b.put(315, y, z, GOLD if z % 2 else INK)
    b.put(316, 70, 192, WARM)
    stripe(b, 317, 189, 318, 195)
    stripe(b, 312, 189, 313, 195)
    b.letters("SZ1", 317, 72, 197, "east", GOLD)
    b.fill(316, 72, 187, 316, 76, 198, FRAME)
    b.fill(316, 72, 188, 316, 72, 196, FRAME)
    b.sample("SZ1", 317, 192)
    barricade(b, 321, 207, 6)
    drums(b, 320, 205, n=4)


def tank(b, x, z, r, h, i):
    b.tanks.append({"id": i, "center": (x, 64, z), "radius": r, "roof": h})
    b.circle(x, z, r + 0.5, 64, 65, DARK)
    b.circle(x, z, r, 66, h - 1, WHITE, hollow=True)
    for y in (66, h - 3):
        b.circle(x, z, r, y, y, TEAL if i <= 2 else "light_gray_terracotta", hollow=True)
    b.circle(x, z, r, h, h, PALE)
    b.circle(x, z, r - 2, h, h, WHITE)
    b.circle(x, z, 2, h + 1, h + 1, COPPER)
    # Service access, vents and a platform at the top of the ladder.
    c = z - int(r)
    b.fill(x - 1, 65, c, x + 1, h, c, IRON)
    b.fill(x, 65, c - 1, x, h, c - 1, "ladder[facing=north]")
    b.fill(x - 2, h, c, x + 2, h, c + 1, PAVE)
    for a in (x - 2, x + 2):
        b.put(a, h + 1, c, POST)
        b.put(a, h + 2, c, LAMP if i <= 2 and a < x else UNLIT)
    for u in range(x - 3, x + 4):
        b.put(u, 65, z + int(r), GOLD if u % 4 < 2 else INK)
    b.fill(x + 2, h + 1, z, x + 2, h + 2, z, "lightning_rod")
    if i <= 5:
        for y in (h - 6, h - 5):
            b.put(x, y, z + int(r), RED)
        b.fill(x - int(r), 66, z, x - int(r), h - 2, z, COPPER)


def fuel(b):
    for i, args in enumerate(TANKS, 1):
        tank(b, *args, i)
    for x, z, u, w in ((192, 110, 258, 152), (235, 172, 297, 215)):
        for a in (x, u):
            yard_fence(b, a, z, a, w)
        for c in (z, w):
            yard_fence(b, x, c, u, c)
    for a, c, u, w in (
        (260, 120, 312, 120),
        (260, 120, 260, 175),
        (312, 120, 312, 144),
        (303, 144, 312, 144),
        (303, 144, 303, 175),
        (260, 175, 303, 175),
    ):
        yard_fence(b, a, c, u, w)
    for x, z, face in (
        (192, 149, "west"),
        (226, 152, "south"),
        (255, 152, "south"),
        (260, 161, "west"),
        (277, 175, "south"),
        (303, 163, "east"),
        (235, 179, "west"),
        (297, 211, "east"),
    ):
        gate(b, x, z, face, 3, 3)
    # A service platform crosses the wall at the upper corner. Leave a one-block jump.
    b.fill(254, 65, 124, 257, 66, 131, BLUE)
    b.fill(255, 65, 128, 257, 67, 129, AIR)
    b.put(255, 65, 130, "blue_concrete")
    b.fill(258, 66, 128, 260, 69, 129, AIR)
    b.fill(258, 65, 128, 260, 65, 129, PALE)
    # Catwalk with a legal path underneath and a slow web strip on the outer edge.
    b.fill(202, 69, 154, 236, 69, 158, IRON)
    b.fill(204, 69, 156, 234, 69, 156, GOLD)
    for x in (202, 214, 226, 236):
        for z in (154, 158):
            b.fill(x, 65, z, x, 68, z, FRAME)
            if x in (202, 236) and z == 158:
                b.put(x, 68, z, WARM)
    b.stairs(197, 64, 155, "east", 5)
    b.stairs(241, 64, 155, "west", 5)
    for z in (154, 158):
        railing(b, 202, z, 236, z, 70)
    for x in range(206, 235, 4):
        b.put(x, 70, 154, "cobweb")
    # Repeated pipe trestles. All bays are clear at player height.
    for x in range(200, 305, 8):
        b.fill(x, 65, 168, x, 69, 168, DARK)
        b.fill(x, 69, 167, x, 69, 170, IRON)
    for z in (167, 169):
        b.fill(200, 70, z, 304, 70, z, COPPER if z == 169 else "waxed_cut_copper")
        for x in (200, 304):
            b.fill(x, 65, z, x, 70, z, COPPER)
    b.sample("catwalk", 212, 156, 71)
    # A closed two-leaf service bridge crosses the M1 inlet. Keep its fairway clear
    # of piles and route the pump station exit to the inside of the one-way fence.
    b.fill(175, 63, 191, 181, 63, 209, FRAME)
    b.fill(175, 64, 191, 181, 64, 209, IRON)
    for z in (192, 208):
        for x in (175, 181):
            b.fill(x, 54, z, x, 67, z, FRAME)
            b.put(x, 68, z, WARM if (z == 192) == (x == 175) else UNLIT)
            b.put(x, 66, z, GOLD)
    for x in (175, 181):
        railing(b, x, 193, x, 207)
    for z in (193, 200, 207):
        stripe(b, 176, z, 180, z)
    b.sample("M1-crossing", 178, 200)
    # The seven leaves are locally powered only on the fuel side.
    for x in (188, 202, 218, 232, 254, 276, 300):
        b.gates.append((x, 65, 218))
    yard_fence(b, 162, 218, 315, 218)
    yard_fence(b, 162, 207, 162, 218)
    for x, y, z in b.gates:
        b.fill(x - 1, y - 1, z - 2, x + 1, y - 1, z + 2, TRIM)
        b.fill(x, y, z, x, y + 2, z, AIR)
        b.door(x, y, z, "south")
        b.put(x, y, z - 1, "stone_pressure_plate")
        b.put(x, y + 2, z, LAMP if x in (188, 254) else UNLIT)
        for k in (x - 1, x + 1):
            b.fill(k, y, z, k, y + 2, z, DARK)
            b.put(k, y + 1, z, GOLD)
    # Fixed ladders, blue siding and a low loading barrier on the pump approach.
    b.fill(197, 65, 179, 216, 68, 179, BLUE)
    for x in range(198, 218, 4):
        b.fill(x, 65, 179, x, 69, 179, IRON)
    b.fill(205, 65, 179, 208, 67, 179, AIR)
    crate(b, 211, 174, n=3)
    drums(b, 226, 178)
    b.fill(248, 64, 164, 258, 64, 164, TRIM)


def pumps(b):
    hall(b, "PS", 168, 104, 24, 46, 74, wall=BLUE, band=TEAL, trim=DARK)
    gate(b, 191, 114, "east", 4, trim=WHITE)
    gate(b, 188, 149, "south", 3, trim=WHITE)
    gate(b, 168, 112, "west", 3, trim=WHITE)
    b.fill(192, 69, 109, 192, 74, 119, BLUE)
    b.letters("PS", 193, 69, 118, "east")
    b.fill(170, 58, 116, 181, 64, 147, DARK)
    b.fill(171, 59, 117, 180, 69, 146, AIR)
    # Deck, retaining walls and bottom channel. After draining the top four layers
    # a narrow wet gutter remains at Y=59 next to the maintenance path.
    b.fill(171, 59, 117, 180, 64, 146, TEAL)
    b.fill(172, 64, 118, 179, 68, 145, AIR)
    b.fill(*SHAFT[0], *SHAFT[1], WATER)
    b.fill(172, 59, 118, 177, 59, 145, PAVE)
    b.fill(178, 59, 136, 179, 59, 138, PAVE)
    for z in range(119, 145, 5):
        if z in (119, 139):
            b.put(171, 62, z, LAMP)
        if z == 129:
            b.put(180, 62, z, LAMP)
        b.put(171, 65, z, GOLD)
        b.put(180, 65, z, GOLD)
    b.fill(172, 60, 144, 174, 61, 145, IRON)
    b.put(172, 60, 144, BOX)
    for x in (171, 180):
        railing(b, x, 117, x, 146)
    for z in (117, 146):
        railing(b, 172, z, 179, z)
    # Dry stair beside the basin. The lower gate opens only after the water falls.
    b.fill(180, 58, 127, 186, 64, 140, FRAME)
    b.fill(183, 60, 129, 185, 68, 138, AIR)
    b.fill(181, 60, 136, 185, 62, 138, AIR)
    b.fill(180, 60, 136, 180, 62, 138, IRON)
    b.fill(183, 64, 138, 185, 64, 138, TRIM)
    b.stairs(183, 59, 133, "north", 5)
    for z in (130, 133, 137):
        if z == 133:
            b.put(182, 63, z, LAMP)
        else:
            b.put(186, 66 if z == 130 else 63, z, LAMP)
    for x in (182, 186):
        railing(b, x, 129, x, 137)
    railing(b, 183, 138, 185, 138)
    b.sample("PS-stair", 184, 135, 61)
    b.sample("PS-safe", 174, 142, 61)
    # Pump motors and parallel risers above the discharge pit.
    for x in (173, 178, 185):
        b.circle(x, 109, 2, 65, 67, TEAL)
        b.circle(x, 109, 1, 68, 68, IRON)
        b.fill(x, 69, 109, x, 71, 109, COPPER)
        b.fill(x, 72, 109, x, 72, 143, COPPER)
        for z in (114, 128, 142):
            b.fill(x - 1, 71, z, x + 1, 71, z, DARK)
            if (x, z) in ((185, 114), (178, 142)):
                b.put(x, 70, z, LAMP)
            b.put(x, 73, z, IRON)
    b.fill(183, 65, 120, 186, 66, 120, TEAL)
    b.put(184, 66, 120, "chiseled_copper")
    b.put(184, 67, 120, "lever[face=floor,facing=north]")
    b.put(185, 66, 120, RED)
    desk(b, 185, 144)
    b.ceiling(189, 69, 134, chain=3)
    stripe(b, 182, 126, 186, 126)


def supplies(b):
    for key, (x, y, z) in POINTS.items():
        if key.startswith("ep"):
            b.fill(x, y, z, x, y + 2, z, BLUE)
            b.put(x, y + 1, z, RED if key == "ep5" else GREEN)
            b.put(x, y + 3, z, LAMP if key == "ep5" else UNLIT)
        if key.startswith(("key", "sz")) or key in ("emergency", "kit"):
            b.put(x, y, z, BOX)
            b.put(x, y - 1, z, GOLD)
            b.put(x, y + 1, z, AIR)
    # Only service-colored props mark supplies. The schematic never contains inventory data.
    for x, z in ((510, 195), (485, 168), (507, 222), (326, 205), (536, 225)):
        b.put(x, 65, z, "green_terracotta")


def industrial_quarter(b):
    warehouses(b)
    fuel(b)
    pumps(b)
    supplies(b)
