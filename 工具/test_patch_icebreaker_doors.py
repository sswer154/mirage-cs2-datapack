"""Regression tests on real V3 faces and translated data. All writes use temporary directories."""
import contextlib
import copy
import io
import json
from pathlib import Path
import tempfile
import unittest
from zipfile import ZipFile

from patch_icebreaker_doors import RAID, index_gates, main, patch, read_source, write_override
from relocate_icebreaker import translate_raid


BASE = Path(__file__).resolve().parents[1] / "数据包" / "cs2_bomb_datapack" / RAID
COPPER = "minecraft:waxed_copper_door"
IRON = "minecraft:iron_door"


class DoorOverrides(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.data = read_source(BASE)
        self.output = self.root / "新门.zip"

    def test_real_translated_pack_only_changes_selected_halves(self):
        source = self.root / "平移包.zip"
        # Paste anchor (123, 60, -220) means an offset of (+123, +5, -220).
        shifted = translate_raid(self.data, 123, 60, -220)
        shifted["custom"] = {"title": "保留", "list": [0, False, None, {"door": COPPER}]}
        shifted["gates"][0]["blocks"][0]["future"] = {"state": "untouched"}
        with ZipFile(source, "w") as z:
            z.writestr(RAID, json.dumps(shifted, ensure_ascii=False))
            z.writestr("data/test/function/other.mcfunction", "say hello")
        before = source.read_bytes()
        args = ["--source", str(source), "--door", "139", "78", "-213", COPPER,
                "--door", "140", "77", "-213", IRON, "--output", str(self.output)]
        with contextlib.redirect_stdout(io.StringIO()) as output:
            main(args)
        self.assertIn('last', output.getvalue())
        self.assertEqual(source.read_bytes(), before)
        expected = copy.deepcopy(shifted)
        for cell in expected["gates"][0]["blocks"]:
            x, y, z = cell["block"]
            if y in (77, 78) and z == -213 and x in (139, 140):
                cell["state"] = COPPER if x == 139 else IRON
        self.assertEqual(read_source(self.output), expected)
        with ZipFile(self.output) as z:
            self.assertEqual(set(z.namelist()), {"pack.mcmeta", RAID})
            self.assertEqual(json.loads(z.read("pack.mcmeta"))["pack"]["pack_format"], 48)
        with self.assertRaises(FileExistsError):
            write_override(source, expected)
        self.assertEqual(source.read_bytes(), before)

    def test_upper_half_excludes_lintel_and_other_floor(self):
        before = copy.deepcopy(self.data)
        updated = patch(self.data, [(16, 73, 7, COPPER), (16, 72, 7, COPPER)])
        self.assertEqual(before, self.data)
        cells, _ = index_gates(updated)
        old, _ = index_gates(self.data)
        self.assertEqual({p for p in cells if cells[p] != old[p]}, {(16, 72, 7), (16, 73, 7)})
        for pos in ((16, 74, 7), (-17, 74, 7)):
            with self.assertRaisesRegex(ValueError, "门楣"):
                patch(self.data, [(*pos, IRON)])
        for pos in ((16, 68, 7), (-17, 68, 7)):
            with self.assertRaisesRegex(ValueError, "不在 gates 中"):
                patch(self.data, [(*pos, IRON)])

    def test_single_face_and_adjacent_separate_boxes(self):
        # The return gate has a two-block-high face next to a one-block-high horizontal beam.
        cells, _ = index_gates(patch(self.data, [(17, 81, 32, IRON), (-17, 82, 25, COPPER)]))
        self.assertEqual(cells[17, 80, 32][1]["state"], IRON)
        self.assertEqual(cells[-17, 81, 25][1]["state"], COPPER)
        with self.assertRaisesRegex(ValueError, "门楣"):
            patch(self.data, [(-17, 83, 25, COPPER)])

    def test_reject_bad_requests_without_writing(self):
        for change in ((10000, 72, 7, IRON), (16, 72, 7, "minecraft:stone"),
                       (16, 72, 7, "minecraft:oak_trapdoor"), ("16.5", 72, 7, IRON),
                       (16, 73, 7, IRON)):
            with self.subTest(change=change), self.assertRaises(SystemExit), contextlib.redirect_stderr(io.StringIO()), \
                    contextlib.redirect_stdout(io.StringIO()):
                main(["--source", str(BASE), "--output", str(self.output),
                      "--door", "16", "72", "7", COPPER, "--door", *map(str, change)])
            self.assertFalse(self.output.exists())

    def test_do_not_bridge_gaps_or_other_gates(self):
        gate = self.data["gates"][0]
        missing = next(c for c in gate["blocks"] if c["block"] == [16, 73, 7])
        gate["blocks"].remove(missing)
        self.data["gates"][1]["blocks"].append(missing)
        with self.assertRaisesRegex(ValueError, "门楣"):
            patch(self.data, [(16, 72, 7, IRON)])
        gate["blocks"].append(missing)
        with self.assertRaisesRegex(ValueError, "重复"):
            patch(self.data, [(16, 72, 7, IRON)])

    def test_list_bom_and_ambiguous_zip(self):
        path = self.root / "raid_v3.json"
        path.write_text(json.dumps(self.data), encoding="utf-8-sig")
        with contextlib.redirect_stdout(io.StringIO()) as output:
            main(["--source", str(path), "--list"])
        self.assertIn("16 72 7\t下半\tminecraft:", output.getvalue())
        self.assertIn("16 74 7\t保护\tminecraft:iron_block", output.getvalue())
        self.assertEqual(list(self.root.iterdir()), [path])
        with ZipFile(self.output, "w") as z:
            z.writestr(RAID, path.read_bytes())
            z.writestr("backup/raid_v3.json", path.read_bytes())
        with self.assertRaisesRegex(ValueError, "唯一"):
            read_source(self.output)


if __name__ == "__main__":
    unittest.main()
