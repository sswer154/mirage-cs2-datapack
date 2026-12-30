"""Inspect the distributed world directly, including every section and gated traversal."""

import gzip
import json
import re
import unittest
import zlib
from collections import Counter
from io import BytesIO
from struct import unpack_from
from zipfile import ZipFile

import numpy as np
from bounds import navigable
from build import COORDS, DEST, harbor
from plan import GATES, POINTS, PUMP_DRIVES, ROUTE, SALLY, SHAFT
from save import NAME, PACK, VERSION, WORLD
from security import open_phase, prove
from survey import MASTS
from trial import ACTIONS, FOLDER, TAG
from walk import TOUCH, Walking
from world import ANCHOR, HIGH, LOW, D, W, state


def nbt(raw):
    """Read just the NBT tag types used in these new, unplayed chunks and level.dat."""
    f = BytesIO(raw)

    def integer(n):
        return int.from_bytes(f.read(n), "big", signed=True)

    def string():
        return f.read(integer(2)).decode()

    def payload(t):
        if t in (1, 3, 4):
            return integer({1: 1, 3: 4, 4: 8}[t])
        if t == 5:
            return unpack_from(">f", f.read(4))[0]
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
            set(self.files), {"level.dat", "datapacks/" + PACK, *(k for _, _, k in regions())}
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
        self.assertEqual(np.count_nonzero(actual[59 - LOW] == grate), 44)
        b.blocks = actual
        self.assertEqual(len(prove(b)), 8)

    def test_pump_and_heavy_reset(self):
        b = harbor()
        self.assertEqual(len(PUMP_DRIVES), 7)
        for x, z in PUMP_DRIVES:
            self.assertEqual(b.at(x, 65, z), "chiseled_copper")
            self.assertTrue(b.at(x + 1, 65, z).startswith("polished_andesite_slab["))
            self.assertEqual(b.at(x + 2, 65, z), "waxed_weathered_cut_copper")
        (x, _, z), (u, _, w) = SHAFT
        water = b.palette.index("minecraft:water[level=0]")
        basin = b.blocks[60 - LOW : 64 - LOW, z : w + 1, x : u + 1]
        self.assertEqual((basin == water).sum(axis=(1, 2)).tolist(), [175, 175, 180, 181])
        display = self.functions["display"].splitlines()
        for name, lines in (("pump", self.functions["play"].splitlines()), ("refill", display)):
            (command,) = (line for line in lines if line.endswith("function terminal_walk:" + name))
            for a in (x, u):
                for c in (z, w):
                    self.assertIn(f"if loaded {a} 60 {c} ", command)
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
            self.assertIn(f"if loaded {x} {y} {start} if block {x} {y} {start} air", gate)
            self.assertEqual(gate.count("if loaded"), 1)

    def test_low_pier_and_ramp(self):
        b = harbor()
        self.assertEqual(TOUCH["ramp"], (323, 64, 659))
        self.assertEqual(TOUCH["exit"], (323, 66, 674))
        for x, y, z, direction in (
            (125, 64, 648, "west"),
            (323, 64, 664, "south"),
            (323, 65, 665, "south"),
        ):
            self.assertEqual(b.at(x, y, z), f"polished_andesite_stairs[facing={direction},half=bottom]")
        self.assertEqual(b.at(323, 65, 674), "lime_concrete")
        self.assertIn("323 64 659", self.functions["display"])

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
        self.assertEqual(len(plan["lightSamples"]), 36)

    def test_split_thresholds(self):
        b = harbor()
        g = Walking(b.blocks[: 73 - LOW], b.palette, SALLY)
        for key, relay in (("gear", "armory_rear"), ("ep2", "pump_gate"), ("d3", "d3")):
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

    def test_passenger_gallery_and_towers(self):
        b = harbor()
        g = Walking(b.blocks[: 75 - LOW], b.palette, SALLY)
        g.open("armory_lock")
        g.open("gear")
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
        for gate in ("armory_lock", "gear"):
            g.open(gate)
        # Past the card reader there is a short passage with a half-closed
        # shutter. A flat wall behind the cash machine used to cut it off.
        self.assertTrue(g.route(TOUCH["card"], (801, 65, 192)))
        self.assertFalse(g.can((793, 65, 191)))
        self.assertTrue(g.can((793, 65, 190)))
        g.open("d3")
        # A continuous two-block-wide turn past the lift recesses, widened
        # to three at the cooler. Test at both foot and head height.
        for x in range(631, 641):
            for z in range(354 if x < 634 else 355, 357):
                self.assertTrue(g.can((x, 65, z)), (x, z))
        for z in (550, 552):
            self.assertEqual(b.at(76, 66, z), "air")
        self.assertEqual(b.at(76, 69, 549), "air")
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
        for prefix, n in (("key", 3), ("sz", 5), ("ep", 10)):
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
        self.assertIn(f"#aboard port_walk if entity {party},distance=..3.2]", counts[1])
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
