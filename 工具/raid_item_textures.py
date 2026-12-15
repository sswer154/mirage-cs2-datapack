"""Produce or check the four Icebreaker item icons in the existing Minecraft 1.21.1 pack.

python -X utf8 工具/raid_item_textures.py --write --preview path/to/raid_items.png
python -X utf8 工具/raid_item_textures.py [--client path/to/1.21.1.jar]

Only the four item overrides and their own cs2: models/textures are updated.
All icon pixels are drawn here from scratch. No game texture is copied.
"""
from __future__ import annotations

import argparse
import json
import os
from pathlib import Path
import struct
import tempfile
from zipfile import ZipFile, ZipInfo, ZIP_DEFLATED
import zlib

PACK = Path(__file__).resolve().parents[1] / "资源包/cs2_bomb_resourcepack.zip"
ITEMS = {
    "green_flare": ("lime_candle", 726001),
    "engine_keycard": ("paper", 726002),
    "blowtorch": ("blaze_rod", 726003),
    "c4": ("brick", 726004),
}
# Light arrives from upper left. The same ink, steel and warm highlights bind the set.
PALETTE = {
    ".": "00000000", "k": "0e1726", "s": "24354b", "b": "45607c", "m": "7796ad",
    "l": "b6d2df", "w": "effdff", "p": "ffefb2", "y": "ffc64c", "o": "ef8021",
    "n": "b1441e", "u": "76341f", "r": "dc3838", "a": "ff7360", "d": "911f33",
    "v": "571d32", "T": "103e60", "B": "136d99", "A": "16b2d8", "C": "52e7f6",
    "I": "befcff", "g": "0d5346", "G": "0a985b", "f": "20dc6d", "F": "88ff73",
    "L": "d6ff9b", "H": "f5ffdc", "h": "6df88442", "N": "172535", "D": "c6c6c6",
}
RGBA = {key: bytes.fromhex(value + ("ff" if len(value) == 6 else "")) for key, value in PALETTE.items()}


class Tile:
    def __init__(self):
        self.rows = [["."] * 32 for _ in range(32)]

    def box(self, x, y, right, bottom, color, cut=0):
        for j in range(y, bottom + 1):
            for i in range(x, right + 1):
                if min(i - x, right - i) + min(j - y, bottom - j) >= cut:
                    self.rows[j][i] = color

    def stamp(self, x, y, *lines):
        for j, line in enumerate(lines, y):
            for i, color in enumerate(line, x):
                if color != ".":
                    self.rows[j][i] = color

    def glint(self, x, y, rays, center):
        self.stamp(x - 1, y - 1, "." + rays + ".", rays + center + rays, "." + rays + ".")


def flare(tile):
    # In this rotated coordinate system each strip follows the SW-NE grip axis.
    for y in range(32):
        for x in range(32):
            along, side = x - y + 23, x + y - 31
            a = abs(side)
            color = "."
            if 0 <= along <= 46 and a <= 6 and min(along, 46 - along) >= max(0, a - 3):
                color = "k"
                if 1 <= along <= 45 and a <= 4:
                    color = "mbslbsbss"[side + 4]
                    if 4 <= along <= 12:
                        color = "bmsbsbsss"[side + 4] if along % 4 < 2 else "skbbssksk"[side + 4]
                    if along in (2, 13, 14, 43):
                        color = "opyyyooun"[side + 4]
                    if along in (3, 12, 16, 41, 44):
                        color = "k"
                    if 17 <= along <= 40:
                        color = "fLHHHLFfG"[side + 4]
                elif 18 <= along <= 39 and a == 5:
                    color = "G" if side > 0 else "F"
            if 19 <= along <= 39 and 7 <= a <= 8:
                color = "h"
            if 12 <= along <= 16 and 5 <= a <= 7:
                color = "k" if a == 7 or along in (12, 16) else ("m" if side < 0 else "b")
            tile.rows[y][x] = color
    tile.glint(13, 5, "f", "H")
    tile.glint(26, 16, "G", "L")
    tile.box(9, 9, 9, 9, "F")
    tile.box(22, 20, 22, 20, "F")


