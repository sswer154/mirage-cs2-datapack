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

        // 1. Official 2.1.0 radar accepted in both normal & strict modes with 0 unapproved.
        var radar210 = new ModAdmission.Entry("nearbyradar", "2.1.0",
                "ce54e74c289f67a4e40fd071137293ea462114cccf1d7ef5a2bfbea61f6dfca6");
        check(ModAdmission.isOfficialTeamRadar(radar210), "2.1.0 is official radar");
        var d210 = ModAdmission.decision(strict, new ModAdmission.Manifest("reported", List.of(fpEntry, radar210)));
        check("accepted".equals(d210.code()) && d210.unapproved() == 0, "2.1.0 accepted strictly: " + d210);

        // 2. Previous official 2.0.1 radar also accepted during transition.
        var radar201 = new ModAdmission.Entry("nearbyradar", "2.0.1",
                "26319f6c6a0d0467d7083c1fbb8e00bc4cc16bf88c2ca76b82b32b3c0a807ef8");
        check(ModAdmission.isOfficialTeamRadar(radar201), "2.0.1 is official radar");
        var d201 = ModAdmission.decision(strict, new ModAdmission.Manifest("reported", List.of(fpEntry, radar201)));
        check("accepted".equals(d201.code()) && d201.unapproved() == 0, "2.0.1 accepted strictly: " + d201);

        // 3. Official 2.1.1 radar accepted in both normal & strict modes with 0 unapproved.
        var radar211 = new ModAdmission.Entry("nearbyradar", "2.1.1",
                "4453bdb8585222dd1ea0b805b44440e1afdd76a9790e8cd89087d98415530d6e");
        check(ModAdmission.isOfficialTeamRadar(radar211), "2.1.1 is official radar");
        var d211 = ModAdmission.decision(strict, new ModAdmission.Manifest("reported", List.of(fpEntry, radar211)));
        check("accepted".equals(d211.code()) && d211.unapproved() == 0, "2.1.1 accepted strictly: " + d211);

        var radar212 = new ModAdmission.Entry("nearbyradar", "2.1.2",
                "b17ee4320fd071b8844e04a1f610e36c8764b2709555bde307167e43c7c56455");
        check(ModAdmission.isOfficialTeamRadar(radar212), "2.1.2 is official radar");
        var d212 = ModAdmission.decision(strict, new ModAdmission.Manifest("reported", List.of(fpEntry, radar212)));
        check("accepted".equals(d212.code()) && d212.unapproved() == 0, "2.1.2 accepted strictly: " + d212);

        // 4. Forged/tampered nearbyradar 2.1.0 and 2.1.1 with wrong SHA-256 must be denied!
        var forged = new ModAdmission.Entry("nearbyradar", "2.1.0", "f".repeat(64));
        check(!ModAdmission.isOfficialTeamRadar(forged), "forged 2.1.0 rejected");
        var dForged = ModAdmission.decision(normal, new ModAdmission.Manifest("reported", List.of(fpEntry, forged)));
        check("denied".equals(dForged.code()) && forged.equals(dForged.entry()), "forged radar denied: " + dForged);
        var forged211 = new ModAdmission.Entry("nearbyradar", "2.1.1", "e".repeat(64));
        check(!ModAdmission.isOfficialTeamRadar(forged211), "forged 2.1.1 rejected");
        var dForged211 = ModAdmission.decision(normal, new ModAdmission.Manifest("reported", List.of(fpEntry, forged211)));
        check("denied".equals(dForged211.code()) && forged211.equals(dForged211.entry()), "forged 2.1.1 denied: " + dForged211);
        var forged212 = new ModAdmission.Entry("nearbyradar", "2.1.2", "e".repeat(64));
        check(!ModAdmission.isOfficialTeamRadar(forged212), "forged 2.1.2 rejected");
        var dForged212 = ModAdmission.decision(normal, new ModAdmission.Manifest("reported", List.of(fpEntry, forged212)));
        check("denied".equals(dForged212.code()) && forged212.equals(dForged212.entry()), "forged 2.1.2 denied: " + dForged212);

        // 5. Third-party minimaps still denied.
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

        System.out.println("ModAdmissionRegression passed (official 2.0.1/2.1.0/2.1.1/2.1.2 accepted, forged/3rd-party denied, NextMatchBypass ok)");
    }
}
