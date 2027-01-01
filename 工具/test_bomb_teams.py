"""Check the scoreboard-team handoff at the actual datapack command boundaries."""
from pathlib import Path
import re
import unittest


ROOT = Path(__file__).resolve().parents[1] / "数据包/cs2_bomb_datapack/data/cs2/function"


def commands(name):
    lines = (ROOT / f"{name}.mcfunction").read_text(encoding="utf-8").splitlines()
    return [line.strip() for line in lines if line.strip() and not line.lstrip().startswith("#")]


class BombTeams(unittest.TestCase):
    def ordered(self, name, *parts):
        remaining = iter(commands(name))
        for part in parts:
            self.assertTrue(any(part in line for line in remaining), f"{name}: missing or misplaced {part}")

    def test_every_team_takeover_is_guarded(self):
        self.assertEqual(commands("player/save_team"), ["return run cs2team save"])
        for path in ROOT.rglob("*.mcfunction"):
            name = path.relative_to(ROOT).with_suffix("").as_posix()
            lines = commands(name)
            for index, line in enumerate(lines):
                if re.search(r"\bteam join ", line):
                    self.assertRegex(line, r"team join cs2_(?:t|ct|cast) @s$")
                    self.assertTrue(any(re.search(
                        r"unless function cs2:(?:player/save_team|join/prepare) run return ", guard
                    ) for guard in lines[:index]), name)
                if re.search(r"\bteam leave ", line):
                    self.assertRegex(line, r"if entity @s\[team=cs2_(?:t|ct|cast)\] run team leave @s$")
                if re.search(r"\bteam (?:remove|empty|modify|add) ", line):
                    self.assertRegex(line, r"\bteam (?:remove|empty|modify|add) cs2_(?:t|ct|cast)\b", name)

    def test_ordinary_teams_are_valid_at_entry(self):
        for name in ("join/t", "join/ct", "join/cast", "join/prepare", "join/queue_request"):
            self.assertNotRegex("\n".join(commands(name)), r"\[team=!?(?:,|\])")
        self.assertNotIn("team remove cs2_spec", "\n".join(commands("load")))

    def test_save_failure_precedes_inventory_and_queue_changes(self):
        self.ordered("join/prepare", "team=cs2dm_lobby_t", "team=cs2dm_lobby_ct",
                     "unless function cs2:player/save_team run return fail",
                     "if function cs2:player/save_inventory run return 1",
                     "unless entity @s[team=cs2_cast] run cs2team restore", "return fail")
        for entry in ("do_t", "do_ct", "freeze_t", "freeze_ct", "queue_wait"):
            self.assertEqual(commands(f"join/{entry}")[0], "execute unless function cs2:join/prepare run return fail")
        self.ordered("join/queue_request", "unless function cs2:join/queue_wait run return fail",
                     "scoreboard players set @s cs2_queued_team")
        self.ordered("join/apply_queue", "unless function cs2:player/save_team run return run function cs2:join/cancel_queue",
                     "cs2:join/sync_side", "cs2_team = @s cs2_queued_team", "team join")
        self.ordered("join/sync_side", "cs2:player/save_team", "cs2_team = #side", "team join")
        for step in ("queue_wait", "apply_queue", "sync_side", "clear_queue"):
            self.assertNotIn("cs2team restore", "\n".join(commands(f"join/{step}")))

    def test_cast_keeps_team_record_until_departure(self):
        self.ordered("join/cast", "cs2dm leave", "cs2:player/save_team", "cs2lobby clear_seat",
                     "team leave", "team join cs2_cast", "cs2inventory restore")
        self.assertNotIn("cs2team restore", "\n".join(commands("join/cast")))
        self.ordered("player/tick", "cs2_team matches 3 unless entity @s[team=cs2_cast]", "cs2:player/check_seen")
        self.ordered("join/leave", "cs2fairplay detach_cast", "cs2:join/to_lobby")
        self.ordered("join/to_lobby", "team=cs2_t]", "team=cs2_ct]", "team=cs2_cast]",
                     "cs2_inmatch 0", "cs2:join/clear_queue", "cs2team restore")

    def test_game_end_stop_and_queue_cancellation(self):
        for game in ("match/end", "match/stop"):
            self.ordered(game, "as @a[scores={cs2_inmatch=1}] run function cs2:join/to_lobby",
                         "cs2:join/end_queue", "scoreboard players set * cs2_inmatch 0")
            self.assertIn("cs2fairplay return_cast", commands(game))
        self.ordered("join/end_queue", "cs2:join/cancel_queue", "reset * cs2_queued_team")
        self.ordered("join/cancel_queue", "unless score @s cs2_inmatch matches 1 run function cs2:join/to_lobby")
        self.ordered("setup/reset", "cs2:match/stop")
        self.ordered("practice/leave", "cs2:match/stop")

    def test_rejoin_preserves_live_seats_and_recovers_after_reset(self):
        self.assertEqual(commands("player/mode_free"), ["return run cs2inventory mode_free"])
        self.ordered("player/on_join", "unless function cs2:player/mode_free run return 0",
                     "if score @s cs2_dm matches 1 run return 0", "if score @s cs2_pve matches 1 run return 0",
                     "team=cs2dm_lobby_t", "team=cs2dm_lobby_ct",
                     "team=cs2_cast] run return run cs2inventory restore",
                     "cs2_ready_team matches 1 if entity @s[team=cs2_t] run return",
                     "cs2_ready_team matches 1 if entity @s[team=cs2_ct] run return",
                     "cs2_queued_team matches 1..2 run return 0",
                     "unless score #state cs2_state matches 1..6 if score @s cs2_inmatch matches 1 run return run function cs2:player/rejoin_lobby",
                     "cs2:player/has_saved_inventory run return run function cs2:player/rejoin_lobby",
                     "team=cs2_t] run team leave", "team=cs2_ct] run team leave",
                     "if score @s cs2_inmatch matches 0 run cs2team restore",
                     "cs2_inmatch matches 0 run return 0")
        self.ordered("player/rejoin_lobby", "cs2:join/to_lobby")


if __name__ == "__main__":
    unittest.main()
