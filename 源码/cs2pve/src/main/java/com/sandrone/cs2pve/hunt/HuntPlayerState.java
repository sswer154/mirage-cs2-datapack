package com.sandrone.cs2pve.hunt;

import java.util.UUID;

/** Per-player Hunt runtime progression with checkpoint snapshot/restore support. */
public final class HuntPlayerState {
    public record Snapshot(int coins, int attackLv, int healthLv, int handlingLv, int logisticsLv,
                           int frenzyCharge, HuntFrenzySpec spec) {}

    public final UUID uuid;
    public String name;
    public int coins;
    public int attackLv;
    public int healthLv;
    public int handlingLv;
    public int logisticsLv;
    public int frenzyCharge;
    public int frenzyActiveTicks;
    public HuntFrenzySpec spec;
    public boolean downed;
    public int downRemainingTicks;
    public boolean eliminated;
    public int lastShopSlot = -1;

    public HuntPlayerState(UUID uuid, String name, int startCoins, HuntFrenzySpec spec) {
        this.uuid = uuid;
        this.name = name;
        this.coins = Math.max(0, startCoins);
        this.spec = spec == null ? HuntFrenzySpec.FIREPOWER : spec;
    }

    public int upgradeLevel(HuntUpgrades.Track track) {
        return switch (track) {
            case ATTACK -> attackLv;
            case HEALTH -> healthLv;
            case HANDLING -> handlingLv;
            case LOGISTICS -> logisticsLv;
        };
    }

    public void setUpgradeLevel(HuntUpgrades.Track track, int lv) {
        int clamped = Math.clamp(lv, 0, track.maxLevel);
        switch (track) {
            case ATTACK -> attackLv = clamped;
            case HEALTH -> healthLv = clamped;
            case HANDLING -> handlingLv = clamped;
            case LOGISTICS -> logisticsLv = clamped;
        }
    }

    public void addFrenzyCharge(int amount) {
        if (frenzyActiveTicks > 0 || amount <= 0) return;
        frenzyCharge = Math.min(HuntFrenzySpec.CHARGE_MAX, frenzyCharge + amount);
    }

    public boolean canActivateFrenzy() {
        return !downed && !eliminated && frenzyActiveTicks <= 0 && frenzyCharge >= HuntFrenzySpec.CHARGE_MAX;
    }

    public boolean activateFrenzy() {
        if (!canActivateFrenzy()) return false;
        frenzyCharge = 0;
        frenzyActiveTicks = spec.durationTicks;
        return true;
    }

    public int effectiveDamageBonusPct() {
        return HuntUpgrades.attackBonusPct(attackLv) + (frenzyActiveTicks > 0 ? spec.extraDamagePct : 0);
    }

    public int effectiveRateBonusPct() {
        return HuntUpgrades.rateBonusPct(handlingLv) + (frenzyActiveTicks > 0 ? spec.extraRatePct : 0);
    }

    public int effectiveReloadBonusPct() {
        return HuntUpgrades.reloadBonusPct(handlingLv) + (frenzyActiveTicks > 0 ? spec.extraReloadPct : 0);
    }

    public boolean effectiveNoAmmoConsume() {
        return frenzyActiveTicks > 0 && spec.noAmmoConsume;
    }

    public Snapshot snapshot() {
        return new Snapshot(coins, attackLv, healthLv, handlingLv, logisticsLv, frenzyCharge, spec);
    }

    public void restore(Snapshot s) {
        if (s == null) return;
        this.coins = s.coins;
        this.attackLv = s.attackLv;
        this.healthLv = s.healthLv;
        this.handlingLv = s.handlingLv;
        this.logisticsLv = s.logisticsLv;
        this.frenzyCharge = s.frenzyCharge;
        this.frenzyActiveTicks = 0;
        this.spec = s.spec;
        this.downed = false;
        this.downRemainingTicks = 0;
        this.eliminated = false;
    }
}
