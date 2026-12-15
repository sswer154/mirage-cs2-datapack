package com.sandrone.cs2fairplay;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.List;

final class ChallengePacingRegression {
    private static final Gson JSON = new Gson();

    private static void check(boolean condition, String name) {
        if (!condition) throw new AssertionError(name);
    }

    static void run(ChallengeRules rules) {
        int[][] early = {{6,8,10,12}, {8,11,13,16}, {10,14,17,21}};
        double[] scales = {1,1.48,1.95,2.40};
        int[] intervals = {12,10,8,7};
        int[] extra = {0,0,1,2,2,3,4,4,5,6};
        int[] soloReduction = {0,0,0,1,1,1,2,2,2,3};
        int[] teamReduction = {0,0,0,0,0,1,1,1,1,2};
        check(rules.enemies().get("quick").damage() == 3 && rules.enemies().get("heavy").damage() == 6
                && rules.enemies().get("elite").damage() == 8, "melee threat");
        for (int team = 1; team <= 4; team++) {
            check(rules.limit(team) == 5 + 4 * team, "concurrent limit");
            check(rules.spawnInterval(team) == intervals[team-1], "spawn interval");
            for (int wave = 1; wave <= 200; wave++) {
                int index = Math.min(wave, 10) - 1;
                int reduction = team == 1 ? soloReduction[index] : teamReduction[index];
                check(rules.limit(team, wave) == 5 + 4 * team + extra[index], "limit ramp " + team + "/" + wave);
                check(rules.spawnInterval(team, wave) == intervals[team-1] - reduction, "interval ramp " + team + "/" + wave);
                int cycle = (wave - 1) / 10;
                int count = wave <= 3 ? early[wave-1][team-1] : 6 + 2 * ((wave-1)%10) + 5 * (team-1);
                check(rules.count(wave, team) == count, "team curve");
                check(rules.initialCount(wave, team, false, true) == count + Math.min(60, 4 * cycle), "endless count");
                check(rules.initialCount(wave, team, true, false) == count + count / 4, "weekly crowd");
                int cap = wave <= 10 ? 2 + 4 * team : 12;
                int reserved = wave % 10 == 0 ? team + 1 : 0;
                check(rules.reinforcementRoom(wave, team, 0, true) == cap - reserved, "phase reserve");
                check(rules.reinforcementRoom(wave, team, cap - reserved, false) == reserved, "reserve released");
                check(rules.reinforcementRoom(wave, team, cap + 1, false) == 0, "exhausted");
                for (var pair : rules.enemies().entrySet()) {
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
                        case "heavy" -> Math.min(19, 10 + wave - 1);
                        case "elite" -> Math.min(18, 12 + wave - 1);
                        case "boss" -> 20;
                        case "normal", "healer", "splitter" -> Math.min(8, .9 * (wave-1));
                        default -> Math.min(4, .5 * (wave-1));
                    };
                    check(pair.getValue().armor().at(wave) == armor, "armor " + key);
                    int tier = rules.resistance(key, wave, team);
                    check(tier == expectedResistance(key, wave, team) && tier <= 3, "resistance " + key + "/" + wave);
                }
            }
        }
        check(rules.hp("boss",10,4,false,false) == 972, "final team boss");
        check(rules.hp("boss",10,4,true,false) == 1024, "weekly health clamp");
        check(rules.initialCount(100001,4,false,true) == 81, "endless count clamp");
        check(rules.attackAt(7, 1000) == 12, "endless attack clamp");
        check(rules.resistance("boss", Integer.MAX_VALUE, 4) == 3, "resistance clamp");
        checkPacks(rules);
    }

    private static int expectedResistance(String kind, int wave, int team) {
        if (wave <= 3) return 0;
        if (wave <= 7) return team >= 3 && (kind.equals("heavy") || kind.equals("elite")) ? 1 : 0;
        boolean leader = kind.equals("boss") || kind.equals("elite");
        if (wave <= 10) return (leader || kind.equals("heavy") ? 1 : 0) + (team >= 3 ? 1 : 0);
        if (leader) return wave <= 20 ? 2 : 3;
        return team >= 3 && wave >= 18 ? 2 : 1;
    }

    private static void checkPacks(ChallengeRules rules) {
        var json = JSON.toJsonTree(rules).getAsJsonObject();
        checkSpawnRamp(json.deepCopy());
        json.getAsJsonObject("pacing").remove("spawnRamp");
        var fixed = JSON.fromJson(json, ChallengeRules.class).checked();
        for (int team = 1; team <= 4; team++) {
            check(fixed.limit(team, 100) == rules.limit(team)
                    && fixed.spawnInterval(team, 100) == rules.spawnInterval(team), "legacy fixed team pacing");
        }
        for (String field : List.of("lateGrowth","endlessHealthStep","attackCapWave","endlessExtraCap")) {
            var bad = json.deepCopy();
            bad.getAsJsonObject("pacing").addProperty(field, -1);
            reject(bad, field);
        }
        for (String invalid : List.of("[12,10,8]", "[12,10,8,1]", "[12,10,8,201]")) {
            var bad = json.deepCopy();
            bad.getAsJsonObject("pacing").add("spawnIntervals", JsonParser.parseString(invalid));
            reject(bad, "spawnIntervals");
        }
        var bands = json.getAsJsonObject("pacing").getAsJsonArray("resistance");
        for (String invalid : List.of("[1,1,1,4]", "[0,-1,0,0]", "[1,2,3]")) {
            var bad = json.deepCopy();
            bad.getAsJsonObject("pacing").getAsJsonArray("resistance").get(0).getAsJsonObject()
                    .add("heavy", JsonParser.parseString(invalid));
            reject(bad, "resistance");
        }
        bands.get(1).getAsJsonObject().addProperty("fromWave", 4);
        reject(json, "duplicate threshold");
        bands.get(1).getAsJsonObject().addProperty("fromWave", 3);
        reject(json, "descending threshold");
        json.getAsJsonObject("pacing").remove("resistance");
        json.getAsJsonObject("pacing").remove("spawnIntervals");
        json.addProperty("spawnInterval", 17);
        var previous = JSON.fromJson(json, ChallengeRules.class).checked();
        check(previous.spawnInterval(4, 30) == 17 && previous.resistance("boss", 30, 4) == 0, "old pacing");
        json.remove("pacing");
        var oldPack = JSON.fromJson(json, ChallengeRules.class).checked();
        check(oldPack.count(1,4) == 21 && oldPack.reinforcementRoom(1,1,2,false) == 10
                && oldPack.limit(3, 100) == 17 && oldPack.spawnInterval(3, 100) == 17
                && oldPack.resistance("heavy", 8, 4) == 0, "older pack");
    }

    private static void checkSpawnRamp(JsonObject json) {
        var pacing = json.getAsJsonObject("pacing");
        var ramp = pacing.getAsJsonObject("spawnRamp");
        for (String field : List.of("capWave", "extraLimit", "intervalReduction")) {
            var saved = ramp.remove(field);
            reject(json, "missing spawnRamp." + field);
            ramp.add(field, saved);
        }
        ramp.addProperty("capWave", 1);
        reject(json, "capWave before first increase");
        ramp.addProperty("capWave", 4);
        for (int invalid : List.of(-1, 44, Integer.MAX_VALUE)) {
            ramp.addProperty("extraLimit", invalid);
            reject(json, "extraLimit " + invalid);
        }
        ramp.addProperty("extraLimit", 43);
        for (String invalid : List.of("[1,2,3]", "[1,2,3,4,5]", "[0,-1,0,0]", "[0,0,null,0]", "[0,0,0,6]")) {
            ramp.add("intervalReduction", JsonParser.parseString(invalid));
            reject(json, "intervalReduction " + invalid);
        }
        ramp.add("intervalReduction", JsonParser.parseString("[0,3,6,5]"));
        var custom = JSON.fromJson(json, ChallengeRules.class).checked();
        check(custom.limit(4, 3) == 49 && custom.limit(4, 4) == 64 && custom.limit(4, Integer.MAX_VALUE) == 64,
                "custom cap wave and upper limit");
        check(custom.spawnInterval(1, 4) == 12 && custom.spawnInterval(2, 3) == 8
                && custom.spawnInterval(3, 2) == 6 && custom.spawnInterval(4, 3) == 4
                && custom.spawnInterval(4, Integer.MAX_VALUE) == 2, "custom reductions and minimum interval");
        pacing.remove("spawnIntervals");
        json.addProperty("spawnInterval", 7);
        reject(json, "reduction below scalar minimum");
        json.addProperty("spawnInterval", 8);
        var scalar = JSON.fromJson(json, ChallengeRules.class).checked();
        check(scalar.spawnInterval(3, 4) == 2, "ramp with scalar interval");
    }

    private static void reject(JsonObject json, String field) {
        try {
            JSON.fromJson(json, ChallengeRules.class).checked();
            throw new AssertionError("accepted " + field);
        } catch (RuntimeException expected) {
            // Gson wraps validation failures thrown in a record's canonical constructor.
            if (!(expected instanceof IllegalArgumentException)
                    && !(expected.getCause() instanceof IllegalArgumentException)) throw expected;
        }
    }
}
