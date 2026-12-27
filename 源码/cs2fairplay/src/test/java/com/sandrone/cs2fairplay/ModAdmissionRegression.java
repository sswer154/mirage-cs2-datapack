package com.sandrone.cs2fairplay;

import java.util.List;
import java.util.Set;

public final class ModAdmissionRegression {
    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }

    public static void main(String[] args) {
        var fpHash = "a".repeat(64);
        var strict = new ModAdmission.Policy(true, Set.of(fpHash), Set.of());
        var normal = new ModAdmission.Policy(false, Set.of(), Set.of());
        var fpEntry = new ModAdmission.Entry("cs2fairplay", "0.7.7", fpHash);

        // A previously accepted external hash must not override the built-in radar policy.
        var legacy = new ModAdmission.Entry("nearbyradar", "2.1.2",
                "b17ee4320fd071b8844e04a1f610e36c8764b2709555bde307167e43c7c56455");
        for (var policy : List.of(normal, strict, new ModAdmission.Policy(true, Set.of(fpHash, legacy.hash()), Set.of()))) {
            var result = ModAdmission.decision(policy, new ModAdmission.Manifest("reported", List.of(fpEntry, legacy)));
            check("denied".equals(result.code()) && legacy.equals(result.entry()), "external radar denied");
        }
        var bundled = ModAdmission.decision(strict, new ModAdmission.Manifest("reported", List.of(fpEntry)));
        check("accepted".equals(bundled.code()), "bundled radar uses FairPlay admission " + bundled);

        var xaero = new ModAdmission.Entry("xaerominimap", "24.0.0", "b".repeat(64));
        var dXaero = ModAdmission.decision(normal, new ModAdmission.Manifest("reported", List.of(fpEntry, xaero)));
        check("denied".equals(dXaero.code()), "xaerominimap denied");

        // 6. NextMatchBypass state machine:
        // 6a. Armed in lobby -> pre-match bypass -> transitions to ACTIVE on start (even without prior sync)
        // -> stays bypassed during match -> auto-restores OFF after match -> next match enforced again.
        var bypass = new ModAdmission.NextMatchBypass();
        check(!bypass.bypassed(false), "initial state not bypassed");
        check(bypass.arm(false) == ModAdmission.NextMatchBypass.State.ARMED, "arm in lobby -> ARMED");
        check(bypass.bypassed(false), "armed lobby pre-match checks bypassed");
        // Aborted start (never turned active) must not consume ARMED.
        check(!bypass.sync(false), "abort before start does not restore");
        check(bypass.bypassed(false), "ARMED persists when match did not start");
        // Directly call bypassed(true) on the same tick match starts.
        check(bypass.bypassed(true), "transition to ACTIVE on match start");
        check(bypass.state() == ModAdmission.NextMatchBypass.State.ACTIVE, "state is ACTIVE");
        check(bypass.arm(true) == ModAdmission.NextMatchBypass.State.ACTIVE, "re-arm during ACTIVE stays ACTIVE");
        check(bypass.bypassed(true), "mid-match still bypassed");
        check(bypass.sync(false), "match end restores bypass");
        check(bypass.state() == ModAdmission.NextMatchBypass.State.OFF, "state reset to OFF after match");
        check(!bypass.bypassed(false), "lobby after match enforced again");
        check(!bypass.bypassed(true), "subsequent match enforced again");

        // 6b. Armed during a live match -> current match NOT bypassed -> next match bypassed -> auto-restored.
        var midBypass = new ModAdmission.NextMatchBypass();
        check(!midBypass.bypassed(true), "live match starts enforced");
        check(midBypass.arm(true) == ModAdmission.NextMatchBypass.State.ARMED, "arm mid-match -> ARMED");
        check(!midBypass.bypassed(true), "current match remains enforced");
        check(!midBypass.sync(false), "ending current match keeps ARMED for next match");
        check(midBypass.state() == ModAdmission.NextMatchBypass.State.ARMED, "still ARMED in lobby");
        check(midBypass.bypassed(false), "next match pre-match bypassed");
        check(midBypass.bypassed(true), "next match active bypassed");
        check(midBypass.sync(false), "next match end auto-restores");
        check(midBypass.state() == ModAdmission.NextMatchBypass.State.OFF, "auto-restored to OFF");
        check(!midBypass.bypassed(false), "normal checks resume");

        // 6c. Cancel works in both ARMED and ACTIVE states.
        check(bypass.arm(false) == ModAdmission.NextMatchBypass.State.ARMED, "re-arm ARMED for cancel");
        check(bypass.cancel(false) == ModAdmission.NextMatchBypass.State.ARMED, "cancel returns ARMED");
        check(!bypass.bypassed(false), "cancelled ARMED not bypassed");
        check(bypass.cancel(false) == ModAdmission.NextMatchBypass.State.OFF, "cancel when OFF returns OFF");
        bypass.arm(false);
        check(bypass.bypassed(true), "activate for cancel test");
        check(bypass.cancel(true) == ModAdmission.NextMatchBypass.State.ACTIVE, "cancel returns ACTIVE");
        check(bypass.state() == ModAdmission.NextMatchBypass.State.OFF, "cancelled ACTIVE -> OFF");
        check(!bypass.bypassed(true), "cancelled ACTIVE stops bypassing immediately");

        System.out.println("ModAdmissionRegression passed (built-in accepted, external radar denied, NextMatchBypass ok)");
    }
}