def card(t):
    t.box(1, 5, 30, 27, "k", 3)
    t.box(2, 6, 29, 26, "b", 2)
    t.box(2, 6, 29, 24, "l", 2)
    t.box(3, 6, 27, 7, "w", 1)
    t.box(3, 8, 28, 23, "B", 1)
    t.box(3, 8, 28, 11, "T", 1)
    t.box(11, 7, 20, 10, "m", 1)
    t.box(12, 7, 19, 9, "k", 1)
    t.box(4, 12, 27, 13, "A")
    t.box(4, 12, 14, 12, "C")
    t.box(4, 14, 14, 22, "T", 1)
    t.box(5, 15, 13, 21, "y", 1)
    t.box(6, 15, 12, 15, "p")
    t.stamp(5, 16, "..o...o..", "ooo...ooo", "..oppyo..", "ooo...ooo", "..o...o..")
    # Universal locked-door icon. No room name or alphabetic code.
    t.stamp(17, 10, "...TTTT...", "..TIIIIT..", ".TIITTIIT.",
            ".TII..IIT.", ".TII..IIT.", "TwwwwwwwwT", "TwIIIIIIwT",
            "TwIIkkIIwT", "TwIIkkIIwT", "TwIIkkIIwT", "TwIIIIIIwT", ".TCCCCCCT.")
    t.box(18, 22, 25, 22, "T")
    t.box(6, 25, 16, 25, "m")
    t.box(23, 25, 26, 25, "C")


def torch(t):
    # Broad orange silhouette and a cold blue plume distinguish this from the signal baton.
    t.box(21, 14, 29, 26, "k", 2)
    t.box(22, 15, 28, 25, "b", 1)
    t.box(22, 16, 27, 23, "s", 1)
    t.box(22, 17, 26, 22, "k", 1)
    t.box(22, 18, 25, 21, ".")
    t.box(24, 15, 27, 15, "l")
    t.box(17, 7, 23, 16, "k", 1)
    t.box(18, 8, 22, 13, "n")
    t.box(19, 8, 20, 13, "y")
    t.box(10, 6, 21, 11, "k", 1)
    t.box(11, 7, 21, 10, "o", 1)
    t.box(12, 7, 20, 7, "p")
    t.box(12, 8, 19, 8, "y")
    t.box(10, 5, 15, 12, "k", 1)
    t.box(11, 6, 14, 11, "m")
    t.box(11, 6, 14, 7, "l")
    t.box(11, 10, 14, 11, "s")
    t.stamp(1, 1, ".A..........", "..CA........", "A.ACCBA.....",
            "BAACCCABB...", ".BACIICCAT..", ".TACIIIIIB..", "..TCIwwwwB..",
            "...BCIwwwB..", "....BCCIIB..", ".....TAAAT..", ".......TT...")
    t.box(13, 12, 24, 16, "k", 1)
    t.box(14, 13, 23, 14, "m")
    t.box(15, 13, 18, 13, "w")
    t.box(10, 15, 25, 30, "k", 3)
    t.box(11, 16, 24, 29, "n", 2)
    t.box(11, 16, 22, 27, "o", 2)
    t.box(12, 16, 19, 27, "y", 1)
    t.box(13, 17, 15, 26, "p", 1)
    t.box(11, 20, 24, 24, "s")
    t.box(13, 20, 15, 24, "b")
    t.stamp(16, 19, "..p..", ".py..", ".pyy.", "pywyo", "pywyo", ".oyo.")
    t.box(12, 28, 23, 29, "b", 1)
    t.box(13, 28, 18, 28, "l")


