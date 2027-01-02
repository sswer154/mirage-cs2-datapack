"""Write a new, self-contained Java 1.21.1 world archive. Never opens a user's save."""

from __future__ import annotations

import argparse
import gzip
import hashlib
import json
import zlib
from pathlib import Path
from struct import pack

import numpy as np
from build import DEST, SCHEM, harbor, make_plan, read_schem
from fittings import fittings
from plan import POINTS
from trial import packed, trial
from walk import audit
from world import ANCHOR, HIGH, LOW, D, W

VERSION = 3955
NAME = "Terminal-1.21.1-v2.2"
WORLD = "Terminal-1.21.1-world.zip"
PACK = "Terminal-Trial.zip"


def string(value):
    # Keys and values here contain BMP characters only and no embedded NULs.
    data = value.encode("utf-8")
    return pack(">H", len(data)) + data


def tag(kind, key, value):
    return bytes([kind]) + string(key) + value


def fields(**items):
    return b"".join(tag(t, k, v) for k, (t, v) in items.items()) + b"\0"


def compound(**items):
    return 10, fields(**items)


def strings(*values):
    return 9, pack(">Bi", 8, len(values)) + b"".join(map(string, values))


def structs(rows):
    return 9, pack(">Bi", 10, len(rows)) + b"".join(rows)


def text(s):
    return 8, string(s)


def byte(n):
    return 1, pack(">b", n)


def number(n):
    return 3, pack(">i", n)


def long(n):
    return 4, pack(">q", n)


def level_dat():
    x, y, z = ANCHOR
    # Beyond the edge of the authored chunks keep the horizon at the port
    # waterline, including the view back to the mainland from the hovercraft.
    sea = compound(
        biome=text("minecraft:plains"),
        layers=structs(
            [
                fields(block=text("minecraft:air"), height=number(LOW + 64)),
                fields(block=text("minecraft:deepslate"), height=number(1)),
                fields(block=text("minecraft:water"), height=number(59 - LOW)),
            ]
        ),
        structure_overrides=strings(),
        features=byte(0),
        lakes=byte(0),
    )
    dims = {
        "minecraft:overworld": compound(
            type=text("minecraft:overworld"),
            generator=compound(type=text("minecraft:flat"), settings=sea),
        )
    }
    for key, kind, setting in (("the_nether", "multi_noise", "nether"), ("the_end", "the_end", "end")):
        name = "minecraft:" + key
        extra = {"preset": text("minecraft:nether")} if key == "the_nether" else {}
        dims[name] = compound(
            type=text(name),
            generator=compound(
                type=text("minecraft:noise"),
                settings=text("minecraft:" + setting),
                biome_source=compound(type=text("minecraft:" + kind), **extra),
            ),
        )
    data = compound(
        DataVersion=number(VERSION),
        version=number(19133),
        Version=compound(Name=text("1.21.1"), Id=number(VERSION), Snapshot=byte(0), Series=text("main")),
        LevelName=text("终点站 · 雨夜港区"),
        GameType=number(2),
        allowCommands=byte(1),
        DragonFight=compound(NeedsStateScanning=byte(1), DragonKilled=byte(0), PreviouslyKilled=byte(0)),
        initialized=byte(1),
        Difficulty=byte(0),
        hardcore=byte(0),
        Time=long(0),
        DayTime=long(18000),
        raining=byte(1),
        rainTime=number(24000),
        thundering=byte(0),
        clearWeatherTime=number(0),
        SpawnX=number(x),
        SpawnY=number(y),
        SpawnZ=number(z),
        SpawnAngle=(5, pack(">f", 90)),
        GameRules=compound(
            spawnRadius=text("0"),
            doFireTick=text("false"),
            doMobSpawning=text("false"),
            doTileDrops=text("false"),
            doDaylightCycle=text("false"),
            doWeatherCycle=text("false"),
            keepInventory=text("true"),
            doPatrolSpawning=text("false"),
            doTraderSpawning=text("false"),
        ),
        DataPacks=compound(Enabled=strings("vanilla", "file/" + PACK), Disabled=strings()),
        WorldGenSettings=compound(
            seed=long(1339), generate_features=byte(0), bonus_chest=byte(0), dimensions=compound(**dims)
        ),
    )
    return gzip.compress(tag(10, "", fields(Data=data)), mtime=0)


def block_tag(state):
    name, _, data = state.partition("[")
    props = {}
    if data:
        properties = dict(pair.split("=") for pair in data.removesuffix("]").split(","))
        props["Properties"] = compound(**{key: text(value) for key, value in properties.items()})
    return fields(Name=text(name), **props)


def block_states(section, nbt):
    ids, idx = np.unique(section.ravel(), return_inverse=True)
    palette = structs([nbt[i] for i in ids])
    if len(ids) == 1:
        return compound(palette=palette)
    # Java Edition stores x fastest, then z, then y. No entry straddles two longs.
    bits = max(4, (len(ids) - 1).bit_length())
    per = 64 // bits
    rows = np.pad(idx.ravel(), (0, (-idx.size) % per)).astype(np.uint64).reshape(-1, per)
    words = np.bitwise_or.reduce(rows << (np.arange(per, dtype=np.uint64) * bits), axis=1)
    return compound(palette=palette, data=(12, pack(">i", words.size) + words.astype(">u8").tobytes()))


def sign_fields(lines):
    def side(rows):
        return compound(
            messages=strings(*(json.dumps({"text": line}, ensure_ascii=False) for line in rows)),
            color=text("black"),
            has_glowing_text=byte(0),
        )

    return dict(
        front_text=side(lines),
        back_text=side([""] * 4),
        is_waxed=byte(1),
    )


