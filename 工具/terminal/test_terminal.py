"""Inspect the distributed world directly, including every section and gated traversal."""

import gzip
import json
import re
import tempfile
from pathlib import Path
import unittest
import zlib
from collections import Counter, deque
from io import BytesIO
from struct import unpack_from
from zipfile import ZipFile

import numpy as np
from bounds import assignments, navigable, warehouse_mask
from build import COORDS, DEST, SCHEM, harbor, read_schem
from metro_schem import _decode
from segments import export
from fittings import fittings
from plan import BUND_CROSSINGS, GATES, LOCKERS, POINTS, PUMP_DRIVES, ROUTE, SALLY, SHAFT, VIA
from save import NAME, PACK, VERSION, WORLD
from security import open_phase, prove
from survey import MASTS
from trial import ACTIONS, FOLDER, TAG
from walk import TOUCH, Walking
from world import ANCHOR, DIRECTIONS, HIGH, LOW, D, W, state


def nbt(raw):
    """Read just the NBT tag types used in these new, unplayed chunks and level.dat."""
    f = BytesIO(raw)

    def integer(n):
        return int.from_bytes(f.read(n), "big", signed=True)

    def string():
        return f.read(integer(2)).decode()

    def payload(t):
        if t in (1, 2, 3, 4):
            return integer({1: 1, 2: 2, 3: 4, 4: 8}[t])
        if t == 7:
            return f.read(integer(4))
        if t == 5:
            return unpack_from(">f", f.read(4))[0]
        if t == 6:
            return unpack_from(">d", f.read(8))[0]
        if t == 11:
            return [integer(4) for _ in range(integer(4))]
        if t == 8:
            return string()
        if t == 9:
            kind = integer(1)
            return [payload(kind) for _ in range(integer(4))]
        if t == 10:
            record = {}
            while kind := integer(1):
                name = string()
                record[name] = payload(kind)
            return record
        if t == 12:
            return np.frombuffer(f.read(integer(4) * 8), dtype=">u8")
        raise ValueError(("unexpected world tag", t))

    if f.read(3) != b"\x0a\0\0":
        raise ValueError("expected unnamed compound")
    result = payload(10)
    if f.read(1):
        raise ValueError("bytes after root")
    return result


