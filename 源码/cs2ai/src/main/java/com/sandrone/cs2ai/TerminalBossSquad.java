package com.sandrone.cs2ai;

import java.util.List;
import java.util.UUID;
import java.util.function.IntUnaryOperator;
import net.minecraft.world.phys.Vec3;

/**
 * Shared squad coordination state for Terminal squad bosses (Reshala, Sanitar, Glukhar)
 * and the Z08 5-boss random encounter pool. Pure Java with no world access for offline tests.
 */
final class TerminalBossSquad {
    enum Kind { RESHALA, SANITAR, GLUHAR }

    enum Encounter { KILLA, TAGILLA, DUO, RESHALA, SANITAR, GLUHAR }

    static final List<Encounter> Z08_POOL = List.of(
            Encounter.KILLA, Encounter.TAGILLA, Encounter.RESHALA, Encounter.SANITAR, Encounter.GLUHAR);

    static final int SANITAR_STIM_COOLDOWN_TICKS = 200;
    static final int SANITAR_HEAL_REQUEST_TTL = 100;
    static final int GLUHAR_ASSAULT_WINDOW_TICKS = 200;
    static final int SHARED_THREAT_TTL = 160;
    static final int RESHALA_GRENADE_STAGGER_TICKS = 70;

    private final Kind kind;
    private final UUID bossId;
    private final int initialGuards;
    private boolean bossAlive = true;
    private Vec3 bossPos;
    private double bossHealthRatio = 1.0;
    private boolean bossUnderFire;
    private int aliveGuards;

    private UUID sharedThreatId;
    private Vec3 sharedThreatPos;
    private int sharedThreatAt = Integer.MIN_VALUE / 2;

    private int nextStimAt = Integer.MIN_VALUE / 2;
    private UUID healRequester;
    private Vec3 healRequesterPos;
    private int healRequestedAt = Integer.MIN_VALUE / 2;

    private int nextSquadGrenadeAt = Integer.MIN_VALUE / 2;
    private int assaultCommandUntil = Integer.MIN_VALUE / 2;

    TerminalBossSquad(Kind kind, UUID bossId, Vec3 initialBossPos, int initialGuards) {
        this.kind = kind;
        this.bossId = bossId;
        this.bossPos = initialBossPos;
        this.initialGuards = Math.max(0, initialGuards);
        this.aliveGuards = this.initialGuards;
    }

    static Encounter rollZ08(IntUnaryOperator nextInt) {
        return Z08_POOL.get(Math.floorMod(nextInt.applyAsInt(Z08_POOL.size()), Z08_POOL.size()));
    }

    Kind kind() { return kind; }
    UUID bossId() { return bossId; }
    boolean bossAlive() { return bossAlive; }
    Vec3 bossPos() { return bossPos; }
    int initialGuards() { return initialGuards; }
    int aliveGuards() { return aliveGuards; }

    void updateBoss(boolean alive, Vec3 pos, double healthRatio, boolean underFire, int now) {
        this.bossAlive = alive;
        if (pos != null) this.bossPos = pos;
        this.bossHealthRatio = Math.clamp(healthRatio, 0.0, 1.0);
        this.bossUnderFire = alive && underFire;
    }

    void onBossDeath() {
        bossAlive = false;
        bossHealthRatio = 0.0;
        bossUnderFire = false;
        healRequester = null;
        healRequesterPos = null;
    }

    void setAliveGuards(int count) {
        this.aliveGuards = Math.max(0, count);
    }

    void reportThreat(UUID threatId, Vec3 pos, int now) {
        if (threatId == null || pos == null) return;
        this.sharedThreatId = threatId;
        this.sharedThreatPos = pos;
        this.sharedThreatAt = now;
    }

    UUID sharedThreatId(int now) {
        return sharedThreatId != null && now >= sharedThreatAt && now - sharedThreatAt <= SHARED_THREAT_TTL
                ? sharedThreatId : null;
    }

    Vec3 sharedThreatPos(int now) {
        return sharedThreatId(now) != null ? sharedThreatPos : null;
    }

    boolean canUseStim(int now) {
        return now >= nextStimAt;
    }

    boolean tryClaimStim(int now) {
        if (!canUseStim(now)) return false;
        nextStimAt = now + SANITAR_STIM_COOLDOWN_TICKS;
        return true;
    }

    void requestHeal(UUID guardId, Vec3 pos, int now) {
        if (guardId == null || pos == null || !bossAlive) return;
        this.healRequester = guardId;
        this.healRequesterPos = pos;
        this.healRequestedAt = now;
    }

    UUID healRequester(int now) {
        if (!bossAlive || healRequester == null) return null;
        return now >= healRequestedAt && now - healRequestedAt <= SANITAR_HEAL_REQUEST_TTL ? healRequester : null;
    }

    Vec3 healRequesterPos(int now) {
        return healRequester(now) != null ? healRequesterPos : null;
    }

    void clearHealRequest(UUID guardId) {
        if (guardId == null || guardId.equals(healRequester)) {
            healRequester = null;
            healRequesterPos = null;
            healRequestedAt = Integer.MIN_VALUE / 2;
        }
    }

    boolean tryClaimSquadGrenade(int now, int cooldown) {
        if (now < nextSquadGrenadeAt) return false;
        nextSquadGrenadeAt = now + Math.max(0, cooldown);
        return true;
    }

    boolean onScoutContact(int now) {
        boolean newlyAuthorized = !assaultAuthorized(now);
        assaultCommandUntil = now + GLUHAR_ASSAULT_WINDOW_TICKS;
        return newlyAuthorized;
    }

    boolean assaultAuthorized(int now) {
        return !bossAlive || now < assaultCommandUntil;
    }

    boolean bossShouldAssault(double nearestEnemyDist) {
        return !bossAlive || nearestEnemyDist <= TerminalBossAi.GLUHAR_BOSS_WANT_KILL_DIST
                || (initialGuards > 0 && aliveGuards * 2 <= initialGuards);
    }

    TerminalBossAi.SquadSnapshot snapshot(int now) {
        UUID req = healRequester(now);
        UUID threat = sharedThreatId(now);
        return new TerminalBossAi.SquadSnapshot(
                bossAlive, bossPos, bossHealthRatio, bossUnderFire,
                aliveGuards, initialGuards, assaultAuthorized(now), canUseStim(now),
                req, req != null ? healRequesterPos : null,
                threat, threat != null ? sharedThreatPos : null);
    }
}
