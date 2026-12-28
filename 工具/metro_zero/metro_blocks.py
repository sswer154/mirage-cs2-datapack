"""Metro Zero | deterministic Java 1.21.1 static block build. No world access."""

import argparse
import hashlib
import json
import math
import sys
from pathlib import Path

import numpy as np
from layout import D, P, R, gates, landings, links, plan, spawns, widths

OUTPUT = Path.cwd()
from metro_schem import read_schem, write_schem

x0, y0, z0 = plan["origin"]
W, H, L = plan["size"]
v = np.zeros((H, L, W), dtype=np.uint16)
cut = np.full((L, W), -8, dtype=np.int16)
items = []
names = {}
rgb = []
# Colors approximate material midtones for the independent offline model.
colors = dict(
    lever="9a8872",
    air="000000",
    white_concrete="d9e2e0",
    white_terracotta="d5b8a5",
    light_gray_concrete="828680",
    gray_concrete="3c4047",
    black_concrete="20252a",
    cyan_concrete="107685",
    cyan_terracotta="586669",
    warped_planks="267c79",
    warped_stem="3d7776",
    prismarine="68a09a",
    prismarine_bricks="69ada2",
    dark_prismarine="225255",
    warped_wart_block="147776",
    waxed_oxidized_cut_copper="53a389",
    waxed_oxidized_copper="58a58e",
    waxed_weathered_copper="7e9f79",
    waxed_weathered_cut_copper="7d9f7f",
    waxed_cut_copper="c76942",
    waxed_exposed_cut_copper="ae8065",
    waxed_oxidized_copper_grate="459686",
    waxed_copper_grate="ae6445",
    yellow_concrete="f8b624",
    orange_concrete="e76716",
    red_concrete="aa3828",
    blue_concrete="364787",
    light_blue_concrete="3ca0c6",
    lime_concrete="72ae1e",
    green_concrete="455c2b",
    emerald_block="3bd381",
    iron_block="c4cdd1",
    smooth_quartz="e8e4dd",
    quartz_block="eae3d5",
    quartz_pillar="e0dcd2",
    quartz_bricks="ddd7cc",
    smooth_stone="a2a8aa",
    polished_andesite="929a99",
    andesite="838589",
    polished_diorite="c7c8c5",
    deepslate_tiles="33333c",
    deepslate_bricks="464751",
    polished_deepslate="4a4f56",
    deepslate="464a52",
    polished_blackstone="3c3546",
    polished_blackstone_bricks="353241",
    blackstone="332b38",
    basalt="535360",
    polished_basalt="696a6e",
    tuff_bricks="656965",
    polished_tuff="737a77",
    light_gray_terracotta="968079",
    stone_bricks="80827d",
    cracked_stone_bricks="737875",
    stone="75787a",
    gray_terracotta="3c3130",
    glass="c1e1e6",
    cyan_stained_glass="4196a3",
    light_blue_stained_glass="77bbdf",
    tinted_glass="37465b",
    gray_stained_glass="424e5a",
    black_stained_glass="222c3b",
    lime_stained_glass="84be43",
    orange_stained_glass="dc8024",
    red_stained_glass="d12924",
    white_stained_glass="dce7ea",
    sea_lantern="acfff3",
    shroomlight="ffac54",
    glowstone="ffd278",
    ochre_froglight="ffdc85",
    pearlescent_froglight="fbe1ef",
    verdant_froglight="c7faba",
    magma_block="b94215",
    redstone_block="d61a17",
    nether_wart_block="710f1e",
    crimson_hyphae="6a152f",
    crimson_nylium="831b25",
    nether_bricks="421e2b",
    red_nether_bricks="69202a",
    crying_obsidian="422766",
    obsidian="211f31",
    gilded_blackstone="443439",
    iron_bars="899598",
    chain="495360",
    copper_block="c66841",
    end_rod="e7ffda",
    rail="888681",
    lantern="f19e3e",
    soul_lantern="65efec",
    scaffolding="ba8c46",
    light="fafceb",
    barrier="aa0000",
    waxed_copper_block="bc653c",
    smooth_sandstone="dfd2ac",
    polished_granite="a27262",
    chiseled_quartz_block="d6cebe",
    chiseled_tuff="747976",
    chiseled_tuff_bricks="777a72",
    polished_blackstone_pressure_plate="35313a",
    diamond_block="50e4e0",
    dark_oak_planks="563b27",
    spruce_planks="866540",
    stripped_spruce_log="826442",
    acacia_planks="ac5837",
    honeycomb_block="e09e22",
    dried_kelp_block="374835",
    clay="a7b2bd",
    packed_mud="966e52",
    water="326c7e",
    chiseled_deepslate="494550",
    snow_block="e9f0f1",
    black_wool="222325",
    moss_block="5f7139",
    lapis_block="2a4795",
    amethyst_block="8368ab",
    green_stained_glass="446c36",
    gold_block="ecc239",
    chiseled_polished_blackstone="383240",
    target="d9af80",
    copper_bulb="ab6848",
    waxed_oxidized_copper_bulb="55998b",
    redstone_lamp="67462a",
    lightning_rod="ba744a",
    stripped_warped_stem="338384",
    stripped_dark_oak_log="4c3825",
    coal_block="212227",
    iron_trapdoor="b7c3c1",
    heavy_weighted_pressure_plate="c1c9cf",
    light_weighted_pressure_plate="e1b643",
)


