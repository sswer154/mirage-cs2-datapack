package com.sandrone.cs2fairplay;

import com.google.gson.Gson;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import com.sandrone.cs2fairplay.ChallengeBoard.Score;

public final class ChallengeRegression {
    private static void check(boolean condition, String name) {
        if (!condition) throw new AssertionError(name);
    }
    private static void verifyPerks() {
        var rng = new java.util.Random(1091);
        for (boolean solo : List.of(true, false)) {
            var state = new ChallengePerks();
            var seen = java.util.EnumSet.noneOf(ChallengePerks.Perk.class);
            for (int i = 0; i < 1000; i++) {
                var offer = state.draw(rng, solo);
                check(offer.size() == 3 && offer.stream().distinct().count() == 3, "distinct offers");
                seen.addAll(offer);
            }
            check(seen.size() == (solo ? 20 : 24), "all eligible perks reachable");
            if (solo) for (var excluded : List.of(ChallengePerks.Perk.MEDIC, ChallengePerks.Perk.RESCUE,
                    ChallengePerks.Perk.GRIT, ChallengePerks.Perk.AURA))
                check(!seen.contains(excluded), "no team-only perk in solo");
            int slots = seen.stream().mapToInt(ChallengePerks.Perk::cap).sum();
            for (int left = slots; left > 0; left--) {
                var picks = state.draw(rng, solo);
                long eligible = seen.stream().filter(k -> state.level(k) < k.cap()).count();
                check(picks.size() == Math.min(3, eligible), "show remaining choices");
                check(picks.stream().distinct().count() == picks.size(), "no duplicate in one offer");
                check(picks.stream().allMatch(k -> seen.contains(k) && state.level(k) < k.cap()), "cap filter");
                check(state.upgrade(picks.getFirst()), "rank gained");
            }
            check(state.draw(rng, solo).isEmpty(), "exhausted pool");
            for (var perk : seen) check(!state.upgrade(perk) && state.level(perk) == perk.cap(), "cap enforced");
        }
        var state = new ChallengePerks();
        for (var perk : ChallengePerks.Perk.values()) {
            var target = new ChallengePerks();
            for (var other : ChallengePerks.Perk.values()) {
                if (other != perk) while (target.upgrade(other)) { }
            }
            for (int rank = 1; rank <= perk.cap(); rank++) {
                check(target.draw(rng, false).equals(List.of(perk)), "unfinished perk remains");
                int old = target.amount(perk);
                check(target.upgrade(perk) && target.amount(perk) > old, "increasing effect");
                check(perk.label(rank).contains(rank + "/" + perk.cap()), "level preview");
            }
            check(target.draw(rng, false).isEmpty(), "remove after max");
        }
        var lives = new ChallengePerks();
        lives.upgrade(ChallengePerks.Perk.LIFE);
        lives.revives--;
        lives.upgrade(ChallengePerks.Perk.LIFE);
        check(!lives.upgrade(ChallengePerks.Perk.LIFE) && lives.revives == 1, "do not refund spent revives");
        check(state.draw(new java.util.Random(7), false).equals(state.draw(new java.util.Random(7), false)),
                "repeatable weekly offers");
        check(state.reward(520, 900) == 520, "no extra credits");
        List.of(ChallengePerks.Perk.STIPEND, ChallengePerks.Perk.INTEREST,
                ChallengePerks.Perk.BONUS, ChallengePerks.Perk.RECHARGE).forEach(state::upgrade);
        check(state.reward(520, 900) == 914 && state.reward(520, 5000) == 1024, "income and cap");
        state.shield = 3.5f;
        state.recharge(100);
        check(state.shield == 4, "shield limit");
        state.shield = 0;
        state.recharge(199);
        check(state.shield == 0, "recharge timing");
        state.recharge(200);
        check(state.shield == 1, "shield recovery");
        state.shield = 9;
        state.recharge(300);
        check(state.shield == 9, "large shield retained");
        for (var perk : ChallengePerks.Perk.values()) while (state.upgrade(perk)) { }
        check(state.reward(520, Integer.MAX_VALUE) == 1528, "max reward and interest cap");
        state.shield = 7;
        state.recharge(400);
        check(state.shield == 8, "raised shield ceiling");
    }

