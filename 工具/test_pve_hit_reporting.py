"""Keep retired client hit claims out of PvE code and distributed mods (refs #1175)."""
import re
import unittest
from zipfile import ZipFile

from release_manifest import ROOT


# Match retired handlers, their mixins and their wire identifiers. Audit acknowledgements,
# gun-state recovery, server damage attribution and model-specific hit boxes remain valid.
RETIRED = re.compile(
    rb"(?i)(?:HitClaim|ClientHitTrace|LagCompensation|AckWire|TaCZClaimMixin|"
    rb"TaCZLagCompEntityUtilMixin|hit_claim|client_hit_trace|lagcomp(?:_ack)?|max_rewind_ms)"
)
RUNTIME = (".java", ".class", ".json", ".toml", ".cfg", ".properties", ".mcfunction")


def check_entry(path, content):
    match = RETIRED.search(path.encode()) or RETIRED.search(content)
    if match:
        raise ValueError(f"{path} 引用了已移除的命中上报组件 {match.group().decode()}")


class RetiredHitReporting(unittest.TestCase):
    def test_guard(self):
        for path, raw in (("HitClaim.class", b""), ("mixins.json", b'"TaCZClaimMixin"'),
                          ("Other.class", b"cs2fairplay:hit_claim")):
            with self.assertRaises(ValueError):
                check_entry(path, raw)
        check_entry("AuditWire$Ack.class", b"TaCZShotClock CoopHitboxResolver TaczHitAttribution")

    def test_sources_and_data(self):
        for base in (ROOT / "源码", ROOT / "数据包/cs2_bomb_datapack"):
            for p in base.rglob("*"):
                if p.suffix not in RUNTIME or not p.is_file():
                    continue
                rel = p.relative_to(base)
                if base.name == "源码" and (len(rel.parts) < 3 or rel.parts[1] != "src"
                                           or rel.parts[2] not in ("main", "client")):
                    continue
                check_entry(rel.as_posix(), p.read_bytes())

    def test_distributed_mods(self):
        for jar in (ROOT / "模组/mods").glob("*/*.jar"):
            with ZipFile(jar) as z:
                for path in z.namelist():
                    if path.endswith(RUNTIME):
                        check_entry(f"{jar.name}/{path}", z.read(path))


if __name__ == "__main__":
    unittest.main()