def register(name):
    if name in names:
        return names[name]
    base = name.split("[")[0]
    if base.endswith("_stairs") or base.endswith("_slab"):
        base = base.rsplit("_", 1)[0]
        if base not in colors and base + "s" in colors:
            base += "s"
    i = len(items)
    names[name] = i
    items.append("minecraft:" + name)
    rgb.append("#" + colors[base])
    return i


register("air")
# aliases for repeated materials
IV = "smooth_quartz"
PE = "quartz_bricks"
WH = "white_concrete"
LG = "light_gray_concrete"
FO = "polished_andesite"
DD = "polished_deepslate"
GRAPH = "gray_concrete"
DK = "deepslate_tiles"
BL = "black_concrete"
TE = "cyan_concrete"
SEA = "sea_lantern"
GOLD = "ochre_froglight"
AM = "yellow_concrete"
OR = "orange_concrete"
CU = "waxed_oxidized_cut_copper"
IR = "iron_block"
GL = "cyan_stained_glass"
DARK = "black_stained_glass"
WINE = "nether_wart_block"
EMBER = "redstone_block"


def box(x, y, z, X, Y, Z, m):
    if X < x:
        x, X = X, x
    if Y < y:
        y, Y = Y, y
    if Z < z:
        z, Z = Z, z
    assert x >= x0 and X < x0 + W and z >= z0 and Z < z0 + L and y >= y0 and Y < y0 + H, (x, y, z, X, Y, Z, m)
    v[y - y0 : Y + 1 - y0, z - z0 : Z + 1 - z0, x - x0 : X + 1 - x0] = register(m)


def b(x, y, z, m):
    assert x0 <= x < x0 + W and y0 <= y < y0 + H and z0 <= z < z0 + L, (x, y, z, m)
    v[y - y0, z - z0, x - x0] = register(m)


def col(x, y, z, n, m):
    box(x, y, z, x, y + n - 1, z, m)


def plane(x, y, z, X, Z, m):
    box(x, y, z, X, y, Z, m)


def air(x, y, z, X, Y, Z):
    box(x, y, z, X, Y, Z, "air")


def wall(x, z, X, Z, y, h, m):
    box(x, y, z, X, y + h - 1, Z, m)


def at(x, y, z):
    return items[int(v[y - y0, z - z0, x - x0])].split(":", 1)[1]


def clamp(x, a, b):
    return min(b, max(a, x))