    private static void verifyGrowth(ChallengeRules rules) {
        double[] scales = {1, 1.5, 2, 2.4};
        double[] finalBoss = {285, 495, 750, 1008};
        for (int size = 1; size <= 4; size++) {
            for (int wave = 1; wave <= 20; wave++) {
                int offset = wave - 1;
                for (var kind : rules.enemies().keySet()) {
                    var enemy = rules.enemies().get(kind);
                    double hp = switch (kind) {
                        case "normal" -> 19 + 3 * offset;
                        case "quick" -> 15 + 2 * offset;
                        case "heavy" -> 35 + 5 * offset;
                        case "splitter" -> 25 + 3 * offset;
                        case "shade" -> 17 + 2 * offset;
                        case "spore" -> 16 + 2 * offset;
                        case "screamer" -> 21 + 2 * offset;
                        case "healer" -> 24 + 3 * offset;
                        case "elite" -> 42 + 12 * size + wave * wave;
                        case "boss" -> 140 + 45 * size + wave * wave;
                        default -> throw new AssertionError(kind);
                    };
                    double armor = switch (kind) {
                        case "normal", "splitter", "healer" -> Math.min(10, offset);
                        case "quick", "shade", "screamer", "spore" -> Math.min(5, offset * 0.5);
                        case "heavy" -> Math.min(20, 8 + 2 * offset);
                        case "elite" -> Math.min(20, 10 + 2 * offset);
                        case "boss" -> 20;
                        default -> throw new AssertionError(kind);
                    };
                    check(enemy.armor().at(wave) == armor, kind + " armor");
                    double expected = Math.min(1024, hp * scales[size - 1]);
                    check(Math.abs(rules.hp(kind, wave, size, false, false) - expected) < 1e-6, kind + " hp");
                    check(Math.abs(ChallengeRules.attack(enemy.damage(), wave) - enemy.damage()
                            - Math.sqrt(wave)) < 1e-6, "fractional attack");
                }
            }
            check(rules.hp("boss", 10, size, false, false) == finalBoss[size - 1], "boss scaling");
        }
        check(rules.hp("elite", 5, 4, false, false) == 276, "elite");
        check(rules.hp("boss", 10, 4, true, false) == 1024, "weekly cap");
        check(Math.abs(rules.hp("normal", 10, 2, true, false) - 82.8) < 1e-6, "weekly");
        check(Math.abs(rules.hp("normal", 11, 2, false, true) - 84.525) < 1e-6, "endless absolute wave");
        check(rules.hp("normal", 1000000, 4, false, true) == 1024, "no integer overflow");
        check(rules.hp("boss", 1000000, 4, false, true) == 1024, "no quadratic overflow");
        for (int[] test : List.of(new int[]{-1,1,10}, new int[]{0,-1,10}, new int[]{8,2,7}, new int[]{0,1,21})) {
            try {
                new ChallengeRules.Armor(test[0],test[1],test[2]);
                throw new AssertionError("accepted invalid armor");
            } catch (IllegalArgumentException expected) { }
        }
    }

