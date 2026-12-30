"""Small integer drawing primitives for the Terminal construction plan (x, y, z)."""

from __future__ import annotations

import math

import numpy as np

W, D, LOW, HIGH = 1056, 736, 52, 145
DECK = 64
ANCHOR = (910, DECK + 1, 375)

AIR, WATER = "air", "water[level=0]"
PAVE, TRIM, ROAD = "polished_andesite", "smooth_stone", "gray_concrete"
DARK, FRAME = "polished_deepslate", "deepslate_tiles"
PALE, WHITE, INK = "light_gray_concrete", "white_concrete", "black_concrete"
MIST, GLASS = "light_gray_stained_glass", "cyan_stained_glass"
BLUE, TEAL = "blue_concrete", "cyan_terracotta"
GOLD, RED, GREEN = "yellow_concrete", "red_concrete", "lime_concrete"
IRON, COPPER = "iron_block", "waxed_weathered_cut_copper"
WOOD, CRATE, TEAK = "spruce_planks", "stripped_spruce_log", "dark_oak_planks"
LAMP, WARM = "sea_lantern", "ochre_froglight"
UNLIT = "redstone_lamp[lit=false]"
NET, BOX = "iron_bars", "barrel[facing=up]"
HATCH = "iron_trapdoor[half=top]"
DIRECTIONS = {"east": (1, 0), "west": (-1, 0), "north": (0, -1), "south": (0, 1)}


def state(name, **props):
    suffix = ",".join(f"{k}={str(v).lower()}" for k, v in sorted(props.items()))
    return name + "[" + suffix + "]" if suffix else name


def stair(name="polished_andesite", facing="east", top=False):
    return state(name + "_stairs", facing=facing, half="top" if top else "bottom")


def slab(name="smooth_stone", top=False):
    return state(name + "_slab", type="top" if top else "bottom")


def polygon(points):
    """Cell centers inside the quay outline. Integer vertices, x and z in block units."""
    z, x = np.ogrid[0.5:D:1.0, 0.5:W:1.0]
    inside = np.zeros((D, W), bool)
    for (a, b), (c, d) in zip(points, points[1:] + points[:1]):
        if b != d:
            inside ^= ((z > b) != (z > d)) & (x < a + (z - b) * ((c - a) / (d - b)))
    return inside


