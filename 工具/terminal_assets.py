"""Rebuild original port equipment icons and 64-square player UVs. Requires Pillow."""

import json
from pathlib import Path
from random import Random

from PIL import Image, ImageDraw

ROOT = (
    Path(__file__).resolve().parents[1] / "源码/cs2ai/src/main/resources/assets/cs2ai"
)
INK, EDGE, SHELL, STEEL, ALLOY, WHITE = (
    "#101822",
    "#273444",
    "#394b60",
    "#6a8192",
    "#a6bbc0",
    "#eef4df",
)
ORANGE, GOLD, CYAN, BLUE, LIME, RED, TEAL = (
    "#ed6731",
    "#ffd46c",
    "#81f4e0",
    "#408fc4",
    "#b6ed69",
    "#db3949",
    "#197878",
)
ICON_KEYS = [
    "armory_key",
    "card",
    "charge",
    "toolset",
    "pier_key",
    "alpha1",
    "locker",
    "panel",
    "pump",
    "gate",
    "evac",
    "mask",
    "vision",
    "repair_kit",
    "medkit",
    "bandage",
    "he",
    "impact",
    "flash",
    "smoke",
    "teargas",
    "pass",
    "heal",
    "regen",
    "speed",
    "strength",
    "kelp",
    "salmon",
    "steak",
    "carrot",
    "bread",
    "potato",
    "rations",
]


def color(hexcode, delta):
    return tuple(
        max(0, min(255, int(hexcode[i : i + 2], 16) + delta)) for i in (1, 3, 5)
    )