    private static void verifyPacing(ChallengeRules rules, String raw) {
        int[][] early = {{6,8,9,11}, {8,10,12,14}, {10,13,15,18}};
        double[] scales = {1,1.48,1.90,2.25};
        int[] singles = {6,8,10,12,14,17,19,21,23,25};
        for (int team = 1; team <= 4; team++) {
            for (int wave = 1; wave <= 30; wave++) {
                int cycle = (wave - 1) / 10;
                int count = wave <= 3 ? early[wave-1][team-1] : singles[(wave-1)%10] + 3 * (team-1);
                check(rules.count(wave, team) == count, "team curve");
                check(rules.initialCount(wave, team, false, true) == count + 4 * cycle, "endless count");
                check(rules.initialCount(wave, team, true, false) == count + count / 4, "weekly crowd");
                int cap = wave <= 10 ? 4 + 2 * team : 12;
                int reserved = wave % 10 == 0 ? team + 1 : 0;
                check(rules.reinforcementRoom(wave, team, 0, true) == cap - reserved, "phase reserve");
                check(rules.reinforcementRoom(wave, team, cap - reserved, false) == reserved, "reserve released");
                check(rules.reinforcementRoom(wave, team, cap + 1, false) == 0, "exhausted");
                for (var pair : rules.enemies().entrySet()) {
                    var enemy = pair.getValue();
                    String key = pair.getKey();
                    double step = Math.min(10, wave) - 1 + .5 * Math.max(0, wave - 10);
                    int leader = Math.min(10, wave);
                    double base = switch (key) {
                        case "normal" -> 19 + 3 * step;
                        case "quick" -> 15 + 2 * step;
                        case "heavy" -> 34 + 5 * step;
                        case "shade" -> 16 + 2 * step;
                        case "spore" -> 17 + 2 * step;
                        case "healer" -> 23 + 3 * step;
                        case "screamer" -> 20 + 2 * step;
                        case "splitter" -> 24 + 3 * step;
                        case "elite" -> 48 + team * 10 + leader * leader;
                        case "boss" -> 145 + team * 40 + leader * leader;
                        default -> throw new AssertionError(key);
                    };
                    double hp = Math.min(1024, base * scales[team-1] * (1 + cycle * .12));
                    check(Math.abs(hp - rules.hp(key, wave, team, false, true)) < 1e-6, "hp " + key);
                    double armor = switch (key) {
                        case "heavy" -> Math.min(16, 6 + wave - 1);
                        case "elite" -> Math.min(16, 10 + wave - 1);
                        case "boss" -> 18;
                        case "normal", "healer", "splitter" -> Math.min(8, .75 * (wave-1));
                        default -> Math.min(4, .5 * (wave-1));
                    };
                    check(enemy.armor().at(wave) == armor, "armor " + key);
                }
            }
        }
        check(rules.hp("boss",10,4,false,false) == 911.25, "final team boss");
        check(rules.hp("boss",10,4,true,false) == 1024, "weekly health clamp");
        check(rules.initialCount(100001,4,false,true) == 75, "endless count clamp");
        check(rules.attackAt(7, 1000) == 12, "endless attack clamp");
        var json = com.google.gson.JsonParser.parseString(raw).getAsJsonObject();
        var gson = new Gson();
        for (String field : List.of("lateGrowth","endlessHealthStep","attackCapWave","endlessExtraCap")) {
            var bad = json.deepCopy();
            bad.getAsJsonObject("pacing").addProperty(field, -1);
            try {
                gson.fromJson(bad, ChallengeRules.class).checked();
                throw new AssertionError("accepted " + field);
            } catch (RuntimeException expected) {
                // Gson wraps validation failures thrown in a record's canonical constructor.
                if (!(expected instanceof IllegalArgumentException)
                        && !(expected.getCause() instanceof IllegalArgumentException)) throw expected;
            }
        }
        json.remove("pacing");
        var oldPack = gson.fromJson(json, ChallengeRules.class).checked();
        check(oldPack.count(1,4) == 15 && oldPack.reinforcementRoom(1,1,2,false) == 10, "older pack");
    }