def circle(x, y, z, r, m, inner=0):
    for i in range(-math.ceil(r), math.ceil(r) + 1):
        for j in range(-math.ceil(r), math.ceil(r) + 1):
            if inner**2 <= i * i + j * j <= r * r:
                b(x + i, y, z + j, m)


def border(x, z, X, Z, y, h, m):
    wall(x, z, X, z, y, h, m)
    wall(x, Z, X, Z, y, h, m)
    wall(x, z, x, Z, y, h, m)
    wall(X, z, X, Z, y, h, m)


def cutrect(x, z, X, Z, y):
    cut[z - z0 : Z - z0 + 1, x - x0 : X - x0 + 1] = y + 4


def orient(d):
    return {"e": (1, 0), "w": (-1, 0), "s": (0, 1), "n": (0, -1)}[d]


def bars(axis):
    return (
        "iron_bars["
        + ",".join(
            side + "=" + ("true" if (side in ("east", "west")) == (axis == "x") else "false")
            for side in ("east", "north", "south", "west")
        )
        + "]"
    )


def arrow(x, y, z, d, mat=IV):
    dx, dz = orient(d)
    for i in range(-2, 3):
        px = x - abs(i) * dx - i * dz
        pz = z - abs(i) * dz + i * dx
        b(px, y - 1, pz, mat)
        if i == 0:
            b(px - dx, y - 1, pz - dz, mat)


def ramp(label, a, b_):
    x, y, z = a
    X, Y, Z = b_
    if y < Y:
        x, X, y, Y, z, Z = X, x, Y, y, Z, z
    span = y - Y
    dx = (X - x) // (span + 1)
    dz = (Z - z) // (span + 1)
    r = widths[label] // 2
    assert abs(dx) + abs(dz) == 1
    facing = {(-1, 0): "east", (1, 0): "west", (0, 1): "north", (0, -1): "south"}[(dx, dz)]
    for i in range(1, span + 1):
        f = y - i + 1
        for j in range(-r - 1, r + 2):
            m = x + i * dx - j * dz
            n = z + i * dz + j * dx
            cutrect(m, n, m, n, f)
            if abs(j) > r:
                col(m, f - 4, n, 11, DK)
                b(m, f + 1, n, AM)
                b(m, f + 3, n, SEA if i % 3 == 1 else TE)
            else:
                col(m, f - 4, n, 3, DD)
                b(
                    m,
                    f - 1,
                    n,
                    ("polished_deepslate" if abs(j) == r else "polished_andesite")
                    + "_stairs[facing="
                    + facing
                    + ",half=bottom,shape=straight,waterlogged=false]",
                )
                air(m, f, n, m, f + 5, n)
                b(m, f + 6, n, DD)
                if i in (1, span):
                    b(m, f + 5, n, GOLD if abs(j) == r else DK)


def clad(k):
    if k in ("street", "square"):
        return IV, TE, LG
    if k in ("incubator", "reactor"):
        return DD, "red_nether_bricks", DK
    if k in ("pump", "filter", "locks", "service"):
        return LG, CU, DD
    if k in ("depot", "siding", "freight", "substation"):
        return "smooth_stone", AM, DD
    if k in safe:
        return WH, TE, FO
    return PE, TE, "smooth_stone"


safe = ["start", "shop", "midSafe", "pitSafe", "drainSafe", "quarantine", "lastSafe"]


def shell(k, room):
    x, z, X, Z, y, h = room
    t = y + h
    base, band, floor = clad(k)
    cutrect(x, z, X, Z, y)
    box(x, y - 3, z, X, y - 2, Z, DK)
    plane(x, y - 1, z, X, Z, floor)
    border(x, z, X, Z, y, h, base)
    border(x, z, X, Z, y, 2, GRAPH)
    border(x, z, X, Z, y + 2, 2, band)
    border(x, z, X, Z, t - 1, 1, DK)
    border(x + 1, z + 1, X - 1, Z - 1, y - 1, 1, GRAPH)
    if k not in ("street", "square"):
        plane(x, t, z, X, Z, GRAPH)
        for i in range(x + 4, X - 2, 9):
            for j in range(z + 4, Z - 2, 9):
                plane(i - 1, t, j, i + 1, j, SEA)
    else:
        # The street roof is a safety canopy high above the skyline.
        plane(x, t, z, X, Z, "barrier")