class Port:
    def __init__(self):
        self.blocks = np.zeros((HIGH - LOW + 1, D, W), np.uint16)
        self.palette = ["minecraft:air"]
        self.ids = {AIR: 0}
        self.sites = []
        self.sign_pixels = []
        self.placards = {}
        self.steps = []
        self.doors = []
        self.lighting = []
        self.tanks = []
        self.ships = []
        self.cranes = []
        self.gates = []
        self.containers = []
        self.wagons = []
        self.loaders = []

    def code(self, block):
        if block not in self.ids:
            self.ids[block] = len(self.palette)
            self.palette.append("minecraft:" + block)
        return self.ids[block]

    def at(self, x, y, z):
        return self.palette[self.blocks[y - LOW, z, x]][10:]

    def put(self, x, y, z, block):
        if not (0 <= x < W and LOW <= y <= HIGH and 0 <= z < D):
            raise IndexError((x, y, z, block))
        self.blocks[y - LOW, z, x] = self.code(block)

    def fill(self, x, y, z, u, v, w, block):
        if not (0 <= x <= u < W and LOW <= y <= v <= HIGH and 0 <= z <= w < D):
            raise ValueError((x, y, z, u, v, w, block))
        self.blocks[y - LOW : v - LOW + 1, z : w + 1, x : u + 1] = self.code(block)

    def recolor(self, start, end, replacements):
        """Remap the specified materials together, without repainting other parts of the port."""
        x, y, z = start
        u, v, w = end
        if not (0 <= x <= u < W and LOW <= y <= v <= HIGH and 0 <= z <= w < D):
            raise ValueError((start, end))
        view = self.blocks[y - LOW : v - LOW + 1, z : w + 1, x : u + 1]
        lut = np.arange(len(self.palette), dtype=self.blocks.dtype)
        for source, target in replacements.items():
            lut[self.ids[source]] = self.code(target)
        view[:] = lut[view]

    def posts(self, xz, low, high, block):
        for x, z in xz:
            self.fill(x, low, z, x, high, z, block)

    def rim(self, x, y, z, u, v, w, block):
        for i in (x, u):
            self.fill(i, y, z, i, v, w, block)
        for j in (z, w):
            self.fill(x, y, j, u, v, j, block)

    def circle(self, x, z, r, y, top, block, *, hollow=False):
        n = math.ceil(r)
        a, b = np.ogrid[-n : n + 1, -n : n + 1]
        dist = a * a + b * b
        hit = dist <= r * r
        if hollow:
            hit &= dist > (r - 1.25) ** 2
        self.blocks[y - LOW : top - LOW + 1, z - n : z + n + 1, x - n : x + n + 1][:, hit] = self.code(
            block
        )

    def door(self, x, y, z, facing, kind="iron", hinge="left"):
        for h, half in enumerate(("lower", "upper")):
            self.put(x, y + h, z, state(kind + "_door", facing=facing, half=half, hinge=hinge))
        self.doors.append((x, y, z))

    def stairs(self, x, y, z, facing, n, width=3, material="polished_andesite"):
        """Start and landing at floor-block heights y and y+n, leave a clear headwell."""
        a, b = DIRECTIONS[facing]
        end = (x + a * n, y + n, z + b * n)
        self.steps.append(
            {"start": (x - a, y + 1, z - b), "end": (end[0], end[1] + 1, end[2]), "width": width}
        )
        for i in range(n):
            for j in range(width):
                u, v, w = x + a * i + abs(b) * j, y + i + 1, z + b * i + abs(a) * j
                self.fill(u, v + 1, w, u, v + 3, w, AIR)
                if i:
                    self.put(u, v - 1, w, DARK)
                self.put(u, v, w, stair(material, facing))
        for j in range(width):
            self.put(end[0] + abs(b) * j, end[1], end[2] + abs(a) * j, PAVE)
        return end

    def ceiling(self, x, y, z, warm=False, chain=0):
        if chain:
            self.fill(x, y + 1, z, x, y + chain, z, "chain")
        self.put(x, y, z, WARM if warm else LAMP)
        self.put(x, y - 1, z, HATCH)

    def site(self, key, x, z, w, d, roof, *, floor=DECK):
        self.sites.append({"id": key, "min": (x, floor, z), "max": (x + w - 1, roof, z + d - 1)})

    def sample(self, name, x, z, y=66):
        self.lighting.append({"id": name, "eye": (x, y, z)})

    def lattice(self, x, y, z, u, v, w, material=NET):
        """Horizontal connections are intentional, including for a static WorldEdit paste."""
        if x != u and z != w:
            raise ValueError("not a straight railing")
        block = (
            state(material, east=True, west=True) if x != u else state(material, north=True, south=True)
        )
        self.fill(x, y, z, u, v, w, block)

    def letters(self, text, x, y, z, face, ink=WHITE):
        """Three-by-five wayfinding on a facade. The point is its lower left, seen head-on."""
        a, b = DIRECTIONS[face]
        for k, ch in enumerate(text):
            for j, row in enumerate(LETTERS[ch]):
                for i in range(3):
                    if int(row) & (4 >> i):
                        u, h, w = x + b * (k * 4 + i), y + 4 - j, z - a * (k * 4 + i)
                        self.put(u, h, w, ink)
                        self.sign_pixels.append((text, (u, h, w), (u + a, h, w + b), ink))


LETTERS = {
    "A": "25755",
    "B": "65656",
    "C": "34443",
    "D": "65556",
    "E": "74647",
    "F": "74644",
    "G": "34553",
    "H": "55755",
    "I": "72227",
    "K": "55655",
    "L": "44447",
    "M": "57755",
    "N": "57775",
    "O": "25552",
    "P": "65644",
    "R": "65655",
    "S": "34216",
    "T": "72222",
    "U": "55557",
    "V": "55552",
    "W": "55775",
    "X": "55255",
    "Y": "55222",
    "Z": "71247",
    "0": "75557",
    "1": "26227",
    "2": "61247",
    "3": "61216",
    "4": "55711",
    "5": "74616",
    "6": "34757",
    "7": "71122",
    "8": "75757",
    "9": "75711",
    " ": "00000",
}
