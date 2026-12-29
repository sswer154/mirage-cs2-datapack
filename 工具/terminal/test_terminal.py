"""Inspect the distributed world directly, including every section and gated traversal."""

import gzip
import json
import re
import unittest
import zlib
from io import BytesIO
from struct import unpack_from
from zipfile import ZipFile

import numpy as np
from bounds import navigable
from build import COORDS, DEST, harbor
from plan import ROUTE
from save import NAME, PACK, VERSION, WORLD
from security import open_phase, prove
from trial import ACTIONS, FOLDER, TAG
from walk import Walking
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
        self.assertEqual(set(self.files), {"level.dat", "datapacks/" + PACK, *(k for _, _, k in regions())})
        data = nbt(gzip.decompress(self.files["level.dat"]))["Data"]
        self.assertEqual((data["DataVersion"], data["GameType"], data["Difficulty"]), (VERSION, 2, 0))
        self.assertEqual((data["DayTime"], data["raining"], data["thundering"]), (18000, 1, 0))
        for key in ("doDaylightCycle", "doWeatherCycle", "doMobSpawning"):
            self.assertEqual(data["GameRules"][key], "false")
        self.assertEqual(tuple(data["Spawn" + k] for k in "XYZ"), ANCHOR)
        self.assertIn("file/" + PACK, data["DataPacks"]["Enabled"])
        self.assertNotIn("Player", data)

    def test_regions_and_progression(self):
        """Recover the grid from the archive before attempting jumps and shortcuts."""
        b = harbor()
        ids = {name: i for i, name in enumerate(b.palette)}
        barrels = set()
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
        b.blocks = actual
        self.assertEqual(len(prove(b)), 8)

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
        loads = np.zeros((HIGH - LOW + 1, D, W), bool)

        def stamp(x, y, z, w, h, d):
            stripe = loads[y - LOW : y - LOW + h, z : z + d, x : x + w]
            self.assertEqual(stripe.size, w * h * d)
            self.assertFalse(stripe.any(), (x, y, z))
            stripe[:] = True

        for x, y, z, axis in freight["containerBasesXYZAxis"]:
            stamp(x, y, z, 12 if axis == "X" else 3, 3, 3 if axis == "X" else 12)
        for x, y, z in freight["railcarBasesXYZ"]:
            stamp(x, y, z, 15, 4, 3)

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
        self.assertEqual((len(plan["buildings"]), len(plan["berths"]), len(plan["ships"])), (20, 22, 14))
        self.assertEqual([a["diameter"] for a in plan["tanks"]], [32] * 3 + [21] * 3 + [15] * 6)
        self.assertEqual([a["top"] for a in plan["cranes"] if a["type"] == "quay"], [96] * 4)
        fleet = {s["berth"]: (s["length"], s["beam"]) for s in plan["ships"]}
        self.assertNotIn("L2", fleet)
        for k, dims in {"B1": (403, 51), "L3": (173, 31), "L1": (155, 29), "T9": (50, 21)}.items():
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
        self.assertIn("distance=3.2..]", self.functions["nearby"])


if __name__ == "__main__":
    unittest.main()