def sign_data(x, y, z, lines):
    return fields(id=text("minecraft:sign"), x=number(x), y=number(y), z=number(z), **sign_fields(lines))


def chunk(cx, cz, blocks, nbt, barrel, signs):
    top = HIGH // 16
    first = LOW // 16
    x, z = 16 * cx, 16 * cz
    stack = np.zeros(((top - first + 1) * 16, 16, 16), dtype=np.uint16)
    stack[LOW % 16 : LOW % 16 + len(blocks)] = blocks[:, z : z + 16, x : x + 16]
    sections = []
    entities = list(signs)
    for i in range(first, top + 1):
        part = stack[(i - first) * 16 : (i - first + 1) * 16]
        sections.append(
            fields(
                Y=byte(i),
                biomes=compound(palette=strings("minecraft:plains")),
                block_states=block_states(part, nbt),
            )
        )
        for yy, zz, xx in np.argwhere(barrel[part]):
            entities.append(
                fields(
                    id=text("minecraft:barrel"),
                    x=number(x + xx),
                    y=number(16 * i + yy),
                    z=number(z + zz),
                    Items=structs([]),
                )
            )
    raw = tag(
        10,
        "",
        fields(
            DataVersion=number(VERSION),
            xPos=number(cx),
            zPos=number(cz),
            yPos=number(-4),
            Status=text("minecraft:full"),
            LastUpdate=long(0),
            InhabitedTime=long(0),
            isLightOn=byte(0),
            sections=structs(sections),
            block_entities=structs(entities),
            block_ticks=structs([]),
            fluid_ticks=structs([]),
            structures=compound(starts=compound(), References=compound()),
        ),
    )
    return zlib.compress(raw, 6)


def store(files, directory, cx, cz, data):
    key = f"{directory}/r.{cx // 32}.{cz // 32}.mca"
    if key not in files:
        files[key] = bytearray(8192)
    region = files[key]
    used = (len(data) + 5 + 4095) // 4096
    offset = len(region) // 4096
    index = (cx % 32 + (cz % 32) * 32) * 4
    region[index : index + 4] = pack(">I", (offset << 8) | used)
    region.extend(pack(">IB", len(data) + 1, 2) + data)
    region.extend(bytes((-len(region)) % 4096))


def display_chunks():
    """Only the standalone world saves its props. Live rounds own ephemeral displays."""
    chunks = {}
    serial = 0
    for name, parts in fittings().items():
        x, y, z = POINTS[name]
        for mat, u, v, w, sx, sy, sz in parts:
            serial += 1
            px, py, pz = x + u / 16, y + v / 16, z + w / 16
            matrix = [sx / 16, 0, 0, 0, 0, sy / 16, 0, 0, 0, 0, sz / 16, 0, 0, 0, 0, 1]
            entity = fields(
                id=text("minecraft:block_display"),
                UUID=(11, pack(">5I", 4, 0x2A5233AE, 0x493F46DE, 0x9B62576B, serial)),
                Pos=(9, pack(">Bi3d", 6, 3, px, py, pz)),
                Invulnerable=byte(1),
                block_state=compound(Name=text("minecraft:" + mat)),
                transformation=(9, pack(">Bi16f", 5, 16, *matrix)),
            )
            chunks.setdefault((int(px) // 16, int(pz) // 16), []).append(entity)
    for (cx, cz), group in sorted(chunks.items()):
        data = fields(
            DataVersion=number(VERSION), Position=(11, pack(">iii", 2, cx, cz)), Entities=structs(group)
        )
        yield cx, cz, zlib.compress(tag(10, "", data), 6)


def regions(blocks, palette, placards):
    signs = {}
    for (x, y, z), lines in placards.items():
        signs.setdefault((x // 16, z // 16), []).append(sign_data(x, y, z, lines))
    nbt = [block_tag(s) for s in palette]
    barrel = np.array([s.partition("[")[0] == "minecraft:barrel" for s in palette])
    files = {}
    for cz in range(D // 16):
        for cx in range(W // 16):
            data = chunk(cx, cz, blocks, nbt, barrel, signs.get((cx, cz), ()))
            store(files, "region", cx, cz, data)
    for cx, cz, data in display_chunks():
        store(files, "entities", cx, cz, data)
    return files


def export(source):
    b = harbor()
    path = source / SCHEM
    vol, palette, _offset, meta = read_schem(path, return_metadata=True)
    if palette != b.palette or not np.array_equal(vol, b.blocks) or meta["minimum"] != (0, LOW, 0):
        raise ValueError("Use build.py to regenerate the schematic before exporting the trial world")
    routes = []
    audit(vol, palette, make_plan(b, meta, hashlib.sha256(path.read_bytes()).hexdigest()), detail=routes)
    paths = {r["id"]: r["cells"] for r in routes}
    files = regions(vol, palette, b.placards)
    files["level.dat"] = level_dat()
    files["datapacks/" + PACK] = trial(b, paths)
    return packed({NAME + "/" + name: body for name, body in files.items()})


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--source", type=Path, default=DEST, help="directory containing the built schematic"
    )
    parser.add_argument(
        "--out", type=Path, default=DEST / WORLD, help="new zip archive, never an installed saves folder"
    )
    parser.add_argument(
        "--check", action="store_true", help="check reproducibility on the build host without writing"
    )
    args = parser.parse_args()
    if args.out.suffix.lower() != ".zip":
        parser.error("expected a .zip archive")
    raw = export(args.source)
    if args.check:
        if args.out.read_bytes() != raw:
            raise ValueError("Archive differs from build output. Recheck the Python and zlib versions.")
    else:
        args.out.parent.mkdir(exist_ok=True, parents=True)
        args.out.write_bytes(raw)
    print(args.out, len(raw), hashlib.sha256(raw).hexdigest())
