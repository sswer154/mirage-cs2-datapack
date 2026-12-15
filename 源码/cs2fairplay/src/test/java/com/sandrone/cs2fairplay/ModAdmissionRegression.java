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

        // 3. Forged/tampered nearbyradar 2.1.0 with wrong SHA-256 must be denied!
        var forged = new ModAdmission.Entry("nearbyradar", "2.1.0", "f".repeat(64));
        check(!ModAdmission.isOfficialTeamRadar(forged), "forged 2.1.0 rejected");
        var dForged = ModAdmission.decision(normal, new ModAdmission.Manifest("reported", List.of(fpEntry, forged)));
        check("denied".equals(dForged.code()) && forged.equals(dForged.entry()), "forged radar denied: " + dForged);

        // 4. Third-party minimaps still denied.
        var xaero = new ModAdmission.Entry("xaerominimap", "24.0.0", "b".repeat(64));
        var dXaero = ModAdmission.decision(normal, new ModAdmission.Manifest("reported", List.of(fpEntry, xaero)));
        check("denied".equals(dXaero.code()), "xaerominimap denied");

        System.out.println("ModAdmissionRegression passed (official 2.1.0 & 2.0.1 accepted, forged/3rd-party denied)");
    }
}
