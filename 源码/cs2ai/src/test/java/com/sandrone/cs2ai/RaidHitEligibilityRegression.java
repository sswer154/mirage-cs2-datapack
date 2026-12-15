package com.sandrone.cs2ai;

import java.util.List;

final class RaidHitEligibilityRegression {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    static void verify() {
        var member = new RaidHitEligibility(true, true, true, false, false);
        // A player outside the zone can affect an already spawned unit without becoming an AI target.
        for (var tags : List.of(List.of("cs2_icebreaker"), List.of("cs2_icebreaker", "cs2_zone.deck"))) {
            check(!RaidCombat.inZone(tags, "hold"), "awareness must still require the matching zone");
            check(member.allowed(), "standing member before zone activation");
        }
        check(!new RaidHitEligibility(false, true, true, false, false).allowed(),
                "a zone tag cannot substitute for a standing member of this raid");
        check(!new RaidHitEligibility(true, false, true, false, false).allowed(), "other dimension");
        check(!new RaidHitEligibility(true, true, false, false, false).allowed(), "disconnected or removed");
        check(!new RaidHitEligibility(true, true, true, true, false).allowed(), "creative");
        check(!new RaidHitEligibility(true, true, true, false, true).allowed(), "squad reconnect pause");
    }
}
