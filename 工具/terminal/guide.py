"""Draw a route chart from the final schematic. Optional dependency: Pillow and a CJK font."""

import argparse
from pathlib import Path

import numpy as np
from build import DEST, SCHEM, harbor, make_plan, read_schem
from PIL import Image, ImageDraw, ImageFont
from plan import POINTS
from walk import TOUCH, audit
from world import LOW, D, W

GUIDE = "Terminal-导览.png"
# Datum, label landing in X,Z and short human-facing text. The marked positions are
# taken directly from the playtest path; adjusting the drawing changes the chart too.
LABELS = [
    ("spawn", 963, 329, "整备屋"),
    ("key1", 887, 238, "检查站钥匙"),
    ("armory_lock", 687, 241, "军械库"),
    ("card", 762, 126, "海运楼门卡"),
    ("d3", 709, 412, "D3 安全室"),
    ("sz3", 570, 149, "SZ-1 炸药"),
    ("heavy", 471, 310, "油库重门"),
    ("kit", 397, 233, "工具包"),
    ("ep2", 435, 159, "蓝色电箱 EP02"),
    ("drain", 247, 90, "泵站排水"),
    ("pier_key", 169, 207, "下层保险箱"),
    ("fork", 215, 474, "黄色叉车"),
    ("evac", 111, 608, "集装箱检票口"),
    ("ramp", 410, 629, "T9 坡道"),
    ("exit", 424, 699, "全队登船"),
]
INK = "#0c2830"
PAPER = "#f7f4e9"
OCHRE = "#ffbc4a"
MINT = "#7cf0c5"
S = 3
X, Y = 66, 152