def icon(key):
    img = Image.new("RGBA", (32, 32))
    d = ImageDraw.Draw(img)
    rng = Random("port." + key)

    def box(x, y, a, b, c):
        d.rectangle((x, y, a, b), fill=c)

    def ln(x, y, a, b, c, w=1):
        d.line((x, y, a, b), fill=c, width=w)

    def plate(x, y, a, b, c, corners=2):
        d.rounded_rectangle((x, y, a, b), corners, fill=c, outline=INK)
        ln(x + 2, y + 1, a - 2, y + 1, color(c, 51))
        ln(x + 1, y + 2, x + 1, b - 2, color(c, 24))
        ln(a - 1, y + 2, a - 1, b - 2, color(c, -33))
        ln(x + 2, b - 1, a - 2, b - 1, color(c, -39))

    def ellipse(x, y, a, b, c):
        d.ellipse((x, y, a, b), fill=c, outline=INK)

    def cross(x, y, c):
        box(x - 4, y - 1, x + 4, y + 1, c)
        box(x - 1, y - 4, x + 1, y + 4, c)

    def belt(x, y, a, b, c):
        box(x, y, a, b, c)
        ln(x, y, a, y, color(c, 38))
        ln(x, b, a, b, color(c, -47))

    if key in ("armory_key", "pier_key"):
        c, metal = (GOLD, "#ca873c") if key == "armory_key" else (CYAN, "#3096a5")
        ln(5, 26, 22, 9, INK, 6)
        for x, y in [(6, 25), (10, 21), (13, 18)]:
            ln(x, y, x + 4, y + 4, INK, 4)
            ln(x, y, x + 4, y + 4, metal, 2)
        ln(5, 26, 22, 9, metal, 4)
        ln(4, 25, 20, 9, c, 2)
        ellipse(14, 2, 29, 17, metal)
        ellipse(15, 3, 28, 15, c)
        ellipse(19, 5, 26, 12, EDGE)
        ellipse(21, 6, 25, 10, (0, 0, 0, 0))
        plate(11, 11, 20, 18, EDGE)
        belt(12, 13, 19, 16, ORANGE if key == "armory_key" else BLUE)
        ln(17, 4, 21, 4, WHITE)
        ln(6, 23, 12, 17, WHITE)
    elif key in ("card", "pass"):
        c = RED if key == "card" else TEAL
        plate(2, 7, 29, 25, WHITE)
        belt(3, 9, 28, 13, c)
        box(6, 16, 11, 21, EDGE)
        box(7, 17, 10, 19, GOLD)
        ln(7, 20, 10, 20, ORANGE)
        for x in (15, 17, 18, 20, 23, 24, 26):
            ln(x, 17, x, 21, INK)
        box(6, 10, 13, 11, WHITE)
        plate(12, 3, 19, 9, STEEL)
        box(14, 5, 17, 6, INK)
    elif key in ("charge", "toolset", "alpha1", "medkit", "repair_kit"):
        c = {
            "charge": "#7e8153",
            "toolset": "#2c72a1",
            "alpha1": "#576774",
            "medkit": "#bb3939",
            "repair_kit": "#ac6629",
        }[key]
        plate(9, 4, 22, 12, STEEL)
        box(12, 7, 19, 9, (0, 0, 0, 0))
        plate(2, 9, 29, 27, c, 3)
        belt(3, 14, 28, 16, EDGE)
        for x in (4, 23):
            plate(x, 11, x + 4, 19, ALLOY, 1)
            box(x + 1, 15, x + 3, 16, EDGE)
            box(x, 23, x + 3, 25, SHELL)
        if key == "medkit":
            ellipse(9, 11, 22, 24, WHITE)
            cross(16, 18, RED)
        if key == "alpha1":
            plate(9, 12, 22, 24, INK)
            for dx in (-1, 0):
                ln(12 + dx, 21, 16 + dx, 14, GOLD)
                ln(16 + dx, 14, 20 + dx, 21, GOLD)
                ln(14 + dx, 19, 19 + dx, 19, GOLD)
            belt(5, 21, 7, 23, CYAN)
        if key in ("toolset", "repair_kit"):
            ln(10, 23, 20, 13, INK, 5)
            ln(10, 22, 20, 12, WHITE, 3)
            ellipse(15, 9, 23, 17, WHITE)
            box(20, 9, 23, 12, c)
            ln(11, 22, 16, 17, ALLOY)
            if key == "repair_kit":
                box(10, 11, 12, 14, GOLD)
                box(9, 12, 13, 13, GOLD)
        if key == "charge":
            plate(6, 11, 22, 23, SHELL)
            box(8, 13, 20, 18, INK)
            for x in (9, 12, 16, 19):
                box(x, 14, x + 1, 16, "#ff5335")
            for n, c in enumerate((GOLD, RED, CYAN)):
                ln(15 + n * 2, 21, 23 + n, 24, c)
                ln(23 + n, 24, 26 + n, 18, c)
    elif key == "bandage":
        plate(8, 17, 29, 26, "#d9cda7")
        ellipse(3, 6, 22, 25, "#cab998")
        ellipse(3, 6, 20, 22, WHITE)
        ellipse(6, 9, 17, 19, "#e2d9bf")
        ellipse(8, 11, 15, 17, "#75594a")
        cross(24, 21, RED)
    elif key in ("he", "impact", "flash", "smoke", "teargas"):
        c = {
            "he": "#829159",
            "impact": ORANGE,
            "flash": BLUE,
            "smoke": ALLOY,
            "teargas": "#679e53",
        }[key]
        ellipse(16, 1, 25, 10, STEEL)
        ellipse(18, 3, 23, 8, (0, 0, 0, 0))
        plate(11, 5, 19, 11, STEEL)
        if key in ("he", "impact"):
            ellipse(5, 9, 25, 29, c)
            d.arc((7, 10, 23, 27), 121, 256, fill=color(c, 53), width=2)
            d.arc((6, 10, 24, 28), 352, 119, fill=color(c, -55), width=3)
            if key == "he":
                for x in (10, 15, 20):
                    ln(x, 11, x, 27, EDGE)
                for y in (14, 19, 24):
                    ln(7, y, 23, y, EDGE)
            else:
                belt(6, 17, 24, 21, WHITE)
                ln(14, 14, 14, 24, INK, 2)
                box(13, 16, 16, 21, GOLD)
        else:
            plate(7, 9, 23, 29, c)
            belt(8, 11, 22, 14, SHELL)
            belt(8, 24, 22, 27, SHELL)
            if key == "flash":
                for y in (15, 19):
                    for x in (10, 15, 20):
                        box(x, y, x + 1, y + 2, INK)
            elif key == "smoke":
                for n in range(3):
                    ln(11 + n * 3, 22, 13 + n * 3, 17, WHITE, 2)
            else:
                for x, y in ((13, 15), (10, 20), (17, 20)):
                    ellipse(x, y, x + 3, y + 3, GOLD)
                box(14, 19, 15, 20, WHITE)
        ln(10, 7, 20, 7, INK, 3)
        ln(20, 7, 26, 19, INK, 4)
        ln(10, 6, 20, 6, ALLOY)
        ln(20, 6, 26, 18, ALLOY, 2)
        box(11, 7, 13, 8, GOLD)
    elif key in ("heal", "regen", "speed", "strength"):
        c = {"heal": RED, "regen": "#bd60be", "speed": BLUE, "strength": ORANGE}[key]
        plate(11, 2, 20, 9, STEEL)
        belt(12, 4, 19, 6, c)
        plate(7, 8, 24, 29, ALLOY)
        plate(9, 11, 22, 26, c)
        ln(9, 10, 9, 15, WHITE)
        ln(11, 9, 18, 9, WHITE)
        if key == "heal":
            cross(16, 18, WHITE)
        elif key == "speed":
            for x in (12, 17):
                ln(x, 15, x + 3, 18, WHITE, 2)
                ln(x + 3, 18, x, 21, WHITE, 2)
        elif key == "regen":
            d.polygon(
                [
                    (11, 18),
                    (11, 15),
                    (14, 15),
                    (16, 17),
                    (18, 15),
                    (20, 15),
                    (20, 18),
                    (16, 22),
                ],
                WHITE,
            )
        else:
            box(11, 17, 20, 19, WHITE)
            for x in (11, 19):
                box(x, 15, x + 1, 21, WHITE)
    elif key in ("vision", "mask"):
        plate(6, 3, 25, 19, SHELL, 6)
        if key == "mask":
            d.polygon([(3, 13), (28, 13), (20, 28), (12, 28)], EDGE, outline=INK)
            for x in (3, 19):
                ellipse(x, 17, x + 9, 26, STEEL)
                for y in (20, 22, 24):
                    ln(x + 2, y, x + 7, y, EDGE)
            ellipse(11, 20, 20, 29, SHELL)
            ellipse(13, 22, 18, 27, INK)
        else:
            plate(12, 1, 19, 12, ALLOY)
            plate(3, 9, 28, 22, EDGE)
        for x in (3, 17):
            ellipse(x, 7, x + 11, 18, ALLOY)
            ellipse(x + 1, 8, x + 10, 17, TEAL if key == "mask" else "#76b53b")
            ln(x + 3, 11, x + 7, 9, WHITE, 2)
            ln(x + 6, 16, x + 9, 13, EDGE, 2)
    elif key in ("gate", "locker", "panel", "evac", "pump"):
        plate(5, 2, 26, 29, SHELL)
        plate(8, 5, 23, 26, STEEL if key != "panel" else BLUE)
        if key == "gate":
            for x in (11, 15, 19):
                ln(x, 6, x, 25, EDGE, 2)
            belt(6, 13, 25, 17, GOLD)
            for x in (9, 14, 19, 24):
                ln(x, 14, x - 2, 16, EDGE, 2)
        if key == "locker":
            for y in (7, 9, 11):
                ln(11, y, 20, y, EDGE)
            plate(10, 14, 14, 20, EDGE)
            box(12, 16, 13, 18, CYAN)
            box(16, 22, 20, 23, GOLD)
        if key == "panel":
            plate(9, 6, 22, 12, EDGE)
            box(11, 8, 14, 10, RED)
            box(16, 8, 20, 10, LIME)
            d.polygon(
                [(16, 13), (12, 19), (16, 19), (15, 25), (20, 17), (17, 17), (19, 13)],
                GOLD,
            )
        if key == "pump":
            ellipse(8, 8, 23, 23, EDGE)
            ellipse(10, 10, 21, 21, CYAN)
            for x, y in ((16, 12), (11, 16), (17, 17)):
                ellipse(x, y, x + 3, y + 3, TEAL)
            ellipse(14, 14, 17, 17, WHITE)
        if key == "evac":
            belt(10, 7, 21, 24, TEAL)
            ln(11, 15, 20, 15, WHITE, 3)
            ln(16, 11, 20, 15, WHITE, 2)
            ln(20, 15, 16, 19, WHITE, 2)
    elif key == "rations":
        # Open quartermaster's tin with two loaves and a folded cloth.
        plate(4, 3, 27, 16, "#51634e")
        plate(6, 5, 25, 14, "#354239")
        ln(9, 9, 22, 9, STEEL)
        ln(9, 11, 19, 11, STEEL)
        plate(2, 14, 29, 28, "#596b53")
        ellipse(4, 10, 17, 20, "#d48c46")
        ellipse(13, 9, 26, 21, "#edaf52")
        for x in (8, 12, 18, 22):
            ln(x, 12, x - 2, 15, "#ffe49b", 2)
        plate(2, 18, 29, 28, "#596b53")
        for x in (5, 24):
            box(x, 18, x + 2, 27, STEEL)
            box(x, 20, x + 2, 22, ALLOY)
        belt(10, 19, 21, 26, "#ddd6a6")
        ln(12, 23, 19, 23, "#674b36", 2)
    elif key in ("kelp", "salmon", "steak", "carrot", "bread", "potato"):
        # Distinct packed food silhouettes with a common foil tear strip.
        colorway = {
            "kelp": "#275e51", "salmon": "#276680", "steak": "#8c3532",
            "carrot": "#a26923", "bread": "#b9894e", "potato": "#796143",
        }[key]
        plate(5, 3, 26, 28, colorway, 3)
        belt(4, 3, 27, 6, ALLOY)
        belt(4, 25, 27, 28, STEEL)
        for x in range(6, 27, 3):
            ln(x, 4, x, 5, WHITE)
            ln(x, 26, x, 27, ALLOY)
        box(7, 8, 24, 23, color(colorway, -19))
        if key == "kelp":
            for x, y in [(10, 11), (14, 9), (18, 10)]:
                d.polygon([(x, 21), (x - 2, y), (x + 2, y - 1), (x + 4, 20)], fill="#548044", outline=INK)
                ln(x + 1, y + 1, x + 2, 19, "#a6c769")
        elif key == "salmon":
            d.polygon([(7, 12), (13, 15), (20, 10), (24, 14), (22, 18), (14, 19), (8, 21), (10, 16)],
                      fill="#ee8761", outline=INK)
            for x in (14, 17, 20):
                ln(x + 1, 13, x - 1, 17, "#ffd3a2")
            ln(13, 19, 21, 18, ALLOY)
        elif key == "steak":
            ellipse(8, 10, 23, 21, "#ffcc93")
            d.ellipse((10, 11, 21, 19), fill="#c45337")
            for x in (11, 14, 17):
                ln(x, 14, x + 2, 17, "#702c26", 2)
            ellipse(18, 11, 21, 14, WHITE)
        elif key == "carrot":
            for x, y in [(20, 9), (23, 10), (23, 13)]:
                ln(19, 13, x, y, LIME, 2)
            d.polygon([(8, 22), (15, 10), (20, 12), (21, 16)], fill="#d88a23", outline=INK)
            ln(11, 19, 16, 12, GOLD, 2)
            ln(14, 15, 16, 16, "#a45a18")
            ln(15, 11, 18, 12, WHITE)
        elif key == "bread":
            ellipse(7, 10, 24, 21, "#de8b3d")
            ln(10, 19, 21, 19, "#9c511f", 2)
            for x in (13, 17, 21):
                ln(x, 12, x - 3, 15, "#ffe5a4", 2)
        else:
            ellipse(8, 10, 23, 21, "#cc8245")
            d.polygon([(10, 13), (17, 11), (22, 14), (18, 17), (13, 16)], fill="#ffe2a4")
            box(14, 12, 17, 14, GOLD)
            for x in (12, 15, 19):
                box(x, 18, x + 1, 19, "#754630")
    else:
        raise ValueError(key)
    for y in range(32):
        for x in range(32):
            r, g, b, a = img.getpixel((x, y))
            if a:
                n = rng.randint(-6, 6) + (16 - y) // 3
                d.point((x, y), tuple(max(0, min(255, i + n)) for i in (r, g, b)))
    return img


