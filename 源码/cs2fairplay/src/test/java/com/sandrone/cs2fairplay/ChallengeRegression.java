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
    public static void main(String[] args) throws Exception {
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
