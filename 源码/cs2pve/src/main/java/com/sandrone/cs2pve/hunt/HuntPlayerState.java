package com.sandrone.cs2pve.hunt;

import java.util.UUID;

/** Per-player Hunt runtime progression with checkpoint snapshot/restore support. */
public final class HuntPlayerState {
    public record Snapshot(int coins, int attackLv, int healthLv, int handlingLv, int logisticsLv,
                           int frenzyCharge, HuntFrenzySpec spec, String tradeGun, int tradeCredit,
                           String sidearmGun, int sidearmCredit) {
        public Snapshot(int coins, int attackLv, int healthLv, int handlingLv, int logisticsLv,
                        int frenzyCharge, HuntFrenzySpec spec, String tradeGun, int tradeCredit) {
            this(coins, attackLv, healthLv, handlingLv, logisticsLv, frenzyCharge, spec,
                    tradeGun, tradeCredit, "", 0);
        }
    }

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
    public int reviveProgressTicks;
    public UUID activeRescuer;
    public boolean eliminated;
    public String tradeGun = "";
    public int tradeCredit;
    public String sidearmGun = "";
    public int sidearmCredit;
    public String heavyGun = "";
    public int heavyTicks;
    private int nextEmergencyTick;

    /** Automatic pistol resupply can fill five 60-round stacks, plus one per logistics level.
     * Purchased rounds are never confiscated or counted as free space. */
    int freePistolRounds(int offer, int stored) {
        int limit = 300 + Math.clamp(logisticsLv, 0, HuntUpgrades.Track.LOGISTICS.maxLevel) * 60;
        return Math.clamp(limit - Math.max(0, stored), 0, Math.max(0, offer));
    }

    boolean emergencyDue(int now) {
        return !downed && !eliminated && now >= nextEmergencyTick;
    }

    void emergencyReceived(int now) {
        nextEmergencyTick = now + 20 * 20;
    }

    public HuntPlayerState(UUID uuid, String name, int startCoins, HuntFrenzySpec spec) {
        this.uuid = uuid;
        this.name = name;
        this.coins = Math.max(0, startCoins);
        this.spec = spec == null ? HuntFrenzySpec.FIREPOWER : spec;
    }

    boolean standing() { return !downed && !eliminated; }

    void revive() {
        downed = false;
        downRemainingTicks = 0;
        reviveProgressTicks = 0;
        activeRescuer = null;
        eliminated = false;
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

    public int effectiveReloadMoveBonusPct() {
        return HuntUpgrades.reloadMoveBonusPct(logisticsLv);
    }

    public boolean effectiveNoAmmoConsume() {
        return frenzyActiveTicks > 0 && spec.noAmmoConsume && heavyTicks <= 0;
    }

    public Snapshot snapshot() {
        return new Snapshot(coins, attackLv, healthLv, handlingLv, logisticsLv,
                frenzyCharge, spec, tradeGun, tradeCredit, sidearmGun, sidearmCredit);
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
        this.tradeGun = s.tradeGun;
        this.tradeCredit = s.tradeCredit;
        this.sidearmGun = s.sidearmGun == null ? "" : s.sidearmGun;
        this.sidearmCredit = s.sidearmCredit;
        this.heavyGun = "";
        this.heavyTicks = 0;
        revive();
    }
}
