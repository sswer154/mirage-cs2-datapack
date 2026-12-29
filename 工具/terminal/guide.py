"""Draw a route chart from the final schematic. Optional dependency: Pillow and a CJK font."""

import argparse
from pathlib import Path

import numpy as np
from build import DEST, SCHEM, harbor, make_plan, read_schem
from PIL import Image, ImageDraw, ImageFont
from walk import TOUCH, audit
from world import LOW

GUIDE = "Terminal-导览.png"
# Datum, label landing in X,Z and short human-facing text. The marked positions are
# taken directly from the playtest path; adjusting the drawing changes the chart too.
LABELS = [
    ("spawn", 552, 261, "整备屋"),
    ("key1", 542, 166, "仓库钥匙"),
    ("armory_lock", 446, 133, "军械库"),
    ("card", 530, 66, "海运楼"),
    ("d3", 450, 258, "D3 安全室"),
    ("heavy", 368, 117, "油库重门"),
    ("kit", 368, 248, "工具包"),
    ("ep5", 263, 220, "故障电箱"),
    ("drain", 194, 70, "泵站"),
    ("pier_key", 85, 143, "沟底保险箱"),
    ("fork", 235, 312, "黄色叉车"),
    ("evac", 43, 308, "检票门"),
    ("exit", 331, 367, "登船"),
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
        for word, color in [
            ("lantern", "fff7c4"),
            ("froglight", "fff7c4"),
            ("lime", "92cb93"),
            ("terracotta", "b9795f" if "red" in name or "orange" in name else "597880"),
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
    height = len(vol) - 1 - np.argmax(vol[::-1] != 0, axis=0)
    z, x = np.indices(height.shape)
    surface = vol[height, z, x]
    sea = (surface == water) | (
        (height + LOW <= 62) & (surface == palette.index("minecraft:blue_stained_glass"))
    )
    color = np.asarray([material(k) for k in palette], np.float32)[surface]
    # Hillshade from this map's actual rooflines, cranes, lamp standards and quay walls.
    light = np.ones_like(height, dtype=float)
    for n in (1, 2, 3, 4, 6, 9):
        tall = np.roll(height, (n, n // 2 + 1), axis=(0, 1))
        light -= (tall > height + n // 2) * (0.18 if n == 1 else 0.055)
    light += np.clip((height + LOW - 64) * 0.012, 0, 0.17)
    light += (height > np.roll(height, 1, axis=0)) * 0.16
    depth = np.argmax((vol[::-1] != 0) & (vol[::-1] != water), axis=0)
    color[sea] = np.array([21, 65, 78]) + np.clip((39 - depth[sea, None]) * 2, -4, 13)
    return np.clip(color * light[:, :, None], 0, 255).astype(np.uint8)


def draw(folder, fontfile, out):
    vol, palette, _, meta = read_schem(folder / SCHEM, return_metadata=True)
    routes = []
    audit(vol, palette, make_plan(harbor(), meta, ""), detail=routes)
    ids = {r["id"]: r["step"] for r in routes}
    field = Image.fromarray(base_map(vol, palette))
    width, height = 640 * S, 400 * S
    paper = Image.new("RGB", (width + 2 * X, Y + height + 114), INK)
    paper.paste(field.resize((width, height), Image.Resampling.NEAREST), (X, Y))
    pen = ImageDraw.Draw(paper, "RGBA")

    def xy(x, z):
        return round(X + (x + 0.5) * S), round(Y + (z + 0.5) * S)

    def label(point, s, size, fill=PAPER, anchor="lm"):
        f = ImageFont.truetype(str(fontfile), size)
        pen.text(point, s, font=f, fill=fill, anchor=anchor)

    pen.rectangle((X, 40, X + 10, 101), fill=OCHRE)
    label((X + 32, 69), "终点站    /    港区通路", 45)
    label((X + 564, 72), "TERMINAL     ·     11 步演练", 25, "#a5caca")
    label((X + width, 72), "640 × 400 格       海面 Y 62       甲板 Y 64", 25, "#c2dede", "rm")
    for i in range(0, 640, 40):
        x = X + i * S
        label((x, 131), str(i), 18, "#94baba", "mm")
        pen.line((x, Y, x, Y + height), fill=(218, 235, 231, 24))
    for j in range(0, 400, 40):
        z = Y + j * S
        label((X - 14, z), str(j), 18, "#94baba", "rm")
        pen.line((X, z, X + width, z), fill=(218, 235, 231, 24))
    pen.rectangle((X, Y, X + width, Y + height), outline="#587a7e", width=1)
    for row in routes:
        path = [xy(x, z) for x, _, z in row["cells"]]
        pen.line(path, INK, width=10, joint="curve")
    for row in routes:
        path = [xy(x, z) for x, _, z in row["cells"]]
        color = MINT if row["step"] == 11 else OCHRE
        pen.line(path, color, width=5, joint="curve")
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
    for key, u, v, title in LABELS:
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
    for key, u, v, title in LABELS:
        tx, tz = xy(u, v)
        n = ids[key]
        size = ImageFont.truetype(str(fontfile), 25).getlength(title)
        left = round(tx - (size + 70) / 2)
        pen.rounded_rectangle(
            (left, tz - 23, left + size + 70, tz + 23), 7, fill=INK, outline="#b6cec7", width=2
        )
        label((left + 11, tz - 1), f"{n:02d}", 24, MINT if n == 11 else OCHRE)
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
        a = X + 340 * i
        if i == 2:
            pen.ellipse((a, yy - 7, a + 14, yy + 7), fill=color)
        else:
            pen.line((a, yy, a + 52, yy), fill=color, width=6)
        label((a + (32 if i == 2 else 68), yy), text, 23)
    label(
        (X + width, yy), "出生点  562  65  218       图示采用 1 号钥匙点与 1 号炸药点", 22, "#b1cfcf", "rm"
    )
    paper.save(out, optimize=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", type=Path, default=DEST)
    parser.add_argument("--font", type=Path, required=True)
    parser.add_argument("--out", type=Path, default=DEST / GUIDE)
    args = parser.parse_args()
    draw(args.source, args.font, args.out)
