"""Read-only checks for the shipped rehearsal. Run beside build.py and save.py --check."""

import gzip
import json
import re
import unittest
import zlib
from io import BytesIO
from struct import pack, unpack_from
from zipfile import ZipFile

from build import DEST
from plan import ROUTE
from save import NAME, PACK, WORLD
from trial import ACTIONS, FOLDER, TAG
from world import D, W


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
            set(self.files),
            {"level.dat", "region/r.0.0.mca", "region/r.1.0.mca", "datapacks/" + PACK},
        )
        info = gzip.decompress(self.files["level.dat"])
        self.assertIn(b"\x04\0\x07DayTime" + pack(">q", 18000), info)
        self.assertIn(b"\x01\0\x07raining\x01", info)
        self.assertIn(b"doWeatherCycle\0\x05false", info)
        self.assertIn(b"doDaylightCycle\0\x05false", info)
        self.assertNotIn(b"\x0a\0\x06Player", info)

    def test_regions(self):
        # Independently read the sector table. No unlisted player chunks or overlapped payloads.
        for rx in (0, 1):
            data = self.files[f"region/r.{rx}.0.mca"]
            used = {0, 1}
            for i in range(1024):
                location = unpack_from(">I", data, i * 4)[0]
                if rx * 32 + i % 32 >= W // 16 or i // 32 >= D // 16:
                    self.assertEqual(location, 0)
                    continue
                start, size = location >> 8, location & 255
                span = range(start, start + size)
                self.assertTrue(used.isdisjoint(span))
                used.update(span)
                length, encoding = unpack_from(">IB", data, start * 4096)
                self.assertEqual(encoding, 2)
                self.assertTrue(1 < length <= size * 4096 - 4)
                raw = zlib.decompress(data[start * 4096 + 5 : start * 4096 + 4 + length])
                for key, pos in ((b"xPos", rx * 32 + i % 32), (b"zPos", i // 32)):
                    self.assertIn(b"\x03\0\x04" + key + pack(">i", pos), raw)
            self.assertEqual(len(data), 4096 * len(used))
            self.assertEqual(max(used), len(used) - 1)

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