def passage(info):
    k, x, z, X, Z, y, h = info
    # End caps extend into the chamber, never blocking an adjacent ramp.
    ew = (
        (X - x >= Z - z)
        if k not in ("power", "cohort", "last", "lower", "zero", "riser", "descent", "stores", "intro", "dam")
        else k != "dam"
    )
    if k.startswith("service_") or k in ("tunnel", "yard"):
        ew = False
    cutrect(x, z, X, Z, y)
    if ew:
        for j in (z - 1, Z + 1):
            wall(x, j, X, j, y - 2, h + 3, DD)
            plane(x, y + 2, j, X, j, TE)
        for i in range(x + 1, X, 4):
            b(i, y + 1, z - 1, SEA)
            b(i, y + 1, Z + 1, SEA)
    else:
        for i in (x - 1, X + 1):
            wall(i, z, i, Z, y - 2, h + 3, DD)
            plane(i, y + 2, z, i, Z, TE)
        for j in range(z + 1, Z, 4):
            b(x - 1, y + 1, j, SEA)
            b(X + 1, y + 1, j, SEA)
    box(x, y - 3, z, X, y - 1, Z, DD)
    plane(x, y - 1, z, X, Z, FO)
    air(x, y, z, X, y + h - 1, Z)
    plane(x, y + h, z, X, Z, GRAPH)
    if ew:
        for i in range(x + 1, X, 5):
            plane(i, y + h, z + 1, i, Z - 1, SEA)
        for j in (z, Z):
            plane(x, y - 1, j, X, j, AM)
    else:
        for j in range(z + 1, Z, 5):
            plane(x + 1, y + h, j, X - 1, j, SEA)
        for i in (x, X):
            plane(i, y - 1, z, i, Z, AM)