# Shirt, carrier, trousers, team stripe, optic, headgear, personal equipment.
STYLES = {
    "fox": ("#343f4b", "#1f2833", "#303843", "#e58b40", "#f9b749", "visor", "radio"),
    "scav": ("#7c6d48", "#4c4738", "#47525e", "#b7a16f", "#b2c9c8", "knit", "sling"),
    "ruaf": ("#496c79", "#2d4856", "#415464", "#50d0d7", "#83d9de", "open", "radio"),
    "civilian": (
        "#d5802c",
        "#eaa839",
        "#465264",
        "#ffe794",
        "#bad4dc",
        "work",
        "reflector",
    ),
    "boss_killa": (
        "#47514c",
        "#2c3b3e",
        "#47544c",
        "#ebae46",
        "#ffca74",
        "weld",
        "heavy",
    ),
    "boss_tagilla": (
        "#824632",
        "#392f36",
        "#4b3e3b",
        "#ff633b",
        "#ff7848",
        "weld",
        "harness",
    ),
    "boss_reshala": (
        "#4d5162",
        "#3a2940",
        "#313647",
        "#eab674",
        "#bdd6ff",
        "cap",
        "sling",
    ),
    "guard_reshala": (
        "#53495e",
        "#302e41",
        "#394151",
        "#c89268",
        "#ebaf69",
        "visor",
        "sling",
    ),
    "boss_sanitar": (
        "#4a7272",
        "#d4d0b5",
        "#43505c",
        "#e45355",
        "#9beece",
        "hood",
        "medic",
    ),
    "guard_sanitar": (
        "#3d6561",
        "#324844",
        "#475957",
        "#dbcfaa",
        "#93f5c9",
        "open",
        "medic",
    ),
    "boss_gluhar": (
        "#3e5353",
        "#263c3e",
        "#3d4a53",
        "#dc4754",
        "#ff6962",
        "cap",
        "heavy",
    ),
    "guard_gluhar_assault": (
        "#4a5257",
        "#393f46",
        "#41454c",
        "#c54b47",
        "#ee8578",
        "visor",
        "heavy",
    ),
    "guard_gluhar_scout": (
        "#6a7053",
        "#444c3b",
        "#444f42",
        "#d05e44",
        "#ffb371",
        "hood",
        "radio",
    ),
    "guard_gluhar_security": (
        "#395660",
        "#253943",
        "#30444b",
        "#ac514a",
        "#d98e63",
        "open",
        "sling",
    ),
}


