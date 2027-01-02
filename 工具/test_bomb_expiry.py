"""Execute the C4 scoreboard branches in the release datapack without starting a server."""
from collections import Counter
from pathlib import Path
import json
import re
import unittest


ROOT = Path(__file__).resolve().parents[1]
DATA = ROOT / "数据包/cs2_bomb_datapack/data/cs2"


def commands(name):
    text = (DATA / "function" / (name + ".mcfunction")).read_text(encoding="utf-8-sig")
    return [line for line in text.splitlines() if line and not line.startswith("#")]


def matches(value, bounds):
    if value is None:
        return False
    if ".." not in bounds:
        return value == int(bounds)
    lower, upper = bounds.split("..")
    return (not lower or value >= int(lower)) and (not upper or value <= int(upper))


class Bomb:
    """Only scoreboard control flow and C4 effects. No world, economy or player simulation."""
    def __init__(self, timer=1):
        self.score = {"#state": 4, "#bomb": 3, "#bomb_timer": timer, "#boom_armed": 0, "#ot": 1}
        self.score.update(cs2_carrier=1, cs2_defuse=45)
        self.plays = self.stops = self.blasts = 0
        self.visible = True

    def run(self, name):
        for line in commands(name):
            if not name.startswith("bomb/") and name not in ("round/end_ct", "round/end_t"):
                if not (line.startswith("scoreboard players set #state ") or "function cs2:bomb/clear" in line):
                    continue
            if self.step(line):
                return

    def step(self, line):
        if line.startswith("execute "):
            tests, action = line[8:].split(" run ", 1)
            if tests.startswith(("as ", "at ")):
                if action == "cs2wave detonate":
                    self.blasts += 1
                return
            while tests:
                condition = re.match(r"(if|unless) score (\S+) \S+ matches (\S+)\s*", tests)
                if not condition:
                    raise AssertionError("Unexpected C4 condition: " + tests)
                sign, player, bounds = condition.groups()
                if matches(self.score.get(player), bounds) != (sign == "if"):
                    return
                tests = tests[condition.end():]
            return self.step(action)
        if line.startswith("return run "):
            self.step(line[11:])
            return True
        if line.startswith("return "):
            return True
        if line.startswith("function cs2:"):
            child = line.split(":", 1)[1]
            if child not in ("bomb/blink", "bomb/bossbar", "util/feed_target"):
                self.run(child)
        elif line.startswith("scoreboard players reset * "):
            self.score.pop(line.split()[-1], None)
        elif line.startswith("scoreboard players "):
            _, _, op, key, _, value = line.split()
            if op == "set":
                self.score[key] = int(value)
            elif op in ("add", "remove"):
                self.score[key] = self.score.get(key, 0) + int(value) * (1 if op == "add" else -1)
            else:
                raise AssertionError("Unexpected scoreboard operation: " + line)
            if key == "#c4_sfx" and value == "6":
                self.plays += 1
        elif line == "bossbar set cs2:bomb visible false":
            self.visible = False
        elif line == "stopsound @a player cs2:c4.explosion":
            self.stops += 1


class BombExpiry(unittest.TestCase):
    def assert_cleared(self, bomb):
        self.assertFalse(bomb.visible)
        self.assertNotIn("cs2_carrier", bomb.score)
        self.assertNotIn("cs2_defuse", bomb.score)
        for key in ("#boom_armed", "#bomb_timer", "#bomb"):
            self.assertEqual(bomb.score[key], 0, key)

    def test_final_tick_defuse_wins(self):
        bomb = Bomb(2)
        bomb.run("bomb/tick")
        self.assertEqual((bomb.score["#bomb_timer"], bomb.score["#boom_armed"]), (1, 0))
        bomb.run("bomb/tick")
        self.assertEqual((bomb.score["#bomb_timer"], bomb.score["#boom_armed"]), (1, -1))
        bomb.run("bomb/defused")
        bomb.run("bomb/defused")
        bomb.run("bomb/boom")
        bomb.run("bomb/explode")
        self.assertEqual((bomb.score["#winner"], bomb.score["#c4_sfx"]), (2, 2))
        self.assertEqual((bomb.plays, bomb.blasts), (0, 0))
        self.assert_cleared(bomb)

    def test_expiry_sound_once_then_38_tick_delay(self):
        for old_server in (False, True):
            bomb = Bomb()
            bomb.run("bomb/tick")
            bomb.run("bomb/tick" if old_server else "bomb/boom")
            self.assertEqual((bomb.score["#bomb_timer"], bomb.score["#boom_armed"]), (0, 38))
            for remaining in range(38, 0, -1):
                self.assertEqual(bomb.score["#boom_armed"], remaining)
                bomb.run("bomb/defused")
                self.assertEqual((bomb.plays, bomb.blasts), (1, 0))
                bomb.run("bomb/tick")
            bomb.run("bomb/explode")
            self.assertEqual((bomb.plays, bomb.blasts, bomb.score["#winner"]), (1, 1, 1))
            self.assert_cleared(bomb)

    def test_settlement_halftime_and_reset_cancel_blast(self):
        for phase in ("round/end", "round/halftime", "round/overtime_halftime", "round/overtime_start",
                      "match/reset", "practice/end_round"):
            with self.subTest(phase=phase):
                bomb = Bomb()
                bomb.run("bomb/tick")
                bomb.run("bomb/boom")
                for _ in range(37):
                    bomb.run("bomb/tick")
                bomb.run(phase)
                self.assert_cleared(bomb)
                for action in ("bomb/tick", "bomb/boom", "bomb/defused", "bomb/explode"):
                    bomb.run(action)
                self.assertEqual((bomb.score["#c4_sfx"], bomb.stops, bomb.blasts), (0, 1, 0))

    def test_invalid_state_or_missing_bomb_cannot_arm(self):
        for key, value in (("#state", 5), ("#state", 6), ("#bomb", 0), ("#bomb", 1)):
            bomb = Bomb()
            bomb.run("bomb/tick")
            bomb.score[key] = value
            for action in ("bomb/boom", "bomb/tick", "bomb/defused", "bomb/explode"):
                bomb.run(action)
            self.assertEqual((bomb.plays, bomb.blasts), (0, 0))

    def test_shop_slots_unique(self):
        pages = list((DATA / "shop").rglob("*.json"))
        self.assertTrue(pages)
        for path in pages:
            with self.subTest(page=path.name):
                page = json.loads(path.read_text(encoding="utf-8-sig"))
                slots = Counter(item["slot"] for item in page.get("items", []))
                self.assertEqual([slot for slot, n in slots.items() if n > 1], [])
                if path.name == "test_all2.json":
                    back = [item for item in page["items"] if item["slot"] == 45]
                    self.assertEqual([item["commands"] for item in back], [["cs2shop switch cs2:test_all"]])


if __name__ == "__main__":
    unittest.main()