def case(t):
    # Abstract sealed mission crate. Lettering is the only mission marking.
    t.box(9, 3, 22, 10, "k", 2)
    t.box(10, 4, 21, 9, "b", 1)
    t.box(12, 4, 19, 4, "l")
    t.box(12, 6, 19, 9, "k")
    t.box(13, 7, 18, 8, ".")
    t.box(1, 8, 30, 28, "k", 3)
    t.box(2, 9, 29, 27, "v", 2)
    t.box(2, 9, 29, 25, "d", 2)
    t.box(3, 9, 28, 24, "r", 2)
    t.box(4, 9, 27, 10, "a", 1)
    t.box(6, 9, 15, 9, "p")
    t.box(2, 11, 3, 21, "a")
    t.box(4, 12, 27, 23, "v", 2)
    t.box(5, 13, 26, 22, "d", 1)
    t.box(6, 13, 24, 21, "r", 1)
    for x in (2, 25):
        t.box(x, 10, x + 4, 13, "k", 1)
        t.box(x + 1, 10, x + 3, 12, "b", 1)
        t.box(x + 1, 10, x + 3, 10, "l")
        t.box(x, 22, x + 4, 26, "k", 1)
        t.box(x + 1, 23, x + 3, 25, "b", 1)
        t.box(x + 1, 23, x + 3, 23, "m")
    t.stamp(8, 14, ".wwwwww..ww..ww.", "wwwwwww..ww..ww.", "ww.......ww..ww.",
            "ww.......wwwwww.", "ww........ppppp.", "wwwwwww......ww.", ".pppppp......pp.")
    t.box(10, 24, 21, 24, "a")
    t.box(8, 26, 23, 26, "d")


def png(rows):
    def chunk(kind, payload):
        return struct.pack(">I", len(payload)) + kind + payload + struct.pack(">I", zlib.crc32(kind + payload))
    header = struct.pack(">IIBBBBB", len(rows[0]), len(rows), 8, 6, 0, 0, 0)
    rgb = b"".join(b"\0" + b"".join(RGBA[p] for p in row) for row in rows)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header) + chunk(b"IDAT", zlib.compress(rgb, 9)) + chunk(b"IEND", b"")


def icons():
    result = {}
    for name, draw in zip(ITEMS, (flare, card, torch, case), strict=True):
        tile = Tile()
        draw(tile)
        result[name] = tile.rows
    return result