def skin(key):
    """Box-net renderer. All six faces are drawn, including backs, soles and jacket overlays."""
    shirt, vest, pants, stripe, glass, head, gear = STYLES[key]
    img = Image.new("RGBA", (64, 64))
    d = ImageDraw.Draw(img)
    rng = Random("docks-" + key)
    skin_tone = rng.choice(["#bd8768", "#95664f", "#d19c75", "#b37c5f"])
    hair = "#543b2d" if head != "cap" else "#382728"
    trim = "#1b2630"
    hat = "#df9b32" if head == "work" else stripe if head == "cap" else shirt

    def box(x, y, w, h, c, delta=0):
        d.rectangle((x, y, x + w - 1, y + h - 1), fill=color(c, delta))

    def spot(x, y, c, delta=0):
        d.point((x, y), fill=color(c, delta))

    def fill(x, y, w, h, c, v):
        for u in range(w):
            for t in range(h):
                edge = -10 if u == 0 or u == w - 1 else 0
                spot(x + u, y + t, c, v + rng.randrange(-8, 8) + edge - (t * 8 // h))

    def faces(x, y, w, h, depth, c):
        fill(x + depth, y, w, depth, c, 14)
        fill(x + depth + w, y, w, depth, c, -22)
        for side, span, v in (
            (0, depth, -4),
            (depth, w, 8),
            (depth + w, depth, -7),
            (2 * depth + w, w, 0),
        ):
            fill(x + side, y + depth, span, h, c, v)

    faces(0, 0, 8, 8, 8, hair)
    fill(8, 9, 8, 7, skin_tone, 0)
    for x in (6, 16):
        box(x, 10, 2, 5, skin_tone, -20)
        spot(x, 12, skin_tone, 22)
    for x in (9, 13):
        box(x, 11, 2, 1, hair)
        box(x, 12, 2, 1, WHITE, -21)
        spot(x + int(x == 9), 12, trim)
        spot(x, 13, skin_tone, -19)
    box(11, 13, 2, 1, skin_tone, -28)
    box(10, 14, 4, 1, hair, 10)
    if head in ("visor", "weld", "hood", "knit"):
        fill(8, 13, 8, 3, trim, 2)
        for i in (0, 1, 2):
            box(10 + i * 2, 14, 1, 2, STEEL, -50)
    if head == "cap":
        for x in (8, 14):
            box(x, 13, 2, 3, hair, -4)
        box(10, 15, 4, 1, hair)
    # Raised helmet rim, hearing protection, visor and head straps.
    fill(40, 0, 8, 8, hat, 13)
    fill(32, 8, 32, 3, hat, 0)
    box(32, 10, 32, 1, trim)
    if head == "knit":
        for x in range(32, 64, 2):
            box(x, 8, 1, 2, hat, -18)
        box(41, 9, 3, 2, stripe)
    elif head == "work":
        box(32, 10, 32, 1, GOLD)
        box(43, 8, 2, 2, WHITE)
        box(43, 1, 2, 7, GOLD)
    elif head == "cap":
        box(40, 10, 8, 1, hat, -25)
        box(42, 9, 4, 1, GOLD)
        spot(44, 8, WHITE)
    else:
        for x in (36, 50):
            box(x, 10, 3, 5, INK)
            box(x, 11, 2, 3, STEEL, -48)
            spot(x + 1, 13, stripe)
        box(32, 11, 32, 1, trim)
        box(40, 11, 8, 3, INK)
        if head == "visor":
            for x in (40, 44):
                box(x, 11, 3, 2, glass, -42)
                box(x + 1, 11, 2, 1, glass, 16)
            box(42, 8, 3, 2, trim)
            spot(43, 9, ALLOY)
        elif head == "weld":
            fill(40, 8, 8, 8, vest, 5)
            box(40, 10, 8, 3, INK)
            box(41, 11, 6, 1, glass)
            spot(42, 11, WHITE)
            for x in (42, 44, 46):
                box(x, 14, 1, 2, INK)
            box(40, 8, 2, 2, stripe)
            box(46, 8, 2, 2, stripe)
        else:
            for x in (41, 45):
                box(x, 11, 2, 2, glass, -42)
                spot(x, 11, glass, 40)
        if head == "hood":
            for x in (40, 46):
                box(x, 13, 2, 3, vest)
                box(x, 14, 2, 1, stripe)

    faces(16, 16, 8, 12, 4, shirt)
    for x in (21, 26, 33, 38):
        box(x, 20, 1, 12, trim)
    for x in (20, 32):
        box(x + 2, 20, 4, 2, trim)
        box(x + 3, 20, 2, 1, skin_tone, -14)
        fill(x, 22, 8, 8, vest, 1)
        for v in (23, 25, 27):
            box(x + 1, v, 6, 1, vest, 18)
    box(16, 29, 24, 2, INK)
    box(23, 29, 2, 2, STEEL)
    # Outer carrier and pack. Leave fabric at the armpits unpainted.
    for x in (21, 26, 33, 38):
        box(x, 36, 1, 7, vest, 22)
        spot(x, 38, ALLOY)
    fill(33, 38, 6, 8, vest, -5)
    box(33, 40, 6, 1, trim)
    box(34, 39, 4, 1, stripe)
    for x in (20, 23, 26):
        box(x, 42, 2, 4, trim)
        box(x, 43, 2, 2, vest, 20)
        spot(x, 43, vest, 43)
    if gear == "medic":
        for x, y in ((24, 40), (36, 43)):
            box(x - 2, y - 2, 5, 5, WHITE, -15)
            box(x - 1, y, 3, 1, RED)
            box(x, y - 1, 1, 3, RED)
    if gear == "heavy":
        fill(20, 38, 8, 5, vest, 8)
        box(21, 39, 6, 2, trim)
        box(22, 39, 4, 1, stripe)
        for x in (20, 27):
            box(x, 41, 1, 4, STEEL)
    if gear == "radio":
        box(20, 38, 3, 4, INK)
        box(20, 36, 1, 3, EDGE)
        spot(21, 39, CYAN)
        box(24, 40, 3, 1, stripe)
    if gear in ("sling", "harness"):
        for n in range(8):
            box(20 + n, 36 + n, 1, 3, trim)
            spot(20 + n, 37 + n, stripe, -30)
            if gear == "harness":
                box(27 - n, 36 + n, 1, 3, trim)
                spot(27 - n, 37 + n, stripe)
    if gear == "reflector":
        for x in (21, 26, 33, 38):
            box(x, 36, 1, 8, WHITE)
        box(16, 42, 24, 1, WHITE)
        box(16, 43, 24, 1, GOLD)
    for (x, y), (ox, oy) in (((40, 16), (40, 32)), ((32, 48), (48, 48))):
        faces(x, y, 4, 12, 4, shirt)
        for face in range(4):
            u, v = x + face * 4, y + 4
            fill(u, v + 9, 4, 3, trim, 5)
            box(u, v + 7, 4, 1, shirt, -20)
            box(u + 1, v + 10, 2, 1, trim, 17)
            box(u, v + 3, 4, 2, stripe)
            if head not in ("knit", "work", "cap"):
                fill(ox + face * 4, oy + 4, 4, 3, vest, 0)
                box(ox + face * 4, oy + 4, 4, 1, vest, 22)
            if gear == "medic":
                box(ox + face * 4 + 1, oy + 6, 1, 3, RED)
                box(ox + face * 4, oy + 7, 3, 1, RED)
            if gear == "reflector":
                box(ox + face * 4, oy + 7, 4, 1, WHITE)

    for (x, y), (ox, oy) in (((0, 16), (0, 32)), ((16, 48), (0, 48))):
        faces(x, y, 4, 12, 4, pants)
        for face in range(4):
            u, v = x + face * 4, y + 4
            fill(u, v + 9, 4, 3, trim, -3)
            box(u, v + 11, 4, 1, INK)
            box(u, v + 4, 4, 1, pants, -14)
            if face == 1:
                box(u + 1, v + 9, 2, 1, pants, 12)
                box(ox + 4, oy + 9, 4, 3, EDGE)
                box(ox + 5, oy + 9, 2, 2, vest)
                box(ox + 5, oy + 9, 2, 1, vest, 19)
            if face in (0, 2):
                fill(ox + face * 4, oy + 5, 4, 3, vest, 2)
                box(ox + face * 4, oy + 6, 4, 1, vest, -22)
        fill(x + 8, y, 4, 4, INK, 0)
    return img


def main():
    items = ROOT / "textures/item/terminal"
    entities = ROOT / "textures/entity/terminal"
    models = ROOT / "models/item/terminal"
    for folder in (items, entities, models):
        folder.mkdir(parents=True, exist_ok=True)
    for key in ICON_KEYS:
        icon(key).save(items / (key + ".png"), optimize=True)
        model = {
            "parent": "minecraft:item/generated",
            "textures": {"layer0": "cs2ai:item/terminal/" + key},
        }
        (models / (key + ".json")).write_text(
            json.dumps(model, indent=2) + "\n", encoding="utf-8", newline="\n"
        )
    for key in STYLES:
        skin(key).save(entities / (key + ".png"), optimize=True)


if __name__ == "__main__":
    main()
