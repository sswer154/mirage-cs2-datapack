package com.sandrone.cs2fairplay;

import com.google.gson.Gson;
import com.google.gson.JsonParser;
import java.util.Set;
import java.util.UUID;

final class ChallengeReadyRegression {
    private static void check(boolean condition, String name) {
        if (!condition) throw new AssertionError(name);
    }

    static void run(ChallengeRules rules, String raw) {
        check(rules.restTicks() == 500 && rules.perkRestTicks() == 700, "rest times");
        var json = JsonParser.parseString(raw).getAsJsonObject();
        var gson = new Gson();
        check(rules.firstRestTicks() == 1200 && ChallengeRules.legacy().firstRestTicks() == 1200,
                "first wave lasts 60 seconds including fallback");
        json.remove("firstRestSeconds");
        check(gson.fromJson(json, ChallengeRules.class).checked().firstRestTicks() == 1200, "older pack opening");
        json.addProperty("firstRestSeconds", 70);
        var changed = gson.fromJson(json, ChallengeRules.class).checked();
        check(changed.firstRestTicks() == 1400 && changed.restTicks() == 500 && changed.perkRestTicks() == 700,
                "opening is separate from normal and perk rests");
        for (int bad : new int[]{-1, 0, 4, 131}) {
            json.addProperty("firstRestSeconds", bad);
            try {
                gson.fromJson(json, ChallengeRules.class).checked();
                throw new AssertionError("invalid first rest");
            } catch (IllegalArgumentException expected) { }
        }
        json.remove("firstRestSeconds");
        json.remove("perkRestSeconds");
        json.addProperty("restSeconds", 15);
        check(gson.fromJson(json, ChallengeRules.class).checked().perkRestTicks() == 500, "older pack +10s");
        json.addProperty("perkRestSeconds", 40);
        check(gson.fromJson(json, ChallengeRules.class).checked().perkRestTicks() == 800, "independent configuration");
        for (int bad : new int[]{-1,0,4,131}) {
            json.addProperty("perkRestSeconds", bad);
            try {
                gson.fromJson(json, ChallengeRules.class).checked();
                throw new AssertionError("invalid perk rest");
            } catch (IllegalArgumentException expected) { }
        }
        var vote = new ChallengeReady();
        var a = new UUID(1,1);
        var b = new UUID(1,2);
        var c = new UUID(1,3);
        vote.open(1, 1);
        vote.roster(Set.of(a, b));
        int end = 50 + rules.firstRestTicks();
        check(vote.toggle(a, 1, 1, 100, end) && vote.deadline(100, end) == end,
                "one ready cannot shorten the initial shop");
        check(vote.toggle(b, 1, 1, 110, end) && vote.deadline(110, end) == 170,
                "everyone ready retains the three-second countdown");
        vote.open(2, 3);
        check(vote.deadline(1, 700) == 700, "no empty-team skip");
        vote.roster(Set.of(a, b));
        check(!vote.toggle(c,2,3,1,700) && !vote.toggle(a,1,3,1,700)
                && !vote.toggle(a,2,2,1,700), "spectator, stale run or stale wave");
        check(vote.toggle(a,2,3,10,700) && !vote.toggle(a,2,3,11,700), "duplicate clicks");
        check(vote.count() == 1 && vote.total() == 2 && vote.deadline(10, 700) == 700, "waiting");
        check(vote.toggle(a,2,3,15,700) && vote.count() == 0, "cancel");
        vote.toggle(b,2,3,16,700);
        vote.forget(b);
        vote.roster(Set.of(a));
        vote.roster(Set.of(a,b));
        check(!vote.ready(b), "no reconnect vote");
        vote.toggle(a,2,3,20,700);
        vote.roster(Set.of(a));
        check(vote.deadline(21,700) == 81 && vote.locked(), "offline survivor cannot stall");
        vote.roster(Set.of(a,b));
        check(!vote.toggle(b,2,3,23,81) && vote.deadline(25,81) == 81, "no late extension");
        vote.open(2,4);
        vote.roster(Set.of(a,b));
        check(!vote.ready(a) && !vote.locked(), "new wave clears votes");
        vote.toggle(a,2,4,50,111);
        vote.toggle(b,2,4,50,111);
        check(vote.deadline(51,111) == 111 && vote.deadline(52,111) == 111, "never extend short rest");
        check(!vote.toggle(a,2,4,111,111), "deadline");
        vote.clear();
        check(vote.total() == 0 && vote.count() == 0 && !vote.toggle(a,2,4,100,111), "combat and exit");
    }
}
