"""One-metre block drawing and the construction register. No proprietary runtime dependencies.

block-plan.npz is the static, unplayed Minecraft underlay. It is already in our block
palette, with disconnected decoration removed, thin cables braced, port pavement made
walkable and water filled. It contains no glTF nodes, source vertices, UVs or textures.
Keep the interactable areas, doors and route rules in the Python passes below it.
"""

from pathlib import Path

import numpy as np
from plan import QUAY_CRANES, TANKS
from world import HIGH, LOW, WARM, WHITE, D, W

DRAWING = Path(__file__).with_name("block-plan.npz")
# Envelopes in the world grid, not collision boxes. The entrance, interior passages
# and the public vs service wings are described by their actual placed blocks.
SITES = [
    ("INFILTRATION", 898, 345, 945, 385, 78),
    ("EAST-HANGAR", 883, 404, 943, 435, 77),
    ("CHECKPOINT-N", 782, 250, 866, 295, 79),
    ("CHECKPOINT-S", 769, 298, 853, 343, 79),
    ("CUSTOMS", 814, 360, 879, 383, 81),
    ("EAST-TRANSFER", 753, 341, 802, 380, 77),
    ("SUBSTATION", 868, 265, 909, 293, 77),
    ("MS", 720, 154, 834, 216, 86),
    ("OFFICE", 723, 237, 754, 291, 84),
    ("ARMORY", 747, 257, 762, 273, 69),
    ("D1-D3", 600, 290, 664, 376, 86),
    ("D3", 618, 338, 646, 376, 76),
    ("D-CANOPY", 604, 341, 648, 435, 76),
    ("D4-D5", 617, 420, 680, 496, 78),
    ("DISPATCH-N", 675, 296, 744, 339, 77),
    ("DISPATCH-S", 665, 334, 734, 378, 77),
    ("FREIGHT-1", 503, 221, 551, 313, 78),
    ("FREIGHT-2", 535, 230, 584, 322, 78),
    ("FREIGHT-3", 567, 239, 616, 331, 78),
    ("OIL-OFFICE", 473, 222, 502, 254, 80),
    ("FIRE", 474, 194, 490, 216, 72),
    ("PS", 247, 146, 272, 195, 73),
    ("M2-COLD", 67, 316, 95, 359, 77),
    ("M2-BAY-1", 298, 329, 312, 367, 73),
    ("M2-BAY-2", 317, 329, 330, 367, 73),
    ("M1-TRANSFER", 339, 333, 419, 358, 79),
    ("CANOPY-1", 91, 434, 191, 479, 87),
    ("CANOPY-2", 91, 480, 130, 520, 87),
    ("EVAC", 73, 550, 79, 552, 67),
]
# Lengths are along the ship rather than its axis-aligned bounding rectangle.
FLEET = [
    ("B1", (652, 138), (269, 35), 62, "freight"),
    ("L3", (126, 571), (325, 571), 43, "freight"),
    ("L1", (460, 554), (657, 586), 36, "freight"),
    ("F1", (153, 87), (255, 115), 16, "barge"),
    ("M1", (317, 292), (209, 292), 16, "barge"),
    ("S2", (863, 492), (755, 492), 16, "barge"),
    ("S1", (900, 490), (934, 485), 11, "tug"),
    ("T1", (834, 166), (850, 107), 13, "patrol"),
    ("T3", (750, 87), (739, 127), 11, "tug"),
    ("PS-service", (340, 261), (288, 233), 13, "patrol"),
    ("T9", (291, 677), (347, 677), 23, "hover"),
]


# Centres of the open lattice masts. Bracing is restricted to the tower's
# footprint, including at the check station where several walls are also white.
MASTS = (
    (873, 399),
    (787, 399),
    (740, 399),
    (672, 238),
    (749, 309),
    (562, 330),
    (684, 291),
    (587, 238),
    (664, 370),
    (555, 229),
    (530, 321),
    (619, 245),
    (703, 380),
    (594, 339),
    (430, 283),
    (440, 247),
    (414, 260),
    (394, 255),
    (378, 230),
    (368, 266),
    (389, 217),
    (359, 170),
    (276, 187),
    (323, 160),
    (349, 207),
    (399, 181),
    (286, 151),
    (313, 197),
    (465, 334),
    (403, 287),
    (402, 317),
    (434, 296),
    (433, 325),
    (371, 279),
    (365, 307),
    (471, 306),
    (55, 466),
    (623, 529),
    (99, 309),
    (294, 366),
    (339, 366),
    (132, 366),
    (421, 366),
    (247, 366),
    (54, 397),
    (53, 309),
    (1034, 612),
    (1001, 558),
)


def towers(b):
    """Preserve each taper and its existing cap, replacing the solid tower infill."""
    for x, z in MASTS:
        for u in range(x - 1, x + 2):
            for w in range(z - 1, z + 2):
                white = [y for y in range(68, 92) if b.at(u, y, w) == WHITE]
                if len(white) < 4:
                    continue
                cap = max(white)
                for y in white:
                    if y == cap and (u, w) == (x, z):
                        continue
                    if y % 4:
                        material = "iron_bars"
                    else:
                        material = (
                            "iron_bars[east=true,west=true]"
                            if (y // 4) % 2
                            else "iron_bars[north=true,south=true]"
                        )
                    b.put(u, y, w, material)


def foundation(b):
    with np.load(DRAWING, allow_pickle=False) as d:
        volume = d["grid"]
        palette = d["palette"].tolist()
        assert volume.shape == (HIGH - LOW + 1, D, W) and volume.dtype == np.uint8
        assert palette[0] == "air" and volume.max() < len(palette)
        for index, state in enumerate(palette):
            assert b.code(state) == index
        b.blocks[:] = volume
        towers(b)
        b.base_palette = set(b.palette)
        b.containers = d["boxes"].tolist()
        b.wagons = d["wagons"].tolist()
        b.loaders = d["loaders"].tolist()
        for record in d["cranes"]:
            kind = str(record[0])
            x, y, z, top, left, front, right, back = map(int, record[1:])
            b.cranes.append(
                {"type": kind, "center": (x, y, z), "top": top, "bodyXZ": (left, front, right, back)}
            )
    for name, x, z, u, w, roof in SITES:
        b.site(name, x, z, u - x + 1, w - z + 1, roof)
        if name.startswith("FREIGHT-") or name == "DISPATCH-S":
            b.sites[-1]["access"] = "sealed"
    for berth, stern, bow, beam, kind in FLEET:
        length = round(((stern[0] - bow[0]) ** 2 + (stern[1] - bow[1]) ** 2) ** 0.5) + 1
        b.ships.append(
            {"berth": berth, "stern": stern, "bow": bow, "length": length, "beam": beam, "kind": kind}
        )
    for i, (x, z, d, h) in enumerate(TANKS, 1):
        status = {4: "framing", 5: "foundation", 6: "partial"}.get(i, "tank")
        b.tanks.append({"id": i, "center": [x, 65, z], "diameter": d, "roof": h, "status": status})
    # Mast obstruction lights at the actual paired tips of each quay crane.
    for x in QUAY_CRANES:
        for col in (x - 3, x + 3):
            assert b.at(col, 144, 526) != "air"
            b.put(col, 144, 526, WARM)