def base_map(vol, palette):
    def material(name):
        name = name.partition("[")[0].removeprefix("minecraft:")
        paints = {
            "red_terracotta": "a5523d",
            "orange_terracotta": "b65f32",
            "yellow_terracotta": "bb8828",
            "green_terracotta": "52612e",
            "brown_terracotta": "684839",
            "terracotta": "966751",
            "light_blue_terracotta": "777995",
            "cyan_terracotta": "566569",
            "blue_terracotta": "43436c",
            "white_terracotta": "dbc0aa",
            "light_gray_terracotta": "92827b",
            "gray_terracotta": "524542",
            "moss_block": "627544",
            "coarse_dirt": "79604d",
            "dirt": "937458",
            "packed_mud": "917461",
            "yellow_concrete": "f1b627",
            "blue_concrete": "3a4d92",
            "light_blue_concrete": "2389c7",
            "clay": "a0a6b3",
            "dark_prismarine": "345b50",
            "flowering_azalea_leaves": "77934e",
            "gray_concrete": "4c5054",
            "light_gray_concrete": "939385",
            "brown_wool": "765039",
            "iron_block": "d7d7ce",
            "waxed_cut_copper": "b86548",
            "tuff": "70746e",
            "polished_tuff": "747c77",
            "spruce_planks": "896539",
            "smooth_sandstone": "d8c592",
            "shroomlight": "ffd78a",
            "stone": "868786",
            "cobblestone": "84817d",
            "chain": "38384b",
            "lapis_block": "365791",
            "cyan_concrete": "1a7084",
            "gray_stained_glass": "495259",
        }
        if name in paints:
            return list(bytes.fromhex(paints[name]))
        for word, color in [
            ("lantern", "fff7c4"),
            ("froglight", "fff7c4"),
            ("lime", "92cb93"),
            ("red", "bb6152"),
            ("grass", "849465"),
            ("leaves", "5d7556"),
            ("log", "a1865d"),
            ("planks", "ad926d"),
            ("glass", "528e9f"),
            ("gravel", "8c8b7f"),
            ("yellow", "d8ac52"),
            ("copper", "729987"),
            ("black", "23353d"),
            ("iron", "c9ccbf"),
            ("white", "eee8d6"),
            ("blue", "436e91"),
            ("deepslate", "3e545c"),
            ("rail", "685f52"),
            ("gray", "738589"),
            ("smooth_stone", "b5b9ad"),
            ("andesite", "a9aea3"),
        ]:
            if word in name:
                return list(bytes.fromhex(color))
        return [136, 150, 144]

    water = palette.index("minecraft:water[level=0]")
    visible = (vol[::-1] != 0) & (vol[::-1] != palette.index("minecraft:barrier"))
    height = len(vol) - 1 - np.argmax(visible, axis=0)
    z, x = np.indices(height.shape)
    surface = vol[height, z, x]
    sea = (
        (surface == water)
        | (height == 0)
        | (surface == palette.index("minecraft:barrier[waterlogged=true]"))
    )
    color = np.asarray([material(k) for k in palette], np.float32)[surface]
    # Hillshade from this map's actual rooflines, cranes, lamp standards and quay walls.
    light = np.ones_like(height, dtype=float)
    for n in (1, 2, 3, 4, 6, 9):
        tall = np.roll(height, (n, n // 2 + 1), axis=(0, 1))
        light -= (tall > height + n // 2) * (0.18 if n == 1 else 0.055)
    light += np.clip((height + LOW - 64) * 0.012, 0, 0.17)
    light += (height > np.roll(height, 1, axis=0)) * 0.16
    bed = len(vol) - 1 - np.argmax(visible & (vol[::-1] != water), axis=0)
    color[sea] = np.array([21, 65, 78]) + np.clip((6 + bed[sea, None] - height[sea, None]) * 3, -7, 16)
    return np.clip(color * light[:, :, None], 0, 255).astype(np.uint8)


def draw(folder, fontfile, out):
    vol, palette, _, meta = read_schem(folder / SCHEM, return_metadata=True)
    routes = []
    audit(vol, palette, make_plan(harbor(), meta, ""), detail=routes)
    ids = {r["id"]: r["step"] for r in routes}
    field = Image.fromarray(base_map(vol, palette))
    field.save(out.with_name("Terminal-俯视.png"), optimize=True)
    width, height = W * S, D * S
    paper = Image.new("RGB", (width + 2 * X, Y + height + 114), INK)
    paper.paste(field.resize((width, height), Image.Resampling.NEAREST), (X, Y))
    pen = ImageDraw.Draw(paper, "RGBA")

    def xy(x, z):
        return round(X + (x + 0.5) * S), round(Y + (z + 0.5) * S)

    def label(point, s, size, fill=PAPER, anchor="lm"):
        f = ImageFont.truetype(str(fontfile), size)
        pen.text(point, s, font=f, fill=fill, anchor=anchor)

    pen.rectangle((X, 40, X + 10, 101), fill=OCHRE)
    label((X + 32, 69), "终点站  2.2    /    雨夜港区", 45)
    label((X + 680, 72), "TERMINAL    /    11 步战役演练", 25, "#a5caca")
    label(
        (X + width, 72),
        f"{W} × {D} 格        海面 Y 59        主港 Y 64        长码头 Y 63        网格 64 格",
        25,
        "#c2dede",
        "rm",
    )
    for i in range(0, W, 64):
        x = X + i * S
        label((x, 131), str(i), 18, "#94baba", "mm")
        pen.line((x, Y, x, Y + height), fill=(218, 235, 231, 24))
    for j in range(0, D, 64):
        z = Y + j * S
        label((X - 14, z), str(j), 18, "#94baba", "rm")
        pen.line((X, z, X + width, z), fill=(218, 235, 231, 24))
    pen.rectangle((X, Y, X + width, Y + height), outline="#587a7e", width=1)
    for row in routes:
        path = [xy(x, z) for x, _, z in row["cells"]]
        pen.line(path, INK, width=12, joint="curve")
    for row in routes:
        path = [xy(x, z) for x, _, z in row["cells"]]
        color = MINT if row["step"] == 11 else OCHRE
        pen.line(path, color, width=6, joint="curve")
        for i in range(12, len(path) - 6, 29):
            x, y = path[i]
            dx, dy = np.subtract(path[i + 3], path[i - 3])
            dx, dy = dx / np.hypot(dx, dy), dy / np.hypot(dx, dy)
            pen.polygon(
                [
                    (x + 9 * dx, y + 9 * dy),
                    (x - 7 * dx - 7 * dy, y - 7 * dy + 7 * dx),
                    (x - 7 * dx + 7 * dy, y - 7 * dy - 7 * dx),
                ],
                fill=color,
                outline=INK,
            )
    for key, u, v, _ in LABELS:
        tx, tz = xy(u, v)
        x, _, z = TOUCH[key]
        px, pz = xy(x, z)
        pen.line((px, pz, tx, tz), INK, width=5)
        pen.line((px, pz, tx, tz), PAPER, width=2)
    for k in ids:
        x, _, z = TOUCH[k]
        px, pz = xy(x, z)
        r = 8 if k in ("spawn", "exit") else 6
        pen.ellipse(
            (px - r, pz - r, px + r, pz + r), fill=MINT if k == "exit" else PAPER, outline=INK, width=3
        )
    # Short callouts for the nine cabinets outside the rehearsal path.
    # EP02 already has its own route marker. Point to the actual cabinets,
    # not their interaction cells or the coordinates of a particular server.
    for i, dx, dz in (
        (1, -21, 1), (3, 23, 10), (4, 13, 19), (5, -8, -22), (6, -18, 14),
        (7, -24, 4), (8, -19, -12), (9, 20, 5), (10, 21, 5),
    ):
        x, _, z = POINTS[f"ep{i}"]
        ax, az = xy(x, z)
        u, v = xy(x + dx, z + dz)
        pen.line((ax, az, u, v), INK, width=5)
        pen.line((ax, az, u, v), "#96d8ff", width=2)
        pen.rectangle((ax - 5, az - 5, ax + 5, az + 5), fill="#96d8ff", outline=INK, width=2)
        pen.rounded_rectangle((u - 31, v - 16, u + 31, v + 16), 5, fill=INK, outline="#96d8ff")
        label((u, v - 1), f"EP{i:02d}", 19, "#96d8ff", "mm")
    for key, u, v, title in LABELS:
        tx, tz = xy(u, v)
        n = 0 if key == "spawn" else ids[key]
        size = ImageFont.truetype(str(fontfile), 25).getlength(title)
        left = round(tx - (size + 70) / 2)
        pen.rounded_rectangle(
            (left, tz - 23, left + size + 70, tz + 23), 7, fill=INK, outline="#b6cec7", width=2
        )
        label((left + 11, tz - 1), f"{n:02d}" if n else "起", 24, MINT if n == 11 else OCHRE)
        label((left + 51, tz - 1), title, 25)
    c, d = xy(53, 52)
    for right, up, name in [(1, 0, "北 +X"), (0, -1, "西 −Z")]:
        px, pz = c + right * 64, d + up * 64
        pen.line((c, d, px, pz), PAPER, 3)
        pen.polygon(
            [
                (px + right * 10, pz + up * 10),
                (px - 5 * right + 6 * up, pz - 5 * up + 6 * right),
                (px - 5 * right - 6 * up, pz - 5 * up - 6 * right),
            ],
            fill=PAPER,
        )
        label((px + 55 * right, pz + 30 * up), name, 21, anchor="mm")
    yy = Y + height + 55
    for i, (text, color) in enumerate(
        [("查找物资与门禁", OCHRE), ("限时登船  ·  180 秒", MINT), ("交互点", PAPER)]
    ):
        a = X + 408 * i
        if i == 2:
            pen.ellipse((a, yy - 7, a + 14, yy + 7), fill=color)
        else:
            pen.line((a, yy, a + 52, yy), fill=color, width=6)
        label((a + (32 if i == 2 else 68), yy), text, 23)
    label(
        (X + width, yy),
        "出生点  910  65  375        独立试玩示例用 1 号钥匙、3 号炸药和 EP02",
        22,
        "#b1cfcf",
        "rm",
    )
    paper.save(out, optimize=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", type=Path, default=DEST)
    parser.add_argument("--font", type=Path, required=True)
    parser.add_argument("--out", type=Path, default=DEST / GUIDE)
    args = parser.parse_args()
    draw(args.source, args.font, args.out)
