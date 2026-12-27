package com.sandrone.cs2fairplay;

import io.netty.buffer.Unpooled;

public final class PveHuntHookRegression {
    private static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }

    public static void main(String[] args) {
        // 1. PveGunModifier clamping & empty check
        check(PveGunModifier.NONE.isEmpty(), "NONE must be empty");
        var clamped = new PveGunModifier(999, -5, 250, 400, true);
        check(clamped.damageBonusPct() == 300, "damage clamp 300");
        check(clamped.pierceBonusPct() == 0, "pierce clamp 0");
        check(clamped.rateBonusPct() == 100, "rate clamp 100");
        check(clamped.reloadBonusPct() == 150, "reload clamp 150");
        check(clamped.noAmmoConsume(), "noAmmoConsume preserved");
        check(!clamped.isEmpty(), "non-empty modifier");

        // 2. ChallengeGunRules linear scaling & RPM cap & V2 wire round-trip
        var huntRules = ChallengeGunRules.fromModifier(new PveGunModifier(150, 20, 45, 80, true));
        check(Math.abs(huntRules.damage(10f) - 25f) < 1e-4f, "Lv10 ATK +150% -> 250% damage");
        check(Math.abs(huntRules.armorIgnore(0.5f) - 0.7f) < 1e-4f, "pierce +20%");
        check(huntRules.rpm(600) == 870, "RPM +45% on 600 -> 870");
        check(huntRules.rpm(1400) == 1600, "RPM cap enforced at 1600");
        check(huntRules.interval(10L) == 38L, "MIN_INTERVAL 38ms enforced");
        check(huntRules.rateLimit(1200) == 1600, "rateLimit unlocked to 1600");
        check(huntRules.reloadClock(1000L) == 1800L, "reloadClock +80%");
        check(Math.abs(huntRules.reloadScale() - 1.8f) < 1e-4f, "reloadScale 1.8");
        check(huntRules.noAmmoConsume(), "noAmmoConsume active");
        check(huntRules.hasExtended(), "hasExtended true");

        var buf = Unpooled.buffer();
        huntRules.writeV2(buf);
        var decoded = ChallengeGunRules.readV2(buf);
        check(decoded.equals(huntRules), "V2 wire round-trip failed: " + decoded);

        // 3. Backward-compatible 4-arg ChallengeGunRules matches original math
        var legacy = new ChallengeGunRules(3, 2, 3, 2);
        check(!legacy.hasExtended(), "legacy 4-arg hasExtended must be false");
        check(!legacy.noAmmoConsume(), "legacy noAmmoConsume must be false");
        check(legacy.damageBonus() == ChallengePerks.Perk.DAMAGE.value(3) + 8, "legacy fire synergy preserved");
        check(legacy.rateBonus() == ChallengePerks.Perk.RPM.value(3), "legacy rpm bonus preserved");

        // 4. SpectatorRules.hunt
        var standing = SpectatorRules.hunt(true, false, false);
        var downed = SpectatorRules.hunt(true, true, false);
        var watching = SpectatorRules.hunt(true, false, true);
        var outside = SpectatorRules.hunt(false, false, true);
        check(standing.arena() == SpectatorRules.Arena.HUNT && standing.standing(), "hunt standing");
        check(downed.down() && !downed.watching(), "hunt downed cannot watch");
        check(watching.watching() && watching.follows(standing), "hunt spectator follows standing teammate");
        check(!outside.member(), "non-member is NONE");

        // 5. RoundBloodDecals.Bucket.HUNT
        check(RoundBloodDecals.Bucket.HUNT.pve(), "HUNT bucket is pve");
        check(RoundBloodDecals.Bucket.HUNT.timed(), "HUNT bucket is timed");
        check(RoundBloodDecals.classify(false, false, 0, false, false, false, false, true)
                == RoundBloodDecals.Bucket.HUNT, "classify hunt member");
        check(RoundBloodDecals.classify(false, false, 0, false, false, false, false)
                == null, "7-arg overload preserved");

        System.out.println("PveHuntHookRegression PASSED");
    }
}