def section(blocks, ids):
    entries = blocks["palette"]
    palette = np.asarray([ids[state(e["Name"], **e.get("Properties", {}))] for e in entries], np.uint16)
    if len(entries) == 1:
        return np.full((16, 16, 16), palette[0], np.uint16)
    bits = max(4, (len(palette) - 1).bit_length())
    shifts = np.arange(64 // bits, dtype=np.uint64) * bits
    packed = blocks["data"][:, None]
    keys = ((packed >> shifts) & ((1 << bits) - 1)).ravel()[:4096]
    return palette[keys].reshape(16, 16, 16)


def regions():
    for x in range(0, W, 512):
        for z in range(0, D, 512):
            yield x // 16, z // 16, f"region/r.{x // 512}.{z // 512}.mca"


class Rehearsal(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        with ZipFile(DEST / WORLD) as archive:
            cls.files = {key.removeprefix(NAME + "/"): archive.read(key) for key in archive.namelist()}
        with ZipFile(BytesIO(cls.files["datapacks/" + PACK])) as trial:
            cls.functions = {}
            for path in trial.namelist():
                body = trial.read(path).decode("utf-8")
                if path.startswith(FOLDER):
                    cls.functions[path.removeprefix(FOLDER).removesuffix(".mcfunction")] = body
                else:
                    json.loads(body)

    def test_fresh_night(self):
        self.assertEqual(
            {k for k in self.files if not k.startswith("entities/")},
            {"level.dat", "datapacks/" + PACK, *(k for _, _, k in regions())},
        )
        data = nbt(gzip.decompress(self.files["level.dat"]))["Data"]
        self.assertEqual((data["DataVersion"], data["GameType"], data["Difficulty"]), (VERSION, 2, 0))
        self.assertEqual((data["DayTime"], data["raining"], data["thundering"]), (18000, 1, 0))
        for key in ("doDaylightCycle", "doWeatherCycle", "doMobSpawning"):
            self.assertEqual(data["GameRules"][key], "false")
        self.assertEqual(tuple(data["Spawn" + k] for k in "XYZ"), ANCHOR)
        self.assertIn("file/" + PACK, data["DataPacks"]["Enabled"])
        self.assertNotIn("Player", data)
        flat = data["WorldGenSettings"]["dimensions"]["minecraft:overworld"]["generator"]["settings"]
        layers = flat["layers"]
        self.assertEqual(sum(r["height"] for r in layers) - 64, 60)
        self.assertEqual(layers[-1], {"block": "minecraft:water", "height": 7})

    def test_details(self):
        expected = Counter()
        for name, parts in fittings().items():
            x, y, z = POINTS[name]
            for mat, u, v, w, a, h, d in parts:
                expected[mat, x + u / 16, y + v / 16, z + w / 16, a / 16, h / 16, d / 16] += 1
        actual = Counter()
        ids = set()
        for name, data in self.files.items():
            if not name.startswith("entities/"):
                continue
            for i in range(1024):
                start = unpack_from(">I", data, i * 4)[0] >> 8
                if not start:
                    continue
                base = start * 4096
                n, kind = unpack_from(">IB", data, base)
                self.assertEqual(kind, 2)
                chunk = nbt(zlib.decompress(data[base + 5 : base + 4 + n]))
                cx, cz = chunk["Position"]
                self.assertEqual((i, name), (cx % 32 + 32 * (cz % 32), f"entities/r.{cx//32}.{cz//32}.mca"))
                for prop in chunk["Entities"]:
                    self.assertEqual(prop["id"], "minecraft:block_display")
                    key = tuple(prop["UUID"])
                    self.assertNotIn(key, ids)
                    ids.add(key)
                    x, y, z = prop["Pos"]
                    self.assertEqual((int(x) // 16, int(z) // 16), (cx, cz))
                    matrix = prop["transformation"]
                    material = prop["block_state"]["Name"].removeprefix("minecraft:")
                    actual[material, x, y, z, matrix[0], matrix[5], matrix[10]] += 1
        self.assertEqual(actual, expected)

    def test_campaign_furniture_fallback(self):
        plain = fittings()
        campaign = fittings(campaign=True)
        names = set()
        budget = 0
        for key, scene in campaign.items():
            fallback = []
            limit = 0
            for item in scene:
                if isinstance(item, list):
                    limit += 1
                    fallback.append(item)
                    continue
                model = item["model"]
                names.add(model[0].split(":")[0])
                if model[0] == "yuushya:large_water_bottle":
                    self.assertEqual(item.get("form", 0), 0 if key == "second" else 1)
                else:
                    self.assertNotIn("form", item)
                self.assertEqual(len(model), 7)
                self.assertIn(item.get("facing", "north"), DIRECTIONS)
                self.assertTrue(all(-256 <= v <= 256 for v in model[1:4]))
                self.assertTrue(all(1 <= v <= 128 for v in model[4:]))
                limit += max(1, len(item["fallback"]))
                fallback.extend(item["fallback"])
            self.assertEqual(fallback, plain.get(key, []), key)
            self.assertLessEqual(limit, 96)
            budget += limit
        self.assertEqual(names, {"create", "yuushya"})
        self.assertLessEqual(budget, 640)
        self.assertTrue(all(key in campaign for key in plain))
        self.assertTrue(all(":" not in row[0] for scene in plain.values() for row in scene))

    def test_regions_and_progression(self):
        """Recover the grid from the archive before attempting jumps and shortcuts."""
        b = harbor()
        ids = {name: i for i, name in enumerate(b.palette)}
        barrels = set()
        signs = {}
        actual = np.zeros_like(b.blocks)
        ys = range(LOW // 16, HIGH // 16 + 1)
        for startx, startz, path in regions():
            data = self.files[path]
            used = {0, 1}
            for i in range(1024):
                location = unpack_from(">I", data, i * 4)[0]
                cx, cz = startx + i % 32, startz + i // 32
                if cx >= W // 16 or cz >= D // 16:
                    self.assertEqual(location, 0)
                    continue
                start, size = location >> 8, location & 255
                span = range(start, start + size)
                self.assertTrue(used.isdisjoint(span))
                used.update(span)
                length, encoding = unpack_from(">IB", data, start * 4096)
                self.assertEqual(encoding, 2)
                self.assertTrue(1 < length <= size * 4096 - 4)
                chunk = nbt(zlib.decompress(data[start * 4096 + 5 : start * 4096 + 4 + length]))
                self.assertEqual(
                    (chunk["xPos"], chunk["zPos"], chunk["Status"]), (cx, cz, "minecraft:full")
                )
                self.assertEqual([s["Y"] for s in chunk["sections"]], list(ys))
                for s in chunk["sections"]:
                    self.assertEqual(s["biomes"], {"palette": ["minecraft:plains"]})
                    grid = section(s["block_states"], ids)
                    y = s["Y"] * 16
                    a, h = max(y, LOW), min(y + 16, HIGH + 1)
                    self.assertFalse(grid[: a - y].any() or grid[h - y :].any())
                    actual[a - LOW : h - LOW, cz * 16 : cz * 16 + 16, cx * 16 : cx * 16 + 16] = grid[
                        a - y : h - y
                    ]
                for be in chunk["block_entities"]:
                    if be["id"] == "minecraft:sign":
                        pos = be["x"], be["y"], be["z"]
                        self.assertEqual((pos[0] // 16, pos[2] // 16), (cx, cz))
                        self.assertEqual(be["is_waxed"], 1)
                        self.assertNotIn(pos, signs)
                        signs[pos] = tuple(json.loads(s)["text"] for s in be["front_text"]["messages"])
                        self.assertTrue(b.at(*pos).startswith("birch_wall_sign["))
                        continue
                    self.assertEqual((be["id"], be["Items"]), ("minecraft:barrel", []))
                    self.assertNotIn("LootTable", be)
                    p = be["x"], be["y"], be["z"]
                    self.assertNotIn(p, barrels)
                    barrels.add(p)
            self.assertEqual(len(data), 4096 * len(used))
            self.assertEqual(max(used), len(used) - 1)
        self.assertTrue(np.array_equal(b.blocks, actual))
        is_barrel = np.array([s.partition("[")[0] == "minecraft:barrel" for s in b.palette])
        self.assertEqual(barrels, {(x, y + LOW, z) for y, z, x in np.argwhere(is_barrel[actual])})
        self.assertEqual(signs, b.placards)
        self.assertEqual(len(signs), 19)
        self.assertTrue(any("728" in line for lines in signs.values() for line in lines))
        for i in range(1, 11):
            self.assertEqual(sum(f"EP{i:02d}" in lines for lines in signs.values()), 1)
        grate = ids["minecraft:waxed_oxidized_copper_grate[waterlogged=true]"]
        self.assertEqual(np.count_nonzero(actual[62 - LOW] == grate), 31)
        b.blocks = actual
        self.assertEqual(len(prove(b)), 8)

    def test_pump_and_heavy_reset(self):
        b = harbor()
        self.assertTrue(b.at(*POINTS["pier_key"]).startswith("barrel"))
        self.assertEqual(b.at(252, 64, 187), "water[level=0]")
        self.assertEqual(b.at(252, 63, 188), "water[level=0]")
        self.assertEqual(b.at(253, 62, 187), "polished_diorite")
        self.assertEqual(len(PUMP_DRIVES), 7)
        for x, z in PUMP_DRIVES:
            self.assertEqual(b.at(x, 64, z), "chiseled_copper")
            self.assertEqual(b.at(x + 1, 64, z), "polished_andesite")
            self.assertEqual(b.at(x + 2, 64, z), "waxed_weathered_cut_copper")
        (x, _, z), (u, _, w) = SHAFT
        water = b.palette.index("minecraft:water[level=0]")
        basin = b.blocks[63 - LOW : 65 - LOW, z : w + 1, x : u + 1]
        self.assertEqual((basin == water).sum(axis=(1, 2)).tolist(), [269, 269])
        display = self.functions["display"].splitlines()
        for name, lines in (("pump", self.functions["play"].splitlines()), ("refill", display)):
            (command,) = (line for line in lines if line.endswith("function terminal_walk:" + name))
            for a in (x, u):
                for c in (z, 160, w):
                    self.assertIn(f"if loaded {a} 63 {c} ", command)
        (x, y, z), (u, v, w) = GATES["heavy"]
        self.assertEqual((x, y, z, u, v, w), (494, 65, 264, 494, 69, 272))
        for section, start, end in ((16, 264, 271), (17, 272, 272)):
            name = f"restore_heavy/{section}"
            self.assertEqual(
                self.functions[name].splitlines(),
                [
                    f"setblock {x} {h} {c} minecraft:{b.at(x, h, c)}"
                    for h in range(y, v + 1)
                    for c in range(start, end + 1)
                ],
            )
            (gate,) = (line for line in display if line.endswith("function terminal_walk:" + name))
            probe = 270 if section == 16 else start
            self.assertIn(f"if loaded {x} {y} {probe} if block {x} {y} {probe} air", gate)
            self.assertEqual(gate.count("if loaded"), 1)

    def test_low_pier_and_ramp(self):
        b = harbor()
        self.assertEqual(TOUCH["ramp"], (323, 64, 659))
        self.assertEqual(TOUCH["exit"], (323, 66, 674))
        for x, y, z, direction in (
            (125, 64, 648, "west"),
            (323, 64, 668, "south"),
            (323, 65, 669, "south"),
        ):
            self.assertEqual(b.at(x, y, z), f"polished_andesite_stairs[facing={direction},half=bottom]")
        self.assertEqual(b.at(323, 65, 674), "lime_concrete")
        self.assertIn("323 64 659", self.functions["display"])

    def test_muster_and_low_lane(self):
        b = harbor()
        g = Walking(b.blocks[: 72 - LOW], b.palette)
        for x in range(321, 326):
            for z in range(672, 677):
                self.assertIn(b.at(x, 65, z), ("lime_concrete", "green_terracotta"))
                self.assertTrue(g.can((x, 66, z)))
        self.assertTrue(g.can((329, 66, 674)))
        self.assertTrue(g.route((329, 66, 674), TOUCH["exit"]))
        for z in (648, 649):
            for x in range(181, 211):
                self.assertTrue(g.can((x, 64, z)), (x, z))

    def test_pipe_bridge_lanes(self):
        b = harbor()
        g = Walking(b.blocks[: 75 - LOW], b.palette)
        for x in range(365, 368):
            steps = [(x, 65 + min(5, z - 251, 273 - z), z) for z in range(251, 274)]
            self.assertEqual(g.route(steps[0], steps[-1]), steps)
            self.assertEqual(g.route(steps[-1], steps[0]), steps[::-1])
            for u, y, w in steps:
                for h in (y, y + 1):
                    self.assertNotEqual(b.at(u, h, w), "cobweb")
        for x in (364, 368):
            for z in (252, 254, 256, 268, 270, 272):
                self.assertEqual(b.at(x, 66 + min(z - 251, 273 - z), z), "cobweb")
    def test_tank_crossings_from_outside(self):
        b = harbor()
        g = Walking(b.blocks[: 75 - LOW], b.palette)
        g.open("heavy")
        self.assertEqual(len(BUND_CROSSINGS), 12)
        for x, z, face in BUND_CROSSINGS:
            dx, dz = DIRECTIONS[face]
            landing = (x, 68, z)
            feet = [(x - 4 * dx + side * abs(dz), 65, z - 4 * dz + side * abs(dx)) for side in (-1, 1)]
            for p, q in (feet, feet[::-1]):
                path = g.route(p, q)
                self.assertEqual(len(path), 11, (p, q))
                self.assertEqual(path[5], landing)
                # An isolated flight with its foot boxed in passes a
                # landing-to-landing test. Enter from the outside as well.
                self.assertTrue(g.route(TOUCH["kit"], p), p)
                self.assertTrue(g.can((p[0] + (p[0] - q[0]) // 2, 65, p[2] + (p[2] - q[2]) // 2)))

    def test_worldedit_tiles(self):
        whole, palette, origin = read_schem(DEST / SCHEM)
        plan = json.loads((DEST / COORDS).read_text(encoding="utf-8"))
        labels = {tuple(s["position"]): s["lines"] for s in plan["signs"]}
        seen = set()
        with tempfile.TemporaryDirectory(prefix="terminal-tiles-") as folder:
            export(DEST, Path(folder))
            parts = sorted(Path(folder).glob("*.schem"))
            self.assertEqual(len(parts), 36)
            for i, path in enumerate(parts):
                x, z = (i % 9) * 128, (i // 9) * 192
                wanted = whole[:, z:z + 192, x:x + 128]
                root = nbt(gzip.decompress(path.read_bytes()))["Schematic"]
                self.assertEqual(tuple(root["Metadata"]["WorldEdit"]["Origin"]), ANCHOR)
                self.assertEqual(root["Offset"], [origin[0] + x, origin[1], origin[2] + z])
                self.assertEqual((root["Height"], root["Length"], root["Width"]), wanted.shape)
                blocks = root["Blocks"]
                self.assertEqual(blocks["Palette"], {s: n for n, s in enumerate(palette)})
                pieces = _decode(blocks["Data"], wanted.size).reshape(wanted.shape)
                self.assertTrue(np.array_equal(pieces, wanted))
                for tile in blocks["BlockEntities"]:
                    u, v, w = tile["Pos"]
                    p = x + u, LOW + v, z + w
                    self.assertNotIn(p, seen)
                    seen.add(p)
                    state = palette[pieces[v, w, u]]
                    if tile["Id"] == "minecraft:sign":
                        self.assertTrue(state.startswith("minecraft:birch_wall_sign"))
                        lines = tile["Data"]["front_text"]["messages"]
                        self.assertEqual([json.loads(m)["text"] for m in lines], labels.pop(p))
                    else:
                        self.assertEqual(tile["Id"], "minecraft:barrel")
                        self.assertTrue(state.startswith("minecraft:barrel"))
                        self.assertEqual(tile["Data"]["Items"], [])
        self.assertFalse(labels)
        expected = {tuple(int(i) for i in (x, y + LOW, z))
                    for y, z, x in np.argwhere(np.array([p.startswith("minecraft:barrel") for p in palette])[whole])}
        expected.update(tuple(s["position"]) for s in plan["signs"])
        self.assertSetEqual(seen, expected)
        self.assertEqual(len(seen), plan["blockEntityCount"])

    def test_upgrade_coverage(self):
        from upgrade import BOXES, instructions, replacements, slices, verify_selections

        plan = json.loads((DEST / COORDS).read_text(encoding="utf-8"))
        signs = {tuple(s["position"]): s["lines"] for s in plan["signs"]}
        verify_selections(signs)
        damaged = dict(signs)
        damaged[(500, 67, 228)] = ["", "EP07", "配电箱", ""]
        with self.assertRaisesRegex(ValueError, "标牌"):
            verify_selections(damaged)
        data, palette, offset = read_schem(DEST / SCHEM)
        with self.assertRaisesRegex(ValueError, "2.1"):
            replacements(DEST / SCHEM, data, palette, offset, signs)
        lower = np.array(["_door[" in p and "half=lower" in p for p in palette])
        upper = np.array(["_door[" in p and "half=upper" in p for p in palette])
        barrel = np.array([p.startswith("minecraft:barrel") for p in palette])
        cells = barrels = 0
        for box in BOXES:
            section = data[slices(box)]
            cells += section.size
            barrels += int(barrel[section].sum())
            self.assertFalse(lower[section[-1]].any() or upper[section[0]].any(), box)
            self.assertTrue(np.array_equal(lower[section[:-1]], upper[section[1:]]), box)
        self.assertEqual((len(BOXES), cells, barrels), (34, 779707, 27))
        for anchor in [(3982, 65, -2697), (5518, 81, -2697)]:
            commands = instructions(BOXES, anchor).splitlines()
            calls = [line for line in commands if line.startswith("python -B terminal/relight.py ")]
            self.assertEqual(len(calls), 2)
            self.assertIn("--anchor " + " ".join(map(str, anchor)), calls[0])
            self.assertNotIn("--out", calls[0])
            self.assertTrue(calls[1].startswith(calls[0] + " --out "))
            self.assertEqual(commands.count("//paste"), len(BOXES))
            self.assertEqual(commands.count("//paste -n"), len(BOXES))
            delta = tuple(a - b for a, b in zip(anchor, ANCHOR))
            for n, box in enumerate(BOXES, 1):
                i = commands.index(f"//schem load tp21to22_{n:02d}")
                bounds = list(map(int, re.findall(r"-?\d+", commands[i - 1])))[2:]
                self.assertEqual(bounds, [a + b for a, b in zip(box, delta * 2)])

    def test_upgrade_lighting(self):
        from relight import targets, without_light
        from save import byte, compound, fields, number, structs, tag, text
        from struct import pack

        for anchor in (ANCHOR, (3982, 65, -2697), (5518, 81, -2697)):
            plan = targets(anchor)
            self.assertEqual(len(plan), 3)
            self.assertEqual(sum(map(len, plan.values())), 557)
            self.assertEqual(sum(len(m) for group in plan.values() for m in group.values()), 7)

        def sample(lit, length=2048):
            block_light = (7, pack(">i", length) + bytes(length))
            level = {"isLightOn": byte(1)} if lit else {}
            arrays = {"BlockLight": block_light, "SkyLight": block_light} if lit else {}
            # Preserve identically named entries inside mod data.
            block = compound(palette=structs([fields(Name=text("minecraft:stone"))]))
            section = fields(Y=byte(4), block_states=block, **arrays)
            return tag(10, "", fields(DataVersion=number(VERSION), Status=text("minecraft:full"),
                                      xPos=number(42), zPos=number(-9), **level, sections=structs([section]),
                                      extra=compound(isLightOn=byte(1), SkyLight=text("unchanged"))))

        marks = [(674, 65, -140, b"stone")]
        for lit in (False, True):
            self.assertEqual(without_light(sample(lit), 42, -9, marks), sample(False))
        with self.assertRaisesRegex(ValueError, "光照数组"):
            without_light(sample(True, 1), 42, -9, marks)
        with self.assertRaisesRegex(ValueError, "坐标"):
            without_light(sample(True), 43, -9, marks)
        with self.assertRaisesRegex(ValueError, "版本"):
            without_light(sample(True), 42, -9, [(674, 65, -140, b"ice")])

    def test_upgrade_copy(self):
        from relight import rebuild, run, targets

        with tempfile.TemporaryDirectory() as folder:
            home = Path(folder)
            world, out = home / "world", home / "copy"
            (world / "region").mkdir(parents=True)
            (world / "level.dat").write_bytes(self.files["level.dat"])
            (world / "session.lock").write_bytes(b"lock")
            for _, _, name in regions():
                (world / name).write_bytes(self.files[name])

            run(world, ANCHOR)
            self.assertFalse(out.exists())
            with self.assertRaisesRegex(ValueError, "新目录"):
                run(world, ANCHOR, world / "test")
            self.assertFalse((world / "test").exists())
            run(world, ANCHOR, out)
            self.assertFalse((out / "session.lock").exists())
            self.assertEqual((out / "level.dat").read_bytes(), self.files["level.dat"])
            with self.assertRaisesRegex(ValueError, "新目录"):
                run(world, ANCHOR, out)
            for _, _, name in regions():
                self.assertEqual((world / name).read_bytes(), self.files[name])
                self.assertEqual((out / name).read_bytes(), self.files[name])

            # Duplicate an allocated header entry. Never edit overlapping slots.
            plan = targets(ANCHOR)
            name = next(iter(plan))
            path = out / "region" / name
            data = bytearray(path.read_bytes())
            data[4:8] = data[:4]
            path.write_bytes(data)
            with self.assertRaisesRegex(ValueError, "重叠"):
                rebuild(path, plan[name])

    def test_gate_breach_is_detected(self):
        b = harbor()
        open_phase(b, "d3")
        with self.assertRaisesRegex(AssertionError, "d3"):
            prove(b)

    def test_zones_and_cargo(self):
        plan = json.loads((DEST / COORDS).read_text("utf8"))
        mask = np.zeros((D, W), np.uint8)
        for key, zone in enumerate(plan["zones"], 1):
            self.assertEqual(zone["id"], f"Z{key:02}")
            for x, z, a, c in zone["rectanglesXZ"]:
                self.assertTrue(0 <= x <= a < W and 0 <= z <= c < D)
                patch = mask[z : c + 1, x : a + 1]
                self.assertFalse(patch.any())
                patch[:] = key
        self.assertTrue(np.array_equal(mask > 0, navigable()))
        self.assertEqual(set(np.unique(mask)), set(range(11)))
        x, _, z = ANCHOR
        self.assertEqual(mask[z, x], 1)
        for fox in plan["referenceOnly"]["fox"]:
            self.assertEqual(fox["zone"], f"Z{mask[fox['z'], fox['x']]:02}", fox)
        freight = plan["freight"]
        for key, expected in [("containers", 4460), ("railcars", 118), ("loadersXYZ", 67)]:
            records = freight[key]
            self.assertEqual(len(records), expected)
            self.assertEqual(len({tuple(r[:3]) for r in records}), expected)
            for x, y, z, *_ in records:
                self.assertTrue(0 <= x < W and LOW <= y <= HIGH and 0 <= z < D)
        # Oblique boxes, open doors and loads on wagons share bounding rectangles.
        # Check the surveyed positions and classes instead of stamping solid cuboids.
        self.assertEqual(Counter(r[3] for r in freight["containers"]), {6: 3579, 12: 881})
        self.assertTrue(all(0 <= r[4] < 180 and r[5] in (0, 1) for r in freight["containers"]))
        self.assertEqual(
            Counter(r[3] for r in freight["railcars"]), dict(enumerate([17, 30, 41, 17, 7, 6]))
        )
        self.assertEqual(len(freight["trackPolylinesXZ"]), 14)
        self.assertEqual(len(plan["cranes"]), 28)
        self.assertEqual(len(plan["lightSamples"]), 37)

    def test_split_thresholds(self):
        b = harbor()
        g = Walking(b.blocks[: 73 - LOW], b.palette, SALLY)
        for key, relay in (("armory_lock", "armory_lock"), ("ep2", "pump_gate"), ("d3", "d3")):
            (x, y, z), (u, v, w) = GATES[relay]
            ends = np.s_[y - LOW : v - LOW + 1, z : w + 1, x : u + 1]
            self.assertTrue(g.blocks[ends].all(), key)
            g.open(key)
            self.assertFalse(g.blocks[ends].any(), key)
        reader = self.functions["take/d3"]
        for x in (639, 640):
            self.assertIn(f"{x} 64 361", reader)
        for i in range(1, 11):
            key = f"ep{i}"
            x, y, z = TOUCH[key]
            self.assertTrue(g.can((x, y, z)), key)
            self.assertEqual(sum(abs(a - c) for a, c in zip(POINTS[key], TOUCH[key])), 1)
        self.assertEqual(b.gates, list(SALLY))
        g.open("heavy")
        for z in range(264, 273):
            for y in range(65, 70):
                self.assertEqual(g.blocks[y - LOW, z, 494] == 0, z == 270 and y <= 66)
        for a, c in (("heavy", "kit"), ("ep2", "drain")):
            route = g.route(TOUCH[a], TOUCH[c])
            self.assertTrue(route)
            for x, y, z in route:
                if x == 494 and 264 <= z <= 272:
                    self.assertEqual((y, z), (65, 270))
        g.open("drain")
        for x, y, z in SALLY:
            self.assertFalse(g.can((x, y, z - 2)))
        g.open("pier_key")
        for gate in SALLY:
            # With the remaining six doors shut, each distinct crossing must be
            # usable from the pump house and must lead to the same yard.
            g.one_way = {gate}
            path = g.route(TOUCH["drain"], TOUCH["fork"])
            self.assertIn(gate, path)
            self.assertFalse(g.route(TOUCH["fork"], TOUCH["drain"]))

    def test_armory_and_d3_leaves(self):
        b = harbor()
        g = Walking(b.blocks[: 75 - LOW], b.palette)
        lockers = [(x + dx, 65, z + dz) for x, z, dx, dz in LOCKERS]
        self.assertEqual(len(set(lockers)), 10)
        self.assertEqual(set(LOCKERS), {(x, z, d, 0) for x, d in ((754, 1), (759, -1)) for z in range(269, 274)})
        self.assertNotIn(TOUCH["alpha1"], lockers)
        self.assertTrue(b.at(*POINTS["alpha1"]).startswith("barrel"))
        for x, z, dx, dz in LOCKERS:
            for y in (65, 66):
                self.assertEqual(b.at(x, y, z), "iron_block")
                self.assertEqual(b.at(x + dx, y, z + dz), "air")
        # From B to C, the pink seats are on the locker side. Neither
        # approach lane may be lost when the diagonal wall is rounded.
        for z in (267, 268, 269):
            self.assertIn("cherry_stairs[facing=east", b.at(753, 65, z))
            self.assertEqual(b.at(753, 66, z), "air")
            for x in (751, 752):
                for y in (65, 66):
                    self.assertEqual(b.at(x, y, z), "air")
        # The back of the first cabinet now forms part of the wall.
        for y in (67, 68):
            self.assertEqual(b.at(754, y, 269), "white_concrete")
        # Right of A the whole stair faces the office. Walking in either
        # direction crosses its landing, not the decorative wall at A.
        for z in range(245, 258):
            self.assertIn("stairs[facing=west", b.at(756, 65, z))
        for a, c in [((758, 65, 252), (752, 65, 252)), ((752, 65, 252), (758, 65, 252))]:
            path = g.route(a, c)
            self.assertEqual(len(path), 7)
            self.assertIn((755, 66, 252), path)
        for a, c in [((730, 65, 257), (734, 65, 257)), ((734, 65, 257), (730, 65, 257))]:
            path = g.route(a, c)
            self.assertEqual(len(path), 5)
            self.assertIn((732, 66, 257), path)
        self.assertTrue(g.route(ANCHOR, (765, 65, 261)))
        self.assertTrue(g.route((765, 65, 261), POINTS["armory_a"]))
        for key in ("armory_a", "armory_c"):
            entry = POINTS[key]
            self.assertTrue(g.route(ANCHOR, entry))
            self.assertTrue(g.route(entry, TOUCH["armory_lock"]))
            self.assertFalse(g.route(entry, TOUCH["gear"]))
        g.open("armory_lock")
        for foot in lockers + [TOUCH["alpha1"]]:
            self.assertTrue(g.route(TOUCH["armory_lock"], foot), foot)
            self.assertTrue(g.route(foot, POINTS["armory_c"]), foot)
        self.assertFalse(g.route(TOUCH["d3"], TOUCH["second"]))
        g.open("d3")
        back = (617, 65, 360)
        for closed in [(627,), (628,), (627, 628)]:
            g.refresh()
            for x in closed:
                g.stand[:, 358, x] = False
            self.assertTrue(g.route(TOUCH["d3"], TOUCH["second"]))
            self.assertEqual(bool(g.route(TOUCH["second"], back)), len(closed) == 1)
        # A closed lobby door must also close during the next rehearsal.
        for x in (627, 628):
            for y in (65, 66):
                self.assertIn(f"if block {x} {y} 358 spruce_door[open=true]", self.functions["display"])

    def test_vehicle_landmarks(self):
        b = harbor()
        # The first Ural faces the junction, the other faces the road.
        self.assertEqual(b.at(670, 67, 315), "light_gray_stained_glass")
        self.assertEqual(b.at(667, 67, 325), "light_gray_stained_glass")
        self.assertEqual(b.at(670, 67, 310), "green_wool")
        self.assertEqual(b.at(664, 67, 325), "green_wool")
        self.assertEqual(b.at(498, 67, 310), "light_gray_stained_glass")
        self.assertEqual(b.at(497, 67, 305), "light_gray_wool")
        # Recessed wheels, coupling, cylinder at head height and cargo
        # on the rack siding. Every gate still needs its own way past.
        for x in (387, 401, 415, 430, 443):
            center = int(303.8 + (x + .5 - 422) * .267949)
            self.assertEqual(b.at(x, 67, center), "air")
            center = int(303.8 + (x + 1.5 - 422) * .267949)
            self.assertEqual(b.at(x + 1, 65, center - 1), "black_concrete")
            self.assertEqual(b.at(x + 1, 68, center - 1),
                             "deepslate_tiles" if x in (415, 443) else "yellow_concrete")
        self.assertEqual(b.at(499, 67, 192), "gray_stained_glass")
        self.assertEqual(b.at(567, 65, 226), "oxidized_copper")
        self.assertEqual(b.at(557, 68, 205), "green_wool")
        # One open ground case, one L-shaped desk. Never duplicate the
        # computer and never put a full-height table over the low pickup.
        self.assertEqual(POINTS["sz3"], (548, 64, 211))
        self.assertEqual(b.at(*POINTS["sz3"]), "spruce_planks")
        self.assertEqual(TOUCH["sz3"], (548, 65, 212))
        self.assertEqual(TOUCH["sz4"], (551, 65, 213))
        for x, z in ((549, 214), (550, 214), (551, 214), (552, 214), (552, 213), (552, 212)):
            self.assertEqual(b.at(x, 65, z), "spruce_slab[type=top]")
        camp = fittings(campaign=True)
        for key, count in (("sz3", 0), ("sz4", 1)):
            self.assertEqual(sum(isinstance(f, dict) and f["model"][0] == "yuushya:laptop"
                                 for f in camp[key]), count)
        for n in range(1, 7):
            x, y, z = POINTS[f"sz{n}"]
            self.assertEqual(b.at(x, y + 1, z), "air")

    def test_loading_lane_cabs(self):
        b = harbor()
        # The Gazel faces the office. The exposed boxes are at the low-X
        # end, not where the windshield is visible in the side approach.
        for x, z in ((615, 342), (616, 342), (614, 343), (615, 343)):
            self.assertEqual(b.at(x, 66, z), "gray_stained_glass")
        for x, z in ((614, 344), (613, 345)):
            self.assertEqual(b.at(x, 66, z), "stripped_oak_wood")
        self.assertEqual(b.at(496, 66, 310), "white_concrete")
        for x, z in ((602, 343), (496, 307), (612, 347), (613, 347)):
            for y in range(65, 68):
                self.assertEqual(b.at(x, y, z), "air")
        # Looking from the flatbed to the road-facing side of the cab,
        # the whole row must be visible, not just present behind a wall.
        for x in range(499, 502):
            self.assertEqual(b.at(x, 67, 191), "gray_stained_glass")
            for y in range(65, 69):
                for z in range(187, 191):
                    self.assertEqual(b.at(x, y, z), "air", (x, y, z))
        self.assertEqual(TOUCH["sz1"], (494, 65, 188))
        self.assertEqual(b.at(494, 66, 189), "air")

    def test_service_wheels_face_the_open_lane(self):
        b = harbor()
        seen = set()
        for key, parts in fittings(campaign=True).items():
            for part in parts:
                if not isinstance(part, dict) or part["model"][0] != "yuushya:truck_wheel":
                    continue
                # Local +Z on the wheel model points away from its block's
                # nominal facing. The hub (or its fallback) faces the aisle.
                dx, dz = DIRECTIONS[part["facing"]]
                cap, = part["fallback"]
                self.assertEqual(cap[0], "polished_andesite")
                centers = []
                for _, u, v, w, width, height, depth in (cap, part["model"]):
                    origin = np.array(POINTS[key]) * 16 + (u, v, w)
                    center = origin + np.array((width, height, depth)) / 2
                    centers.append(tuple((center // 16).astype(int)))
                self.assertEqual(centers[0], centers[1])
                x, y, z = centers[0]
                self.assertEqual(b.at(x, y, z), "air")
                self.assertIn(b.at(x + dx, y, z + dz), ("black_wool", "black_concrete"))
                self.assertNotIn((x, y, z), seen)
                seen.add((x, y, z))
        self.assertEqual(len(seen), 14)

    def test_two_street_routes_to_d3(self):
        b = harbor()
        g = Walking(b.blocks[: 75 - LOW], b.palette)
        self.assertFalse(g.route((730, 65, 248), TOUCH["d3"]))  # closed north room
        g.stand[:, warehouse_mask((D, W), margin=1)] = False
        # The long detour south of the blue sheds must not rescue a
        # closed road. Leave the D3 entrance on its public side.
        g.stand[:, 369:, 630:] = False
        for p in VIA["d3"]:
            self.assertTrue(g.can(p), p)
        self.assertTrue(g.route(TOUCH["card"], TOUCH["d3"]))
        g.stand[:, assignments() == 3] = False
        for gate in ("armory_a", "armory_c"):
            self.assertTrue(g.route(POINTS[gate], TOUCH["d3"]))
        self.assertFalse(g.route(TOUCH["d3"], TOUCH["second"]))
        feet = g.stand[65 - LOW]
        wide = feet & np.roll(feet, -1, 0) & np.roll(feet, -1, 1) & np.roll(feet, (-1, -1), (0, 1))
        g.stand[:] = False
        g.stand[65 - LOW] = wide
        for p in ((724, 65, 227), (749, 65, 277)):
            self.assertTrue(g.route(p, (678, 65, 286)), p)
        self.assertTrue(g.route((678, 65, 286), (649, 65, 364)))

    def test_checkpost_furniture(self):
        b = harbor()
        for x, z, face in ((899, 376, "west"), (903, 375, "west"), (906, 375, "east"),
                           (902, 377, "south"), (907, 370, "north"), (909, 370, "north"), (912, 375, "south")):
            for i in (0, 1):
                dx, dz = DIRECTIONS[face]
                self.assertEqual(b.at(x + i * abs(dz), 65, z + i * abs(dx)),
                                 state("cherry_stairs", facing=face, half="bottom"))
        self.assertEqual(b.at(78, 65, 551), "iron_block")
        self.assertIn("facing=east", b.at(78, 65, 550))
        self.assertTrue(b.at(74, 65, 550).startswith("smooth_quartz_slab"))
        for x in range(909, 912):
            self.assertEqual(b.at(x, 65, 375), "air")

    def test_furniture_faces(self):
        """Exposed faces sharing a plane flicker, even on non-colliding displays."""
        gear = fittings(campaign=True)["gear"]
        locks = [p for p in gear if isinstance(p, dict) and p["model"][0] == "create:industrial_iron_block"]
        self.assertEqual(len(locks), len(LOCKERS))
        for lock in locks:
            self.assertEqual(lock["model"][1:], lock["fallback"][0][1:])
            self.assertEqual(lock["model"][-3:], [1, 3, 2])

        # Each door shares its base with four neighbours. The white strip
        # still covers the same three sixteenths in front of every locker.
        x0, y0, z0 = POINTS["gear"]
        plinths = [row for row in gear if isinstance(row, list) and row[4:] == [3, 4, 80]]
        self.assertEqual(len(plinths), 2)
        for x, z, dx, _ in LOCKERS:
            foot = ((x - x0) * 16 + (16 if dx > 0 else -3), (65 - y0) * 16, (z - z0) * 16)
            self.assertEqual(sum((a, b) == foot[:2] and c <= foot[2] and foot[2] + 16 <= c + depth
                                 for _, a, b, c, _, _, depth in plinths), 1)

        # These four counters have a solid top at Y=66. The window desk
        # also has a one-sixteenth layer of paper on the adjacent block.
        surfaces = ((904, 374, 3, 1, 0), (910, 371, 3, 1, 0),
                    (758, 266, 1, 1, 0), (759, 267, 1, 2, 1))
        for campaign in (False, True):
            boxes = []
            for key, parts in fittings(campaign=campaign).items():
                for part in parts:
                    if isinstance(part, dict):
                        part = part["model"]
                        # Other furniture uses a cut-out model. Its enclosing
                        # box does not describe the actual depth of each face.
                        if part[0] not in ("yuushya:crate", "create:industrial_iron_block"):
                            continue
                    mat, x, y, z, w, h, d = part
                    lo = np.array(POINTS[key]) * 16 + (x, y, z)
                    boxes.append((lo, lo + (w, h, d)))
            lo, hi = np.array(boxes).transpose(1, 0, 2)
            for i, (start, end) in enumerate(boxes):
                overlap = np.all((lo[:i] < end) & (hi[:i] > start), axis=1)
                flush = np.any((lo[:i] == start) | (hi[:i] == end), axis=1)
                for j in np.flatnonzero(overlap & flush):
                    self.fail(f"coplanar fittings {boxes[j]} and {boxes[i]}")

            for x, z, width, depth, layer in surfaces:
                cover = (lo[:, 0] <= x * 16) & (hi[:, 0] >= (x + width) * 16)
                cover &= (lo[:, 2] <= z * 16) & (hi[:, 2] >= (z + depth) * 16)
                cover &= (lo[:, 1] <= 66 * 16) & (hi[:, 1] > 66 * 16 + layer)
                self.assertEqual(np.count_nonzero(cover), 1, (x, z))

    def test_walkway_displays(self):
        """A thin sheet between two clear cell centers can hide an open door."""
        b = harbor()
        for phase in (*GATES, "drain", "pier_key"):
            open_phase(b, phase)
        walk = Walking(b.blocks, b.palette)

        # Include the vanilla alternatives and the optional models independently.
        boxes = set()
        for campaign in (False, True):
            for key, parts in fittings(campaign=campaign).items():
                for part in parts:
                    row = part["model"] if isinstance(part, dict) else part
                    boxes.add((key, *row))

        # Sweep both standing and crouching eyes along every level step near a display.
        margin = 1 / 8
        for key, mat, u, v, w, sx, sy, sz in sorted(boxes):
            x0, y0, z0 = (a + d / 16 for a, d in zip(POINTS[key], (u, v, w)))
            x1, y1, z1 = x0 + sx / 16, y0 + sy / 16, z0 + sz / 16
            for y in range(int(y0) - 2, int(y1)):
                if not any(y0 < y + eye < y1 for eye in (1.27, 1.62)):
                    continue
                for x in range(int(x0) - 1, int(x1) + 1):
                    for z in range(int(z0) - 1, int(z1) + 1):
                        if not walk.can((x, y, z)):
                            continue
                        for dx, dz in ((1, 0), (0, 1)):
                            if (x0 - margin < x + .5 + dx and x + .5 < x1 + margin
                                    and z0 - margin < z + .5 + dz and z + .5 < z1 + margin):
                                end = (x + dx, y, z + dz)
                                self.assertFalse(walk.can(end), (key, mat, (x, y, z), end))

    def test_panel_faces(self):
        """A thin display can hide the lamp even when it never blocks a click."""
        boxes = []
        for group, parts in fittings().items():
            for _, x, y, z, w, h, d in parts:
                lo = POINTS[group] + np.array([x, y, z]) / 16
                boxes.append((lo, lo + np.array([w, h, d]) / 16))
        lo, hi = np.array(boxes).transpose(1, 0, 2)
        for i in range(1, 11):
            key = f"ep{i}"
            eye = TOUCH[key] + np.array([.5, 1.62, .5])
            ray = POINTS[key] + np.array([.5, 1.5, .5]) - eye
            # A parallel ray outside the box misses it on that axis.
            parallel = ray == 0
            inside = np.all(~parallel | ((lo <= eye) & (eye <= hi)), axis=1)
            ends = (np.array([lo, hi]) - eye) / np.where(parallel, 1, ray)
            entry = np.maximum(0, np.where(parallel, 0, ends.min(axis=0)).max(axis=1))
            leave = np.minimum(1, np.where(parallel, 1, ends.max(axis=0)).min(axis=1))
            self.assertFalse(np.any(inside & (entry < leave)), key)

    def test_freight_apron(self):
        # With the mesh intact, reach every workbench and the locked gate
        # WITHOUT threading a one-wide slot, jumping or cutting through a shed.
        b = harbor()
        g = Walking(b.blocks[: 70 - LOW], b.palette)
        free = g.stand[65 - LOW] & ~warehouse_mask((D, W))
        wide = free[:-1, :-1] & free[:-1, 1:] & free[1:, :-1] & free[1:, 1:]
        self.assertTrue(wide[358, 614])
        found = {(614, 358)}
        q = deque(found)
        while q:
            x, z = q.popleft()
            for p in ((x - 1, z), (x + 1, z), (x, z - 1), (x, z + 1)):
                u, v = p
                if 0 <= u < W - 1 and 0 <= v < D - 1 and wide[v, u] and p not in found:
                    q.append(p)
                    found.add(p)
        for key in ("heavy", *(f"sz{i}" for i in range(1, 7))):
            x, _, z = TOUCH[key]
            self.assertTrue(any((x - i, z - j) in found for i in (0, 1) for j in (0, 1)), key)
        for key in ((481, 258), (440, 273), (466, 292)):
            self.assertNotIn(key, found)
        # The second lane beside the rack and around the two-tier stack
        # ends at the CAT, outside the closed facade.
        self.assertTrue(all(g.can((506, 65, z)) for z in range(271, 285)))
        self.assertTrue(all(g.can((510, 65, z)) for z in range(265, 273)))
        self.assertTrue(g.route((501, 65, 289), (510, 65, 265)))
        self.assertTrue(b.at(481, 65, 257).startswith("barrel"))
        for z in (255, 256):
            self.assertEqual(b.at(481, 65, z), "smooth_stone")
            self.assertTrue(g.can((482, 65, z)))
        side = (498, 65, 289)
        for y, half in [(65, "lower"), (66, "upper")]:
            self.assertIn(f"waxed_weathered_copper_door[facing=east,half={half}", b.at(498, y, 289))
            self.assertIn(f"if block 498 {y} 289 waxed_weathered_copper_door[open=true]", self.functions["display"])
        a, c = (500, 65, 289), (496, 65, 288)
        for u, v in ((a, c), (c, a)):
            path = g.route(u, v)
            self.assertIn(side, path)
            self.assertEqual(len(path) - 1, 5)
        g.stand[65 - LOW, 289, 498] = False
        self.assertGreater(len(g.route(a, c)) - 1, 5)
        g.stand[65 - LOW, 289, 498] = True
        # No false wall on X=494. The open return behind the Hyundai
        # and the route between the fences must meet at DoorLink 23.
        self.assertEqual(len(g.route((500, 65, 304), (493, 65, 304))), 8)
        self.assertEqual(len(g.route((493, 65, 305), (497, 65, 289))), 21)
        self.assertIn((599, 327), found)
        # The side passage follows the third shed right around its far
        # corner. Neither a dead end nor a two-block detour past the jamb.
        p, q = (599, 65, 327), (599, 65, 325)
        g.stand[:, warehouse_mask((D, W), margin=1)] = False
        self.assertGreater(len(g.route(p, q)) - 1, 300)
        for x in (598, 599, 600):
            for y in (65, 66, 67):
                self.assertEqual(b.at(x, y, 326), "iron_bars[east=true,west=true]")
            g.stand[65 - LOW, 326, x] = True
        self.assertEqual(len(g.route(p, q)) - 1, 2)
        self.assertTrue(g.route(q, TOUCH["sz6"]))
        # Alternate panel preset (+4608, +16, -3072). The old chord from
        # 5279/80/-2724 to 5339/80/-2719 is still paved but must not be
        # reachable from the street. The mezzanine ends before the shutters.
        queue = deque([TOUCH["armory_lock"]])
        outside = set(queue)
        while queue:
            x, y, z = queue.popleft()
            for p in ((x - 1, y, z), (x + 1, y, z), (x, y, z - 1), (x, y, z + 1)):
                if p not in outside and g.can(p):
                    outside.add(p)
                    queue.append(p)
        self.assertIn(TOUCH["ep8"], outside)
        for i in range(61):
            x, z = 671 + i, 348 + (i + 6) // 12
            self.assertNotEqual(b.at(x, 64, z), "air")
            self.assertNotIn((x, 65, z), outside)
        for z in (355, 361, 367, 373):
            self.assertTrue(any(b.at(x, 66, z) == "gray_stained_glass" for x in range(724, 735)))

    def test_passenger_entrances_and_return_stairs(self):
        b = harbor()
        g = Walking(b.blocks[: 75 - LOW], b.palette)
        for mask in range(4):
            g.refresh()
            if mask & 1:
                g.stand[:, 200, 767:772] = False
            if mask & 2:
                g.stand[:, 203, 778:783] = False
            self.assertEqual(bool(g.route((774, 65, 226), TOUCH["card"])), mask != 3)
        for x in range(773, 777):
            for z in range(191, 196):
                self.assertTrue(g.can((x, 65, z)))
                self.assertEqual(b.at(x, 67, z), "air")
        for x in (789, 790):
            self.assertEqual(b.at(x, 65, 191), "light_blue_concrete")
            self.assertIn("blackstone_slab", b.at(x, 66, 191))
        for x in (771, 777):
            g.refresh()
            g.stand[:, 197:199, x:x + 2] = False
            for a, c in [(TOUCH["card"], (788, 70, 190)), ((788, 70, 190), TOUCH["card"])]:
                path = g.route(a, c)
                self.assertTrue(any(u in (773, 774, 775, 776) and z == 197 for u, _, z in path))
                self.assertTrue(any(u in (1548 - x, 1549 - x) and z == 197 for u, _, z in path))

    def test_passenger_gallery_and_towers(self):
        b = harbor()
        g = Walking(b.blocks[: 75 - LOW], b.palette, SALLY)
        g.open("armory_lock")
        landing = (775, 70, 184)
        self.assertTrue(g.route(TOUCH["card"], landing))
        for x, z in ((788, 184), (787, 186)):
            self.assertEqual(b.at(x, 70, z), "blue_concrete")
            self.assertTrue(g.route(landing, (x + 1, 70, z)))
        # An accidental floor across the atrium would block the view down to the kiosk.
        for y in range(69, 74):
            for x in range(777, 785):
                self.assertEqual(b.at(x, y, 186), "air")
        self.assertEqual(len(set(MASTS)), 48)
        for x, z in MASTS:
            self.assertTrue(
                any(
                    b.at(u, y, w).startswith("iron_bars")
                    for u in range(x - 1, x + 2)
                    for w in range(z - 1, z + 2)
                    for y in range(70, 89)
                ),
                (x, z),
            )
        for x in (320, 326):
            self.assertEqual(b.at(x, 66, 665), "iron_bars[north=true,south=true]")

    def test_pump_windows_face_bund(self):
        b = harbor()
        sill = "smooth_stone_slab[type=bottom]"
        for x, z in ((271, 153), (270, 154), (271, 154), (270, 156), (270, 157), (270, 158)):
            self.assertEqual(b.at(x, 66, z), sill)
            self.assertEqual(b.at(x, 67, z), "light_gray_stained_glass")
        # The two firing positions are on the dry landing. Sample both
        # rays at standing eye height across the entire exterior approach.
        for eye, target in (
            ((270.5, 66.62, 152.5), (278.5, 69.62, 180.5)),
            ((269.5, 66.62, 154.5), (276.5, 67.62, 178.5)),
        ):
            self.assertEqual(b.at(int(eye[0]), 65, int(eye[2])), "air")
            for point in np.linspace(eye, target, 1025):
                x, y, z = map(int, point)
                material = b.at(x, y, z)
                self.assertTrue(material == "air" or (material == sill and point[1] - y >= 0.5),
                                (eye, target, point, material))

    def test_pump_roof_and_revetment(self):
        b = harbor()

        def top(x, z):
            return next(y for y in range(HIGH, LOW - 1, -1) if b.at(x, y, z) not in ("air", "barrier"))

        # The two eaves and four ridge sheets are below the old uniform roof.
        profile = [69, 70, 70, 70, 70, 71, 71]
        for x, z in ((255, 162), (253, 172)):
            self.assertEqual([top(x + i, z) for i in range(14)], profile + profile[::-1])
        # There is a return in the handrail here, right beside a wall.
        self.assertNotIn(b.at(255, 66, 164), ("air", "barrier"))
        # Both faces slope toward the sea. A flat y=64 apron loses the toe.
        self.assertEqual([top(x, 170) for x in range(239, 246)], [60, 60, 61, 61, 62, 63, 63])
        self.assertEqual([top(x, 204) for x in (257, 266, 275)], [61, 62, 63])

    def test_interior_clearances(self):
        b = harbor()
        g = Walking(b.blocks[: 75 - LOW], b.palette, SALLY)
        g.open("armory_lock")
        # Past the card reader there is a short passage with a half-closed
        # shutter. A flat wall behind the cash machine used to cut it off.
        self.assertTrue(g.route(TOUCH["card"], (801, 65, 192)))
        self.assertFalse(g.can((793, 65, 191)))
        self.assertTrue(g.can((793, 65, 190)))
        g.open("d3")
        # A continuous two-block-wide turn past the lift recesses, widened
        # to three at the cooler. Test at both foot and head height.
        for x in range(631, 641):
            for z in range(354 if x < 634 else 355, 356 if x == 632 else 357):
                self.assertTrue(g.can((x, 65, z)), (x, z))
        for y in (65, 66):
            self.assertIn("iron_bars", b.at(632, y, 356))
        self.assertTrue(g.route(TOUCH["second"], (627, 65, 357)))
        for z in (550, 551):
            for x in range(75, 78):
                self.assertTrue(g.can((x, 65, z)))
        for z in (549, 552):
            self.assertTrue(b.at(76, 66, z).startswith("iron_door["))
        # The transverse box now has a visible, solid ribbed front instead
        # of an invisible barrier. Neither door can be crossed from outside.
        for x in range(73, 80):
            for y in (69, 70):
                self.assertEqual(b.at(x, y, 549), "cyan_terracotta" if x % 2 else "dark_prismarine")
        self.assertFalse(g.route(TOUCH["evac"], (76, 65, 554)))
        g.open("evac")
        self.assertTrue(g.route(TOUCH["evac"], (76, 65, 554)))
        self.assertEqual(b.at(76, 69, 550), "cyan_terracotta")

    def test_stair_directions(self):
        # A short corridor cannot be traversed by walking into a seat from the side.
        # Starting the same steps in their facing direction must work both ways.
        a = (12, 65, 14)
        c = (14, 66, 14)
        floor = 65 - LOW
        sample = np.zeros((6 + floor, 16, 16), np.uint16)
        sample[floor - 1, 14, 12] = 1
        sample[floor, 14, 13:15] = (2, 1)
        for facing, allowed in (("north", False), ("west", False), ("east", True)):
            palette = [
                "minecraft:air",
                "minecraft:stone",
                f"minecraft:stone_stairs[facing={facing},half=bottom]",
                "minecraft:water",
                "minecraft:stone_pressure_plate",
            ]
            g = Walking(sample, palette)
            self.assertEqual(bool(g.route(a, c)), allowed)
            self.assertEqual(bool(g.route(c, a)), allowed)

    def test_campaign_markers(self):
        plan = json.loads((DEST / COORDS).read_text("utf8"))
        concept = plan["referenceOnly"]
        self.assertFalse(concept["enabled"])
        self.assertEqual(len(concept["encounterNotes"]), 10)
        self.assertEqual({row["group"] for row in concept["fox"]}, set(concept["encounterNotes"]))
        self.assertEqual(sum(row["count"] for row in concept["fox"]), 36)
        self.assertEqual((len(plan["buildings"]), len(plan["berths"]), len(plan["ships"])), (29, 22, 11))
        self.assertEqual([a["diameter"] for a in plan["tanks"]], [31] * 3 + [19] * 3 + [17] * 6)
        self.assertEqual([a["top"] for a in plan["cranes"] if a["type"] == "quay"], [144] * 4)
        fleet = {s["berth"]: (s["length"], s["beam"]) for s in plan["ships"]}
        self.assertNotIn("L2", fleet)
        self.assertNotIn("F2", fleet)
        self.assertEqual([t["status"] for t in plan["tanks"][3:6]], ["framing", "foundation", "partial"])
        for k, dims in {"B1": (398, 62), "L3": (200, 43), "L1": (201, 36), "T9": (57, 23)}.items():
            self.assertEqual(fleet[k], dims)
        points = plan["points"]
        for prefix, n in (("key", 3), ("sz", 6), ("ep", 10)):
            self.assertEqual(sum(k.startswith(prefix) for k in points), n)
        self.assertNotIn(points["drain"], [points[f"ep{i}"] for i in range(1, 11)])
        self.assertEqual(len(set(map(tuple, points.values()))), len(points))

    def test_trail_is_private(self):
        join = self.functions["join"]
        self.assertIn("scoreboard players set @s port_guide 0", join)
        self.assertIn("scoreboard players enable @s port_guide", join)
        effects = [
            line for body in self.functions.values() for line in body.splitlines() if "particle " in line
        ]
        self.assertTrue(any("wax_off" in line for line in effects))
        self.assertTrue(any("end_rod" in line for line in effects))
        for line in effects:
            if line.startswith("particle minecraft:explosion "):
                self.assertTrue(line.endswith(f"normal @a[tag={TAG},gamemode=!spectator]"))
                continue
            self.assertTrue(
                line.endswith(f"normal @a[tag={TAG},gamemode=!spectator,scores={{port_guide=1}}]")
            )

    def test_action_order_and_calls(self):
        route = [(key, i) for i, (_, keys) in enumerate(ROUTE, 1) for key in keys if key != "spawn"]
        self.assertEqual([(key, step) for key, step, _ in ACTIONS], route)
        for key, _ in route:
            self.assertIn("take/" + key, self.functions)
        for body in self.functions.values():
            for key in re.findall(r"\bfunction terminal_walk:([a-z0-9_/]+)", body):
                self.assertIn(key, self.functions)
        self.assertIn("set #time port_walk 3600", self.functions["take/evac"])
        self.assertIn("run function terminal_walk:boarding", self.functions["nearby"])

    def test_no_reinforcements_during_boarding(self):
        self.assertIn("function terminal_walk:reception", self.functions["tick"])
        reception = self.functions["reception"]
        stop = reception.index("if score #step port_walk matches 16..17 run return run title")
        self.assertLess(stop, reception.index("run function terminal_walk:join"))
        self.assertIn("matches 18.. run tag @s add port_release", self.functions["join"])
        near = self.functions["nearby"]
        self.assertIn("unless predicate terminal_walk:using run tag @s remove port_release", near)
        self.assertIn("if entity @s[tag=!port_release,distance=..2]", near)
        self.assertIn("tag @s remove port_release", self.functions["register"])

    def test_boarding_and_offline_restart(self):
        party = f"@a[tag={TAG},gamemode=!spectator"
        counts = self.functions["boarding"].splitlines()
        self.assertIn(f"#party port_walk if entity {party}]", counts[0])
        self.assertIn(f"#aboard port_walk if entity {party},predicate=terminal_walk:aboard]", counts[1])
        self.assertIn("if score #party port_walk = #aboard port_walk", counts[2])
        self.assertIn("run function terminal_walk:take/exit", counts[2])
        self.assertIn("function terminal_walk:register", self.functions["join"])
        self.assertIn("scoreboard players add #round port_walk 1", self.functions["restart"])
        self.assertIn(
            "scoreboard players operation @s port_walk = #round port_walk", self.functions["register"]
        )
        self.assertIn("scoreboard players reset @s port_return", self.functions["register"])
        play = self.functions["play"]
        self.assertLess(play.index("unless score @s port_walk = #round port_walk"), play.index(":nearby"))


if __name__ == "__main__":
    unittest.main()
