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
        var state = new ChallengePerks();
        var rng = new java.util.Random(1091);
        for (boolean solo : List.of(true, false)) {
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
            for (int i = seen.size(); i > 2; i--) {
                var picks = state.draw(rng, solo);
                check(picks.size() == 3 && picks.stream().noneMatch(state.perks::contains), "exclude owned");
                state.perks.add(picks.getFirst());
            }
            check(state.draw(rng, solo).isEmpty(), "exhausted pool");
            state.perks.clear();
        }
        check(state.draw(new java.util.Random(7), false).equals(state.draw(new java.util.Random(7), false)),
                "repeatable weekly offers");
        check(state.reward(520, 900) == 520, "no extra credits");
        state.perks.addAll(List.of(ChallengePerks.Perk.STIPEND, ChallengePerks.Perk.INTEREST,
                ChallengePerks.Perk.BONUS, ChallengePerks.Perk.RECHARGE));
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
    }

    public static void main(String[] args) throws Exception {
        verifyPerks();
        var legacy = ChallengeRules.legacy().checked();
        check(legacy.waves().size() == 10 && legacy.restTicks() == 300, "legacy pacing");
        check(legacy.at(5).kind(0).equals("elite") && legacy.at(10).kind(0).equals("boss"), "leaders");
        for (int n = 1; n <= 10; n++) for (int size = 1; size <= 4; size++) {
            check(legacy.count(n,size) == 4+2*n+3*(size-1), "team size");
            check(legacy.limit(size) == 5+3*size, "spawn cap");
            check(legacy.at(n).reward() == 450+n*70, "reward");
        }
        var gson = new Gson();
        var raw = Files.readString(Path.of(args[0]));
        var rules = gson.fromJson(raw, ChallengeRules.class).checked();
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