def preview(path, tiles):
    # Top row shows the full 32 px grid. Lower rows simulate bright/dark inventories.
    sheet = []
    for color, scale in (("N", 6), ("D", 2), ("N", 1)):
        pad = 20 if scale > 1 else 12
        for y in range(-pad, 32 * scale + pad):
            row = [color] * 960
            if 0 <= y < 32 * scale:
                for i, tile in enumerate(tiles.values()):
                    x0 = i * 240 + 120 - 16 * scale
                    for x, pixel in enumerate(tile[y // scale]):
                        if pixel != ".":
                            row[x0 + x * scale:x0 + (x + 1) * scale] = [pixel] * scale
            sheet.append(row)
    path.write_bytes(png(sheet))


def encode(value):
    return (json.dumps(value, ensure_ascii=False, indent=2) + "\n").encode("utf-8")


def model_path(item):
    return f"assets/minecraft/models/item/{item}.json"


def vanilla(item):
    parent = "handheld" if item == "blaze_rod" else "generated"
    return {"parent": "minecraft:item/" + parent, "textures": {"layer0": "minecraft:item/" + item}}


def require(condition, message):
    if not condition:
        raise ValueError(message)


def override(cmd, model):
    return {"predicate": {"custom_model_data": cmd}, "model": "cs2:item/" + model}


def generate(pack, tiles, client):
    changes = {}
    for key, (item, cmd) in ITEMS.items():
        path = model_path(item)
        base = vanilla(item)
        if client:
            require(json.loads(client.read(path)) == base, f"unexpected vanilla model: {item}")
        current = json.loads(pack.get(path, encode(base)))
        previous = current.pop("overrides", [])
        require(current == base, f"base model changed: {path}")
        name = "raid_" + key
        reset = "raid_default_" + item
        new = [override(cmd, name), override(cmd + 1, reset)]
        # 1.21.1 picks the last matching lower bound. A reset protects unrelated higher IDs.
        clean = [rule for rule in previous if rule not in new]
        if item == "paper":
            cards = [override(723001 + i, f"smoke_card_{i}") for i in range(4)]
            cards.extend((override(724001, "surgery_kit"), override(724002, "golden_star")))
            require(all(rule in clean for rule in cards), "missing original paper overrides")
        for rule in clean:
            require(rule["predicate"].get("custom_model_data") not in (cmd, cmd + 1), f"collision: {rule}")
        rules = sorted(clean + new, key=lambda r: r["predicate"]["custom_model_data"])
        changes[path] = encode(dict(base, overrides=rules))
        changes[f"assets/cs2/models/item/{reset}.json"] = encode(base)
        changes[f"assets/cs2/models/item/{name}.json"] = encode({
            "parent": "minecraft:item/generated", "textures": {"layer0": "cs2:item/" + name}})
        changes[f"assets/cs2/textures/item/{name}.png"] = png(tiles[key])
    return changes


def verify(pack, expected):
    require(json.loads(pack["pack.mcmeta"])["pack"]["pack_format"] == 34, "expected Minecraft 1.21.1")
    for path, data in expected.items():
        require(pack.get(path) == data, f"missing or outdated: {path}")
    for key, (item, cmd) in ITEMS.items():
        model = json.loads(pack[model_path(item)])
        rules = model["overrides"]
        def selected(number):
            return next((r["model"] for r in reversed(rules)
                         if r["predicate"]["custom_model_data"] <= number), None)
        target = "cs2:item/raid_" + key
        require(selected(0) is None and selected(cmd - 1) != target, item + " low IDs")
        require(selected(cmd) == target and selected(cmd + 1) == "cs2:item/raid_default_" + item, item + " range")
        require(selected(9999999) != target, item + " high IDs")
        for rule in rules:
            require(selected(rule["predicate"]["custom_model_data"]) == rule["model"], "shadowed " + str(rule))
            ref = rule["model"].split(":")
            if ref[0] != "cs2":
                continue
            textures = json.loads(pack[f"assets/cs2/models/{ref[1]}.json"])["textures"]
            for layer in textures.values():
                if layer.startswith("cs2:"):
                    require("assets/cs2/textures/" + layer[4:] + ".png" in pack, "missing " + layer)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--write", action="store_true")
    parser.add_argument("--preview", type=Path)
    parser.add_argument("--client", type=Path, help="1.21.1 vanilla client or client-extra JAR")
    args = parser.parse_args()
    with ZipFile(PACK) as source:
        require(source.testzip() is None and len(source.namelist()) == len(set(source.namelist())), "invalid ZIP")
        info = source.infolist()
        files = {entry.filename: source.read(entry) for entry in info}
        comment = source.comment
    tiles = icons()
    if args.preview:
        preview(args.preview, tiles)
    if args.client:
        with ZipFile(args.client) as jar:
            require(json.loads(jar.read("version.json"))["id"] == "1.21.1", "wrong Minecraft version")
            changes = generate(files, tiles, jar)
    else:
        changes = generate(files, tiles, None)
    if args.write and any(files.get(k) != v for k, v in changes.items()):
        with tempfile.NamedTemporaryFile(dir=PACK.parent, delete=False) as output:
            temp = Path(output.name)
        try:
            with ZipFile(temp, "w") as dest:
                dest.comment = comment
                for entry in info:
                    dest.writestr(entry, changes.get(entry.filename, files[entry.filename]))
                for key in sorted(changes.keys() - files.keys()):
                    dest.writestr(ZipInfo(key), changes[key], compress_type=ZIP_DEFLATED)
            with ZipFile(temp) as dest:
                require(dest.testzip() is None, "output ZIP failed CRC")
                result = {name: dest.read(name) for name in dest.namelist()}
                require(result == files | changes, "unrelated files changed")
                verify(result, changes)
            os.replace(temp, PACK)
        finally:
            temp.unlink(missing_ok=True)
    with ZipFile(PACK) as final:
        verify({name: final.read(name) for name in final.namelist()}, changes)
    print("PASS: 4 raid icons, original paper overrides, model references, ordinary and high IDs, ZIP CRC")


if __name__ == "__main__":
    main()