    public static void main(String[] args) throws Exception {
        CampaignProgressRegression.verify();
        ChallengeReconnectRegression.verify();
        ChallengeRescueRegression.verify();
        ChallengeRecoveryRegression.verify();
        EndlessBoardRegression.verify();
        check(ChallengeBoard.mapReady("b", "b"), "lobby activated selected map");
        check(!ChallengeBoard.mapReady("a", "b"), "never lock last week's stale map");
        check(ChallengeBoard.mapReady("a", ""), "standalone command without lobby");
        check(!ChallengeBoard.mapReady("未选择", "") && !ChallengeBoard.mapReady("", ""), "requires named map");
        var disconnected = ChallengeBoard.Result.teamLost(true, true);
        var wiped = ChallengeBoard.Result.teamLost(false, false);
        check(!ChallengeBoard.Result.teamLost(false, true).qualifies(true, true, 2), "spectator stays after survivor disconnect");
        check(!disconnected.qualifies(true, true, 1), "full disconnect in endless is not a defeat");
        check(wiped.qualifies(true, true, 1) && !wiped.qualifies(true, true, 0), "at least one wave before wipe");
        check(!wiped.qualifies(true, false, 5), "finite defeat not ranked");
        check(!ChallengeBoard.Result.ABORTED.qualifies(true, true, 10), "admin stop");
        check(ChallengeBoard.Result.VICTORY.qualifies(true, false, 10)
                && !ChallengeBoard.Result.VICTORY.qualifies(false, false, 10), "withdrawn team not ranked");
        verifyPerks();
        var legacy = ChallengeRules.legacy().checked();
        check(legacy.waves().size() == 10 && legacy.restTicks() == 300 && legacy.perkRestTicks() == 440, "legacy pacing");
        check(legacy.hp("normal", 1, 5, false, false) == legacy.hp("normal", 1, 4, false, false), "teamHealth upper clamp");
        var skillsCheck = new ChallengePerks();
        check(skillsCheck.activeSkillsSummary().isEmpty(), "no active skills initially");
        skillsCheck.medkit = true;
        skillsCheck.freeze = true;
        check(skillsCheck.activeSkillsSummary().equals("急救/冻结"), "active skills summary");
        check(legacy.at(5).kind(0).equals("elite") && legacy.at(10).kind(0).equals("boss"), "leaders");
        for (int n = 1; n <= 10; n++) for (int size = 1; size <= 4; size++) {
            check(legacy.count(n,size) == 4+2*n+3*(size-1), "team size");
            check(legacy.limit(size) == 5+3*size, "spawn cap");
            check(legacy.at(n).reward() == 450+n*70, "reward");
        }
        var gson = new Gson();
        var raw = Files.readString(Path.of(args[0]));
        var rules = gson.fromJson(raw, ChallengeRules.class).checked();
        verifyGrowth(legacy);
        verifyPacing(rules, raw);
        ChallengeServicesRegression.verify();
        ChallengeRecoveryRegression.verifyRewards(rules);
        var speeds = java.util.Map.of(
                "normal", 0.35, "quick", 0.40, "heavy", 0.30, "elite", 0.36, "boss", 0.35,
                "shade", 0.39, "screamer", 0.325, "healer", 0.315, "splitter", 0.335, "spore", 0.31);
        speeds.forEach((kind, speed) -> check(rules.enemies().get(kind).speed() == speed, kind + " speed"));
        legacy.enemies().forEach((kind, enemy) -> check(enemy.speed() == speeds.get(kind), kind + " fallback speed"));
        var custom = gson.fromJson(raw, com.google.gson.JsonObject.class);
        check(rules.enemies().get("spore").damage() == 2, "spore damage");
        for (int n = 1; n <= 20; n++) {
            for (int team = 1; team <= 4; team++) {
                int count = 0;
                for (int i = 0; i < rules.count(n, team) + 100; i++)
                    if (rules.at(n).kind(i).equals("spore")) count++;
                check(count == ((n - 1) % 10 >= 3 ? 1 : 0), "spore limit");
            }
        }
        var repeated = new ChallengeRules.Wave(10, 0, "", List.of("spore", "spore"));
        check(repeated.kind(0).equals("spore") && repeated.kind(1).equals("normal")
                && repeated.kind(2).equals("normal"), "duplicate spore slots");
        var invalidSpore = custom.deepCopy();
        invalidSpore.getAsJsonObject("enemies").getAsJsonObject("spore").addProperty("damage", 3);
        try {
            gson.fromJson(invalidSpore, ChallengeRules.class).checked();
            throw new AssertionError("accepted excessive spore damage");
        } catch (IllegalArgumentException expected) { }
        custom.remove("teamHealth");
        check(gson.fromJson(custom, ChallengeRules.class).checked().teamHealth().equals(legacy.teamHealth()),
                "default multipliers for earlier data packs");
        for (String scales : List.of("[1,2,3]", "[1,2,1,3]", "[1,2,3,12]", "[0,1,2,3]")) {
            custom.add("teamHealth", com.google.gson.JsonParser.parseString(scales));
            try {
                gson.fromJson(custom, ChallengeRules.class).checked();
                throw new AssertionError("accepted invalid teamHealth");
            } catch (IllegalArgumentException expected) { }
        }
        check(rules.at(rules.waves().size()+1).equals(rules.at(1)), "endless cycle");
        for (var key : List.of("restSeconds", "spawnInterval", "baseLimit", "growthPerPlayer")) {
            var invalid = gson.fromJson(raw, com.google.gson.JsonObject.class);
            invalid.addProperty(key, -1);
            try {
                gson.fromJson(invalid, ChallengeRules.class).checked();
                throw new AssertionError("accepted " + key);
            } catch (IllegalArgumentException expected) { }
        }
        check(ChallengeBoard.week(LocalDate.of(2027,1,3)).equals("2026-12-28"), "week across year");
        check(ChallengeBoard.week(LocalDate.of(2027,1,4)).equals("2027-01-04"), "Monday");
        String id = ChallengeBoard.key("map","weekly","a",true);
        check(!id.equals(ChallengeBoard.key("map","weekly","b",true)), "different week");
        check(!id.equals(ChallengeBoard.key("map","weekly","a",false)), "separate team");
        List<Score> scores = List.of();
        for (int n = 1; n <= 12; n++)
            scores = ChallengeBoard.ranked(scores, new Score("p" + n, "name", n, 100));
        scores = ChallengeBoard.ranked(scores, new Score("p12", "name", 12, 90));
        scores = ChallengeBoard.ranked(scores, new Score("p12", "name", 12, 120));
        check(scores.size() == 10 && scores.getFirst().ticks() == 90 && scores.getLast().cleared() == 3, "best ten");
        System.out.println("Challenge regression passed");
    }
}
