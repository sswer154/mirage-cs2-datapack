package com.sandrone.cs2fairplay;

import com.sandrone.cs2fairplay.ChallengePerks.Perk;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;

/** Challenge levels and optional external PvE linear percentages synced together per entity. */
public record ChallengeGunRules(int damage, int piercing, int rate, int reload,
                                int extDamagePct, int extPiercePct, int extRatePct,
                                int extReloadPct, boolean noAmmoConsume, int extReloadMovePct) {
    static final ChallengeGunRules NONE = new ChallengeGunRules(0, 0, 0, 0);
    private static final int MAX_RPM = 1600;
    // TaCZ uses integral milliseconds. A truncated 37 ms interval would exceed the cap.
    private static final int MIN_INTERVAL = Math.ceilDiv(60000, MAX_RPM);

    public ChallengeGunRules(int damage, int piercing, int rate, int reload) {
        this(damage, piercing, rate, reload, 0, 0, 0, 0, false, 0);
    }

    public ChallengeGunRules(int damage, int piercing, int rate, int reload,
                             int extDamagePct, int extPiercePct, int extRatePct,
                             int extReloadPct, boolean noAmmoConsume) {
        this(damage, piercing, rate, reload, extDamagePct, extPiercePct, extRatePct,
                extReloadPct, noAmmoConsume, 0);
    }

    public ChallengeGunRules {
        damage = valid(damage);
        piercing = valid(piercing);
        rate = valid(rate);
        reload = valid(reload);
        extDamagePct = Math.clamp(extDamagePct, 0, 300);
        extPiercePct = Math.clamp(extPiercePct, 0, 100);
        extRatePct = Math.clamp(extRatePct, 0, 100);
        extReloadPct = Math.clamp(extReloadPct, 0, 150);
        extReloadMovePct = Math.clamp(extReloadMovePct, 0, 100);
    }

    public static ChallengeGunRules fromModifier(PveGunModifier modifier) {
        if (modifier == null || modifier.isEmpty()) return NONE;
        return new ChallengeGunRules(0, 0, 0, 0,
                modifier.damageBonusPct(), modifier.pierceBonusPct(),
                modifier.rateBonusPct(), modifier.reloadBonusPct(),
                modifier.noAmmoConsume(), modifier.reloadMoveBonusPct());
    }

    private static int valid(int value) {
        return value >= 0 && value <= 3 ? value : 0;
    }

    boolean hasExtended() {
        return extDamagePct != 0 || extPiercePct != 0 || extRatePct != 0
                || extReloadPct != 0 || noAmmoConsume || extReloadMovePct != 0;
    }

    byte pack() {
        return (byte) (damage | piercing << 2 | rate << 4 | reload << 6);
    }

    static ChallengeGunRules unpack(byte packed) {
        return new ChallengeGunRules(packed & 3, packed >> 2 & 3, packed >> 4 & 3, packed >> 6 & 3);
    }

    void writeV2(ByteBuf buffer) {
        buffer.writeByte(pack());
        ByteBufCodecs.VAR_INT.encode(buffer, extDamagePct);
        ByteBufCodecs.VAR_INT.encode(buffer, extPiercePct);
        ByteBufCodecs.VAR_INT.encode(buffer, extRatePct);
        ByteBufCodecs.VAR_INT.encode(buffer, extReloadPct);
        buffer.writeBoolean(noAmmoConsume);
    }

    static ChallengeGunRules readV2(ByteBuf buffer) {
        byte packed = buffer.readByte();
        int ed = ByteBufCodecs.VAR_INT.decode(buffer);
        int ep = ByteBufCodecs.VAR_INT.decode(buffer);
        int er = ByteBufCodecs.VAR_INT.decode(buffer);
        int erl = ByteBufCodecs.VAR_INT.decode(buffer);
        boolean free = buffer.readBoolean();
        return new ChallengeGunRules(packed & 3, packed >> 2 & 3, packed >> 4 & 3, packed >> 6 & 3,
                ed, ep, er, erl, free, 0);
    }

    void writeV3(ByteBuf buffer) {
        writeV2(buffer);
        ByteBufCodecs.VAR_INT.encode(buffer, extReloadMovePct);
    }

    static ChallengeGunRules readV3(ByteBuf buffer) {
        ChallengeGunRules base = readV2(buffer);
        int move = ByteBufCodecs.VAR_INT.decode(buffer);
        return new ChallengeGunRules(base.damage, base.piercing, base.rate, base.reload,
                base.extDamagePct, base.extPiercePct, base.extRatePct,
                base.extReloadPct, base.noAmmoConsume, move);
    }

    // Recompute from the four synchronized levels on both sides. A missing individual
    // card can still receive its synergy bonus (e.g. two other cards at level 3).
    int fireTier() {
        int pieces = (damage > 0 ? 1 : 0) + (piercing > 0 ? 1 : 0)
                + (rate > 0 ? 1 : 0) + (reload > 0 ? 1 : 0);
        return ChallengeStyle.FIRE.tier(pieces, damage + piercing + rate + reload);
    }

    int damageBonus() {
        return Perk.DAMAGE.value(damage) + (fireTier() >= 2 ? 8 : 0) + extDamagePct;
    }

    int pierceBonus() {
        return Perk.PIERCE.value(piercing) + (fireTier() >= 1 ? 5 : 0) + extPiercePct;
    }

    int reloadBonus() {
        return Perk.RELOAD.value(reload) + (fireTier() >= 1 ? 8 : 0) + extReloadPct;
    }

    int rateBonus() {
        return (rate == 0 ? 0 : Perk.RPM.value(rate)) + extRatePct;
    }

    public int reloadMoveBonusPct() {
        return extReloadMovePct;
    }

    public float reloadMoveMultiplier(float originalReload) {
        if (extReloadMovePct == 0) return originalReload;
        return Math.max(0f, originalReload) + extReloadMovePct / 100f;
    }

    private boolean hasRateBonus() {
        return rate != 0 || extRatePct > 0;
    }

    float damage(float base) {
        int bonus = damageBonus();
        return bonus == 0 ? base : base * (100 + bonus) / 100f;
    }

    float armorIgnore(float base) {
        int bonus = pierceBonus();
        return bonus == 0 ? base : Math.min(1f, base + bonus / 100f);
    }

    int rpm(int base) {
        if (!hasRateBonus()) return base;
        return Math.clamp((base * (100L + rateBonus()) + 50) / 100, 1, MAX_RPM);
    }

    public int rateLimit(int original) {
        return hasRateBonus() ? MAX_RPM : original;
    }

    public long interval(long original) {
        return hasRateBonus() ? Math.max(MIN_INTERVAL, original) : original;
    }

    /** Burst subshots and the next group's cooldown use distinct, non-cache clocks in TaCZ. */
    public long burstInterval(long millis) {
        return !hasRateBonus() ? millis : interval(Math.round(millis * 100.0 / (100 + rateBonus())));
    }

    public double burstSeconds(double seconds) {
        if (!hasRateBonus()) return seconds;
        // The caller immediately casts seconds * 1000 to long. Avoid losing a millisecond to FP rounding.
        return Math.nextUp(burstInterval((long) (seconds * 1000)) / 1000.0);
    }

    public long serverCooldown(long remaining, long elapsed, boolean burst) {
        if (!hasRateBonus() || remaining < 0) return remaining;
        // TaCZ subtracts its own 5 ms tolerance before returning either cooldown. Keep it once,
        // but never let it put the actual accepted cadence above the challenge ceiling.
        if (burst && remaining > 0) {
            remaining = burstInterval(remaining + elapsed + 5) - elapsed - 5;
        }
        return Math.max(Math.max(0, remaining), MIN_INTERVAL - elapsed);
    }

    /** getReloadTime() reports elapsed time, not a duration. Zero is TaCZ's idle sentinel. */
    public long reloadClock(long elapsed) {
        int bonus = reloadBonus();
        if (bonus == 0 || elapsed <= 0) return elapsed;
        return (long) (elapsed * (100 + bonus) / 100.0);
    }

    public float reloadScale() {
        return (100 + reloadBonus()) / 100f;
    }

    public float rateScale() {
        return !hasRateBonus() ? 1f : (100 + rateBonus()) / 100f;
    }

    public static boolean isReloadAnimation(String name) {
        return name != null && name.toLowerCase(java.util.Locale.ROOT).contains("reload");
    }

    public static long scaleAnimationDelta(long deltaNs, float scale) {
        if (deltaNs <= 0L || !Float.isFinite(scale) || scale <= 1.0001f) return deltaNs;
        return Math.max(1L, Math.round(deltaNs * (double) scale));
    }

    public static long extraAnimationDelta(long deltaNs, float scale) {
        return Math.max(0L, scaleAnimationDelta(deltaNs, scale) - deltaNs);
    }
}
