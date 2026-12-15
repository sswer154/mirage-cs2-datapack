package com.sandrone.cs2fairplay;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class ChallengeRescueRegression {
    private static void check(boolean ok, String scenario) {
        if (!ok) throw new AssertionError(scenario);
    }

    static void verify() {
        verifyDeadlines();
        verifyBleedLock();
        verifyAssignments();
        verifyOpenSlots();
    }

    private static void verifyBleedLock() {
        var row = new ChallengeMode.PlayerRun("patient");
        var state = row.coop;
        var rescuer = new ChallengePerks();
        UUID patient = new UUID(0, 1), helper = new UUID(0, 2);
        var patients = Map.of(patient, state);
        var online = List.of(patient, helper);
        state.startDown(100);
        check(!row.expireDowned(699) && state.until == 700, "one tick left before first rescue");
        for (int now = 700; now < 800; now++) {
            var pairs = ChallengeRescue.tick(patients, online, id -> id, (p, h) -> 1, now);
            check(helper.equals(pairs.get(patient)) && !row.expireDowned(now) && state.until == now + 1,
                    "rescue wins the deadline tie and keeps the final tick");
            int percent = state.rescuePercent(rescuer);
            check(percent == now - 699, "continuous rescue advances once per tick");
            if (percent == 100) state.finishRecovery(now);
        }
        check(row.alive && row.deaths == 0 && !state.down() && state.protectedUntil == 859
                        && state.helper == null && state.progress == 0,
                "full rescue restores the patient and clears the lock");

        state.startDown(1000);
        for (int now = 1598; now < 1618; now++) {
            ChallengeRescue.tick(patients, online, id -> id, (p, h) -> 1, now);
            check(!row.expireDowned(now) && state.until - now == 3, "no bleed or extra time while paired");
        }
        check(state.progress == 20, "rescue in progress across the original deadline");
        for (int now = 1618; now <= 1620; now++) {
            var pairs = ChallengeRescue.tick(patients, online, id -> id, (p, h) -> Double.POSITIVE_INFINITY, now);
            check(pairs.isEmpty() && state.helper == null && state.progress == 0 && state.until == 1620,
                    "loss of eligibility releases the lock and discards partial progress");
            check(row.expireDowned(now) == (now == 1620), "interrupted timer consumes exactly three remaining ticks");
        }
        check(!row.alive && row.deaths == 1 && !row.expireDowned(1621), "one death after interruption");
    }

    private static void verifyDeadlines() {
        var row = new ChallengeMode.PlayerRun("absent");
        var state = row.coop;
        state.startDown(100);
        state.disconnect(0);
        check(!row.expireDowned(699) && state.until == 700 && !state.awaitingRecovery(),
                "offline in the same phase keeps the original deadline");
        check(!state.queuePhaseRecovery(700) && row.expireDowned(700), "timeout wins a phase boundary tie");
        check(!row.alive && row.deaths == 1 && !state.down(), "absent player no longer counts for evacuation");
        check(!row.expireDowned(705) && !row.markDead() && row.deaths == 1, "no duplicate death");

        row.alive = true;
        state.resetWave(800, true);
        state.startDown(810);
        state.disconnect(0);
        check(state.queuePhaseRecovery(820) && !state.down() && !row.expireDowned(1415),
                "pre-transition down is recovered even if the player is offline");
        check(state.awaitingRecovery() && !state.queuePhaseRecovery(1415), "only one transition recovery");
        state.finishRecovery(1415);
        check(state.protectedUntil == 880 && !state.awaitingRecovery(), "login does not refresh protection");

        state.startDown(1420);
        state.disconnect(0);
        check(!row.expireDowned(1450) && state.down() && !state.awaitingRecovery(),
                "disconnect during evacuation cannot trigger a free recovery");
        check(row.expireDowned(2025) && !row.alive && row.deaths == 2,
                "605 ticks offline during evacuation ends the second life");

        row.alive = true;
        state.resetWave(2090, true);
        state.startDown(2100);
        check(state.queuePhaseRecovery(2120), "rest transition");
        check(state.recoveryHealth() == 8, "normal recovery during rest");
        int pendingHealth = state.recoveryHealth();
        state.resetWave(2450, false);
        check(pendingHealth == 8 && state.protectedUntil == 2510, "recovery HP with current wave protection");
        check(!state.awaitingRecovery() && !state.down() && state.downs == 0, "new wave consumes stale recovery");
    }

    private static void verifyAssignments() {
        UUID a = new UUID(0, 1), b = new UUID(0, 2), x = new UUID(0, 3), y = new UUID(0, 4);
        var first = new ChallengePerks();
        var second = new ChallengePerks();
        first.startDown(10);
        second.startDown(15);
        var patients = new LinkedHashMap<UUID, ChallengePerks>();
        patients.put(x, first);
        patients.put(y, second);
        second.helper = a;
        second.progress = 99;
        var pairs = ChallengeRescue.assign(patients, List.of(a), id -> id, (target, helper) -> 1);
        check(pairs.equals(Map.of(y, a)) && second.progress == 99, "earlier patient cannot steal a busy helper");
        pairs = ChallengeRescue.assign(patients, List.of(b, a), id -> id,
                (target, helper) -> helper.equals(b) ? 0.25 : 4);
        check(pairs.equals(Map.of(x, b, y, a)) && second.progress == 99, "closer newcomer cannot reset progress");

        first.progress = 12;
        pairs = ChallengeRescue.assign(patients, List.of(a, b), id -> id,
                (target, helper) -> target.equals(x) ? Double.POSITIVE_INFINITY : 1);
        check(pairs.equals(Map.of(y, a)) && first.helper == null && first.progress == 0,
                "loss of eligibility releases just that helper");
        pairs = ChallengeRescue.assign(Map.of(y, second), List.of(b), id -> id, (target, helper) -> 1);
        check(pairs.equals(Map.of(y, b)) && second.progress == 0, "replacement starts from zero");
        second.progress = 40;
        pairs = ChallengeRescue.assign(Map.of(y, second), List.of(b, a), id -> id,
                (target, helper) -> helper.equals(b) ? Double.POSITIVE_INFINITY : 4);
        check(pairs.equals(Map.of(y, a)) && second.progress == 0, "invalid helper can be replaced immediately");
    }

    private static void verifyOpenSlots() {
        UUID a = new UUID(0, 1), b = new UUID(0, 2), x = new UUID(0, 3), y = new UUID(0, 4);
        var patients = new LinkedHashMap<UUID, ChallengePerks>();
        patients.put(x, new ChallengePerks());
        patients.put(y, new ChallengePerks());
        var online = List.of(x, y, a, b);

        // X is closer to A, but Y cannot reach B. Greedily giving A to X would strand Y.
        var pairs = ChallengeRescue.assign(patients, online, id -> id,
                (target, helper) -> helper.equals(a) ? 1 : target.equals(x) ? 4 : Double.POSITIVE_INFINITY);
        check(pairs.equals(Map.of(x, b, y, a)), "maximize simultaneous rescues with asymmetric access");
        check(patients.get(x).helper.equals(b) && patients.get(y).helper.equals(a), "remember both helpers");

        patients.values().forEach(ChallengePerks::resetHelp);
        pairs = ChallengeRescue.assign(patients, online, id -> id, (target, helper) ->
                target.equals(x) ? (helper.equals(a) ? 0.25 : 1) : (helper.equals(a) ? 1 : 4));
        check(pairs.equals(Map.of(x, b, y, a)), "two rescues use the shorter total distance");

        patients.values().forEach(ChallengePerks::resetHelp);
        pairs = ChallengeRescue.assign(patients, online, id -> id, (target, helper) ->
                target.equals(x) ? (helper.equals(a) ? 0.25 : 1.44) : (helper.equals(a) ? 1.44 : 3.24));
        check(pairs.equals(Map.of(x, a, y, b)), "sum distances, not squares: 0.5 + 1.8 beats 1.2 + 1.2");

        patients.values().forEach(ChallengePerks::resetHelp);
        pairs = ChallengeRescue.assign(patients, List.of(a), id -> id, (target, helper) -> target.equals(x) ? 4 : 1);
        check(pairs.equals(Map.of(y, a)), "single free helper goes to the nearest eligible patient");
    }
}
