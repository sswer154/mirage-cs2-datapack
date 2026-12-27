package com.sandrone.cs2fairplay;

import io.netty.buffer.Unpooled;

public final class PveHuntHookRegression {
    private static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }

    public static void main(String[] args) {
        // 1. PveGunModifier clamping & empty check (both 5-arg legacy and 6-arg)
        check(PveGunModifier.NONE.isEmpty(), "NONE must be empty");
        var clamped = new PveGunModifier(999, -5, 250, 400, true);
        check(clamped.damageBonusPct() == 300, "damage clamp 300");
        check(clamped.pierceBonusPct() == 0, "pierce clamp 0");
        check(clamped.rateBonusPct() == 100, "rate clamp 100");
        check(clamped.reloadBonusPct() == 150, "reload clamp 150");
        check(clamped.noAmmoConsume(), "noAmmoConsume preserved");
        check(clamped.reloadMoveBonusPct() == 0, "legacy 5-arg reloadMoveBonusPct is 0");
        check(!clamped.isEmpty(), "non-empty modifier");

        var moveOnly = new PveGunModifier(0, 0, 0, 0, false, 180);
        check(moveOnly.reloadMoveBonusPct() == 100, "reloadMoveBonusPct clamp 100");
        check(!moveOnly.isEmpty(), "reloadMove-only modifier must not be empty");

        // 2. ChallengeGunRules linear scaling, reload move speed, RPM cap & V2/V3 wire round-trip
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
        check(Math.abs(huntRules.reloadMoveMultiplier(-0.25f) - (-0.25f)) < 1e-4f, "no move bonus keeps original");

        var buf = Unpooled.buffer();
        huntRules.writeV2(buf);
        var decoded = ChallengeGunRules.readV2(buf);
        check(decoded.equals(huntRules), "V2 wire round-trip failed: " + decoded);

        var moveRules = ChallengeGunRules.fromModifier(new PveGunModifier(60, 0, 12, 24, false, 30));
        check(moveRules.reloadMoveBonusPct() == 30, "reloadMoveBonusPct 30");
        check(Math.abs(moveRules.reloadMoveMultiplier(-0.25f) - 0.30f) < 1e-4f, "negative reload speed cancelled to +0.30");
        check(Math.abs(moveRules.reloadMoveMultiplier(0f) - 0.30f) < 1e-4f, "zero reload speed -> +0.30");
        check(Math.abs(moveRules.reloadMoveMultiplier(0.10f) - 0.40f) < 1e-4f, "positive reload speed stacks");
        buf.clear();
        moveRules.writeV3(buf);
        var decodedV3 = ChallengeGunRules.readV3(buf);
        check(decodedV3.equals(moveRules) && !buf.isReadable(), "V3 wire round-trip failed: " + decodedV3);

        // 3. HuntMagCapacity scaling (+50% Lv.1, +100% Lv.2) & exclusions
        check(HuntMagCapacity.scale(30, 0, "tacz:ak47") == 30, "Lv0 mag unchanged");
        check(HuntMagCapacity.scale(30, 50, "tacz:ak47") == 45, "AK47 Lv1 +50% -> 45");
        check(HuntMagCapacity.scale(30, 100, "tacz:ak47") == 60, "AK47 Lv2 +100% -> 60");
        check(HuntMagCapacity.scale(5, 50, "tacz:ai_awp") == 8, "AWM Lv1 +50% -> 8");
        check(HuntMagCapacity.scale(5, 100, "tacz:ai_awp") == 10, "AWM Lv2 +100% -> 10");
        check(HuntMagCapacity.scale(75, 100, "tacz:m249") == 150, "M249 Lv2 +100% -> 150");
        check(HuntMagCapacity.scale(1, 100, "tacz:rpg7") == 1, "rpg7 excluded");
        check(HuntMagCapacity.scale(1, 100, "tacz:m320") == 1, "m320 excluded");
        check(HuntMagCapacity.scale(6, 100, "tacz:m320") == 6, "m320 id excluded regardless of capacity");
        check(HuntMagCapacity.scale(2, 100, "tacz:db_short") == 2, "db_short excluded");
        check(HuntMagCapacity.scale(2, 100, "tacz:db_long") == 2, "db_long excluded");
        check(HuntMagCapacity.scale(4, 100, "tacz:db_long") == 4, "db_long id excluded");
        check(HuntMagCapacity.scale(2, 100, "tacz:custom_two") == 2, "base <= 2 excluded");

        // 4. Backward-compatible 4-arg ChallengeGunRules matches original math
        var legacy = new ChallengeGunRules(3, 2, 3, 2);
        check(!legacy.hasExtended(), "legacy 4-arg hasExtended must be false");
        check(!legacy.noAmmoConsume(), "legacy noAmmoConsume must be false");
        check(legacy.damageBonus() == ChallengePerks.Perk.DAMAGE.value(3) + 8, "legacy fire synergy preserved");
        check(legacy.rateBonus() == ChallengePerks.Perk.RPM.value(3), "legacy rpm bonus preserved");

        // 5. SpectatorRules.hunt
        var standing = SpectatorRules.hunt(true, false, false);
        var downed = SpectatorRules.hunt(true, true, false);
        var watching = SpectatorRules.hunt(true, false, true);
        var outside = SpectatorRules.hunt(false, false, true);
        check(standing.arena() == SpectatorRules.Arena.HUNT && standing.standing(), "hunt standing");
        check(downed.down() && !downed.watching(), "hunt downed cannot watch");
        check(watching.watching() && watching.follows(standing), "hunt spectator follows standing teammate");
        check(!outside.member(), "non-member is NONE");

        // 6. RoundBloodDecals.Bucket.HUNT
        check(RoundBloodDecals.Bucket.HUNT.pve(), "HUNT bucket is pve");
        check(RoundBloodDecals.Bucket.HUNT.timed(), "HUNT bucket is timed");
        check(RoundBloodDecals.classify(false, false, 0, false, false, false, false, true)
                == RoundBloodDecals.Bucket.HUNT, "classify hunt member");
        check(RoundBloodDecals.classify(false, false, 0, false, false, false, false)
                == null, "7-arg overload preserved");

        System.out.println("PveHuntHookRegression PASSED");
    }
}
