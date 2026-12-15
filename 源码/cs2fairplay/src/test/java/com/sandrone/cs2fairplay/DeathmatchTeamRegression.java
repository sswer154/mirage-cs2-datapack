package com.sandrone.cs2fairplay;

import java.util.List;

/** No server bootstrap required. Exercises the same admission and recovery decisions as Deathmatch. */
public final class DeathmatchTeamRegression {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    static void run() {
        var direct = new Deathmatch.EntryCheck(true, false, true, false, false, false, true, false, false);
        var lobby = new Deathmatch.EntryCheck(true, false, true, false, false, true, false, true, true);
        check(direct.problem() == null && lobby.problem() == null, "free or external team, lobby team with saved bag");
        check(new Deathmatch.EntryCheck(true, false, true, false, false, true, false, false, true).problem() == null,
                "legacy waiting player with saved inventory");
        var rejected = List.of(
                new Deathmatch.EntryCheck(false, false, true, false, false, false, true, false, false),
                new Deathmatch.EntryCheck(true, true, true, false, false, true, false, true, true),
                new Deathmatch.EntryCheck(true, false, false, false, false, true, false, true, true),
                new Deathmatch.EntryCheck(true, false, true, true, false, false, true, false, false),
                new Deathmatch.EntryCheck(true, false, true, false, true, true, false, true, true),
                new Deathmatch.EntryCheck(true, false, true, false, false, true, false, true, false),
                new Deathmatch.EntryCheck(true, false, true, false, false, false, false, false, false),
                new Deathmatch.EntryCheck(true, false, true, false, false, false, true, true, false),
                new Deathmatch.EntryCheck(true, false, true, false, false, false, true, false, true));
        for (var state : rejected) {
            check(state.problem() != null && !state.problem().isBlank(), "explicit rejection for " + state);
        }
        check(Deathmatch.Recovery.plan(true, true, false, true, true) == Deathmatch.Recovery.NONE,
                "same-match reconnect keeps assigned team");
        check(Deathmatch.Recovery.plan(false, true, false, false, false) == Deathmatch.Recovery.MATCH,
                "match ended offline, temporary team already removed");
        check(Deathmatch.Recovery.plan(false, true, true, true, true) == Deathmatch.Recovery.MATCH,
                "match snapshot owns recovery before old lobby data");
        check(Deathmatch.Recovery.plan(false, false, true, true, false) == Deathmatch.Recovery.WAITING,
                "lobby disconnected, no seat after reconnect");
        check(Deathmatch.Recovery.plan(false, false, true, false, false) == Deathmatch.Recovery.WAITING,
                "retry saved external team without current team");
        check(Deathmatch.Recovery.plan(false, false, false, true, false) == Deathmatch.Recovery.WAITING,
                "stale temporary team after restart");
        check(Deathmatch.Recovery.plan(false, false, false, false, true) == Deathmatch.Recovery.WAITING,
                "legacy orphaned score");
        check(Deathmatch.Recovery.plan(false, false, false, false, false) == Deathmatch.Recovery.NONE,
                "ordinary players and completed recovery untouched");
        System.out.println("DeathmatchTeamRegression PASS (admission, stale teams, reconnect, return ownership)");
    }

    public static void main(String[] args) { run(); }
}