def flume(detail):
    # Single continuous dry route on either bank, four transverse bridges. The culvert
    # is a sealed reservoir: dark water under glass and a continuous edge parapet.
    fp = -12
    pts = D["spine"]
    main = {}
    edges = set()
    wet = set()
    lanes = set()
    for x in range(12, 197):
        for z in range(134, 188):
            if z < 137 and x < 36:
                continue
            if x > 192:
                continue
            near = 1000
            side = 0.0
            for aa, bb in zip(pts, pts[1:]):
                u, w = bb[0] - aa[0], bb[1] - aa[1]
                a, c = x - aa[0], z - aa[1]
                t = clamp((a * u + c * w) / (u * u + w * w), 0.0, 1.0)
                dist = math.hypot(a - u * t, c - w * t)
                if dist < near:
                    near = dist
                    side = (-1 if a * w - u * c > 0 else 1) * dist
            if near <= 10.5:
                main[x, z] = side
    for x, z in main:
        for dx in (-1, 0, 1):
            for dz in (-1, 0, 1):
                if (x + dx, z + dz) not in main:
                    edges.add((x + dx, z + dz))
    for x, z in edges:
        col(x, fp - 5, z, 18, GRAPH)
        b(x, fp + 2, z, CU)
        if (x + 2 * z) % 8 == 1:
            b(x, fp + 4, z, SEA)
        cutrect(x, z, x, z, fp)
    for (x, z), side in main.items():
        # Central channel follows the long axis. No abrupt dead end at either airlock.
        s = abs(side)
        bridge = any(abs(x - bx) <= 2 for bx, bz in D["bridges"])
        cutrect(x, z, x, z, fp)
        col(x, fp - 5, z, 5, DD)
        b(x, fp + 12, z, GRAPH)
        if x >= 36 and x <= 184 and s <= 3.65:
            if s < 2.65:
                b(x, fp - 5, z, "dark_prismarine")
                b(x, fp - 4, z, "verdant_froglight" if (x + z) % 14 == 0 else "dark_prismarine")
                b(x, fp - 3, z, "water[level=0]")
                b(x, fp - 2, z, "cyan_stained_glass")
                b(x, fp - 1, z, "air")
                wet.add((x, z))
            else:
                b(x, fp - 1, z, "polished_deepslate")
            if bridge:
                b(
                    x,
                    fp - 1,
                    z,
                    AM if x in (44, 48, 92, 96, 120, 124, 172, 176) else "waxed_oxidized_copper_grate",
                )
            elif s >= 2.65:
                col(x, fp, z, 2, GRAPH)
                b(x, fp + 1, z, AM if x % 6 in (0, 1) else "polished_tuff")
        else:
            lanes.add((x, z))
            if detail:
                if 9.3 <= s:
                    b(x, fp - 1, z, DK)
                if 4.35 <= s <= 5.1 and x < 185:
                    b(x, fp - 1, z, IV if (x // 5) % 2 == 0 else FO)
                if (x + z) % 7 == 0 and s > 5:
                    b(x, fp - 1, z, "polished_tuff")
        if detail:
            # Profiled ribs with a pair of continuous crown strips. Keep all headroom
            # clear, including directly over the four bridges.
            top = fp + 12 - max(0, int(s) - 6)
            if x % 9 in (2, 3):
                top -= 1
            col(x, top, z, fp + 13 - top, DD if x % 9 in (2, 3) else GRAPH)
            if 4.9 < s <= 5.93 and x % 9 in (2, 3, 4, 5):
                b(x, top, z, "verdant_froglight" if side > 0 else SEA)
            if 9.1 < s <= 10.5:
                for yy in (fp + 3, fp + 5, fp + 7):
                    if side < 0:
                        b(x, yy, z, "waxed_cut_copper" if x % 9 == 0 else CU)
                    elif x % 5 == 1:
                        b(x, yy, z, WH)
                    elif x % 9 in (2, 3):
                        b(x, yy, z, DK)
            if x == 122 or x == 123:
                b(x, fp + 8, z, BL if int(side) % 4 < 2 else AM)
                col(x, fp + 9, z, 3, LG if z % 3 else DD)
                if int(side) in (-6, 6):
                    b(x, fp + 7, z, GOLD)
            if x in (48, 53, 92, 97, 120, 125, 172, 177) and 5 < s < 6.1:
                b(x, fp - 1, z, "ochre_froglight")
    # A step down from bridge deck to the transparent roof must not create a
    # third, inescapable lane under sniper fire.
    for x, z in wet:
        if at(x, fp - 1, z) == "air" and (x in (36, 184) or any(abs(x - bx) == 3 for bx, bz in D["bridges"])):
            col(x, fp - 1, z, 3, DD)
            b(x, fp + 1, z, AM if z % 3 else "ochre_froglight")
    # Seal every cell at the waterline, even the diagonal transitions.
    for x, z in wet:
        for a, c in ((x + 1, z), (x - 1, z), (x, z + 1), (x, z - 1)):
            if (a, c) not in wet:
                b(a, fp - 3, c, "dark_prismarine")
    # Dry connectors and the throat are carved later.


def platform():
    for k, room in R.items():
        shell(k, room)
    # Give the reactor room true octagonal shoulders and solid crash faces.
    x, z, X, Z, y, h = R["reactor"]
    for i in range(x + 1, X):
        for j in range(z + 1, Z):
            if abs(i - 356) + abs(j - 157) > 30:
                col(i, y, j, h, DK if (i + j) % 3 else DD)
                b(i, y + 3, j, "red_nether_bricks")


def connect():
    for link in links:
        passage(link)
    for k, (a, c) in landings.items():
        ramp(k, a, c)
    # A marker hit below the player's feet is used for anchor recognition.
    for x, z, m in ((0, 0, "chiseled_quartz_block"), (-2, 0, CU), (2, 0, CU), (0, -2, SEA), (0, 2, SEA)):
        b(x, -1, z, m)
    for a, c in gates.values():
        # Do not erase geometry here: test that the planned opening actually exists.
        x, y, z = a
        X, Y, Z = c
        assert not v[y - y0 : Y + 1 - y0, z - z0 : Z + 1 - z0, x - x0 : X + 1 - x0].any(), (
            "gate obstructed",
            a,
            c,
        )


def reserve(debug=False):
    # Keep the footprint of targets and all portals usable. Collision is an error;
    # it should be corrected at the source of the decoration.
    problems = []
    for id_, (x, y, z) in spawns.items():
        for i in range(x - 1, x + 2):
            for j in range(z - 1, z + 2):
                if at(i, y - 1, j) == "air" or any(at(i, y + n, j) != "air" for n in range(3)):
                    problems.append((id_, [i, y, j], [at(i, y + n, j) for n in range(-1, 3)]))
    for id_, (x, y, z) in P.items():
        if id_ == "clock":
            continue
        r = (
            1
            if id_
            in (
                "pylonN",
                "pylonS",
                "archon",
                "butcher",
                "nest",
                "plaza_nest",
                "mall_nest",
                "freight_n",
                "freight_s",
                "pumpNest",
                "filterNest",
                "hatch_n",
                "hatch_s",
                "start",
                "local_shop",
                "pitSafe",
                "s2",
                "s3",
                "drainSafe",
                "quarantine",
            )
            else 0
        )
        for i in range(x - r, x + r + 1):
            for j in range(z - r, z + r + 1):
                mx = 5 if id_ in ("pylonN", "pylonS") else 3
                if at(i, y - 1, j) == "air" or any(at(i, y + n, j) != "air" for n in range(mx)):
                    problems.append((id_, [i, y, j], [at(i, y + n, j) for n in range(-1, mx)]))
    if problems:
        print("CLEARANCE", len(problems), sorted({p[0] for p in problems}))
        print("\n".join(" ".join(map(str, p)) for p in problems[:25]))
        if not debug:
            raise RuntimeError("clearance")


def save_version(code, scenery=False):
    path = OUTPUT / ("metro" + code)
    OUTPUT.mkdir(exist_ok=True, parents=True)
    np.savez_compressed(
        path.with_suffix(".npz"),
        voxels=v,
        palette=np.array(items),
        origin=np.array(plan["origin"]),
        colors=np.array(rgb),
        cut=cut,
    )
    if scenery:
        return
    meta = write_schem(path.with_suffix(".schem"), v, items, plan["origin"], name="Metro Zero | Line 0")
    a, pal, origin = read_schem(path.with_suffix(".schem"))
    assert np.array_equal(a, v) and list(pal) == items and list(origin) == plan["origin"]
    meta.update(
        non_air=int(np.count_nonzero(a)),
        states=len(pal),
        file_sha256=hashlib.sha256(path.with_suffix(".schem").read_bytes()).hexdigest(),
    )
    path.with_suffix(".json").write_text(json.dumps(meta, indent=2) + "\n", encoding="utf-8")
    print("Saved", path.name, meta)


def generate(detail=False, debug=False):
    platform()
    flume(detail)
    if detail:
        from dress import furnish

        furnish()
    connect()
    if detail:
        from lighting import improve

        improve(sys.modules["metro_blocks"])
    reserve(debug)
    save_version("03" if detail else "02")
    if detail:
        from dress import live_objects

        live_objects()
        save_version("03-live", True)


if __name__ == "__main__":
    sys.modules["metro_blocks"] = sys.modules[__name__]
    opts = argparse.ArgumentParser()
    opts.add_argument("--detail", action="store_true")
    opts.add_argument("--debug", action="store_true")
    a = opts.parse_args()
    generate(a.detail, a.debug)
