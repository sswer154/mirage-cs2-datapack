"""Regression tests using the current distribution without writing to it."""
from io import BytesIO
import hashlib
import json
import unittest
from zipfile import ZipFile

from release_manifest import PACK, ROOT, client_manifest, local_files, validate, verify_links


class ReleaseChecks(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.files = local_files()
        cls.jar = next(p for p in cls.files if p.startswith("模组/mods/客户端模组/cs2ai-"))

    def test_complete(self):
        manifest = validate(self.files, "1" * 40)
        self.assertEqual(sum(r["path"].endswith(".jar") for r in manifest["files"]), 14)
        self.assertTrue(all(len(r["sha256"]) == 64 for r in manifest["files"]))

    def test_updater_snapshot(self):
        release = validate(self.files, "1" * 40)
        text = client_manifest(release, self.files)
        actual = json.loads(text)
        self.assertEqual(actual["schema"], 1)
        rows = actual["files"]
        expected = sorted(row["path"] for row in release["files"] if row["side"] == "客户端")
        self.assertEqual([r["path"] for r in rows], expected)
        self.assertTrue(any(p.endswith(".jar") for p in expected))
        self.assertTrue(any(p.endswith(".zip") for p in expected))
        self.assertNotIn("https://", text)
        for row in rows:
            blob = self.files[row["path"]]
            self.assertEqual(row["size"], len(blob))
            self.assertEqual(row["sha256"], hashlib.sha256(blob).hexdigest())
            git_blob = b"blob %d\x00" % len(blob) + blob
            self.assertEqual(row["sha"], hashlib.sha1(git_blob).hexdigest())
        self.assertEqual(text, client_manifest(validate(self.files), self.files))
        self.assertEqual(text, (ROOT / "更新器/client-manifest.json").read_text(encoding="utf-8"),
                         "同步更新器清单后再发布")

    def test_missing_side(self):
        bad = self.files.copy()
        del bad[self.jar]
        with self.assertRaisesRegex(ValueError, "缺少 .*cs2ai"):
            validate(bad)

    def test_old_version_left(self):
        bad = self.files | {"模组/mods/客户端模组/cs2ai-old.jar": self.files[self.jar]}
        with self.assertRaisesRegex(ValueError, "多余.*cs2ai-old"):
            validate(bad)

    def test_different_hash(self):
        with self.assertRaisesRegex(ValueError, "cs2ai 双端"):
            validate(self.files | {self.jar: self.files[self.jar] + b"changed"})

    def test_missing_pack_entry(self):
        buf = BytesIO()
        with ZipFile(buf, "w") as z:
            z.writestr("pack.mcmeta", self.files[PACK + "/pack.mcmeta"])
        with self.assertRaisesRegex(ValueError, "ZIP 清单"):
            validate(self.files | {PACK + ".zip": buf.getvalue()})

    def test_same_name_different_content(self):
        with self.assertRaisesRegex(ValueError, "pack.mcmeta"):
            validate(self.files | {PACK + "/pack.mcmeta": b"{}"})

    def test_wrong_link(self):
        manifest = validate(self.files, "a" * 40)
        doc = "\n".join(f"[download]({r['url']})" for r in manifest["files"])
        verify_links(doc, manifest)
        with self.assertRaisesRegex(ValueError, "README"):
            verify_links(doc.replace("a" * 40, "master", 1), manifest)


if __name__ == "__main__":
    unittest.main()
