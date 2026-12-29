package com.sandrone.cs2ai;

import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

/**
 * Pure tactical decision engine for Terminal bosses Killa and Tagilla,
 * modeled after SPT 5.0 BossKillaLayer / BossTagillaMainLayer / BossTagillaHelpsKillaLayer
 * and BotMeleeAssaultData. No live entity or world access so regressions run offline.
 */
final class TerminalBossAi {
    static final double Y_DELTA_ENEMY = 5.0;
    static final double ENEMY_RADIUS = 45.0;
    static final double ONE_IS_CLOSE = 30.0;
    static final int ENEMIES_TO_DEFEND = 3;

    static final double CLOSE_DIST = 8.0;
    static final double MID_DIST = 22.0;
    static final double FAR_DIST = 41.0;

    static final int SEARCH_TICKS = 800;
    static final int HOLD_DELAY_TICKS = 100;
    static final int AFTER_GRENADE_SUPPRESS_TICKS = 40;
    static final int CONTUSION_TICKS = 100;
    static final int KILLA_RELOAD_THRESHOLD = 15;

    static final double TAGILLA_MELEE_CHANCE = 0.75;
    static final int TAGILLA_MELEE_MAX_ENEMIES = 2;
    static final double TAGILLA_MELEE_REACH_SQR = 2.6 * 2.6;
    static final double TAGILLA_MELEE_ABORT_DIST = 18.0;
    static final double TAGILLA_MELEE_ABORT_DY = 3.5;
    static final int TAGILLA_MELEE_TIMEOUT_TICKS = 160;
    static final int TAGILLA_MELEE_SWING_COOLDOWN = 18;
    static final float TAGILLA_MELEE_DAMAGE = 14.0f;

    static final int TAGILLA_CALL_HELP_COOLDOWN = 300;
    static final int TAGILLA_AMBUSH_GRENADE_COOLDOWN = 140;

    enum TacticMode { ASSAULT, DEFENCE, MELEE, BROTHER_SUPPORT }

    enum Action {
        IDLE, HOLD_COVER, RUN_TO_COVER, ZIGZAG_ADVANCE, DOGFIGHT, ATTACK_MOVING,
        SHOOT_FROM_PLACE, SHOOT_TO_SMOKE, SUPPRESS_AFTER_GRENADE, AMBUSH_GRENADE,
        MELEE_CHASE, MELEE_STRIKE, HEAL_IN_COVER, SEARCH, GUARD_BROTHER
    }

    record EnemySnapshot(UUID id, Vec3 pos, double dist, double dy,
                         boolean visible, boolean shootable, boolean inSmoke, boolean vulnerable) {}

    record BrotherState(boolean alive, Vec3 pos, boolean underFire,
                        double healthRatio, UUID threatId, Vec3 threatPos) {}

    record Decision(TacticMode mode, Action action, UUID focusTarget, Vec3 moveGoal, boolean callForSavages) {}

    private final BotRole role;
    private TacticMode currentMode = TacticMode.ASSAULT;
    private boolean meleeActive;
    private UUID meleeTarget;
    private int meleeStartedAt;
    private int lastHitAt = Integer.MIN_VALUE / 2;
    private int suppressUntil = Integer.MIN_VALUE / 2;
    private int contusedUntil = Integer.MIN_VALUE / 2;
    private int nextCallHelp;
    private int nextGrenade;
    private int lastSeenTick = Integer.MIN_VALUE / 2;
    private Vec3 lastKnownGoal;

    TerminalBossAi(BotRole role) {
        if (!role.terminalBoss()) throw new IllegalArgumentException("Not a Terminal boss role: " + role);
        this.role = role;
    }

    TacticMode mode() { return currentMode; }
    boolean inMelee() { return meleeActive; }
    boolean isContused(int now) { return now < contusedUntil; }
    int zigzagSide(int now) { return ((Math.floorDiv(now, 14) & 1) == 0) ? 1 : -1; }

    void onHit(int now) {
        lastHitAt = now;
    }

    void onGrenadeThrown(int now) {
        suppressUntil = now + AFTER_GRENADE_SUPPRESS_TICKS;
        nextGrenade = now + TAGILLA_AMBUSH_GRENADE_COOLDOWN;
    }

    void onContused(int now) {
        contusedUntil = now + CONTUSION_TICKS;
    }

    void reset() {
        currentMode = TacticMode.ASSAULT;
        meleeActive = false;
        meleeTarget = null;
        meleeStartedAt = 0;
        lastSeenTick = Integer.MIN_VALUE / 2;
        lastKnownGoal = null;
    }

    Decision decide(int now, Vec3 selfPos, double healthRatio, boolean inCover, boolean hasMedical,
                    boolean hasGrenade, boolean emptyMag, boolean lowAmmo,
                    List<EnemySnapshot> enemies, BrotherState brother, double roll) {
        if (role == BotRole.BOSS_KILLA) {
            return decideKilla(now, healthRatio, inCover, hasMedical, emptyMag, lowAmmo, enemies);
        }
        return decideTagilla(now, healthRatio, inCover, hasMedical, hasGrenade, emptyMag, lowAmmo, enemies, brother, roll);
    }

    private int countEnemies(List<EnemySnapshot> enemies) {
        int count = 0;
        for (var e : enemies) {
            if (e.dist < ENEMY_RADIUS && Math.abs(e.dy) <= Y_DELTA_ENEMY) count++;
        }
        return count;
    }

    private boolean anyClose(List<EnemySnapshot> enemies) {
        for (var e : enemies) {
            if (e.dist < ONE_IS_CLOSE && Math.abs(e.dy) <= Y_DELTA_ENEMY) return true;
        }
        return false;
    }

    private int closeCount(List<EnemySnapshot> enemies, double maxDist) {
        int count = 0;
        for (var e : enemies) {
            if (e.dist <= maxDist && Math.abs(e.dy) <= Y_DELTA_ENEMY) count++;
        }
        return count;
    }

    private EnemySnapshot pickPrimary(List<EnemySnapshot> enemies) {
        if (enemies.isEmpty()) return null;
        return enemies.stream()
                .min(Comparator.comparing((EnemySnapshot e) -> !e.visible)
                        .thenComparingDouble(e -> e.dist))
                .orElse(null);
    }

    private EnemySnapshot find(List<EnemySnapshot> enemies, UUID id) {
        if (id == null) return null;
        for (var e : enemies) if (id.equals(e.id)) return e;
        return null;
    }

    private Decision decideKilla(int now, double healthRatio, boolean inCover, boolean hasMedical,
                                 boolean emptyMag, boolean lowAmmo, List<EnemySnapshot> enemies) {
        meleeActive = false;
        meleeTarget = null;
        int nearby = countEnemies(enemies);
        boolean close = anyClose(enemies);
        currentMode = (!close && nearby >= ENEMIES_TO_DEFEND) ? TacticMode.DEFENCE : TacticMode.ASSAULT;

        var focus = pickPrimary(enemies);
        if (focus == null) {
            if (lastKnownGoal != null && now - lastSeenTick <= SEARCH_TICKS) {
                return new Decision(currentMode, Action.SEARCH, null, lastKnownGoal, false);
            }
            return new Decision(currentMode, Action.IDLE, null, null, false);
        }
        if (focus.visible) {
            lastSeenTick = now;
            lastKnownGoal = focus.pos;
        }

        // Heal behind cover when out of sight and injured.
        if (!focus.visible && healthRatio <= 0.55 && hasMedical) {
            return new Decision(currentMode, inCover ? Action.HEAL_IN_COVER : Action.RUN_TO_COVER, focus.id, focus.pos, false);
        }

        // Smoke suppress: fire along last known direction only when ammo exceeds reload threshold.
        if (focus.inSmoke) {
            boolean canShootSmoke = !emptyMag && !lowAmmo;
            return new Decision(currentMode, canShootSmoke ? Action.SHOOT_TO_SMOKE : Action.RUN_TO_COVER, focus.id, focus.pos, false);
        }

        // Post-grenade 2-second suppression burst.
        if (now < suppressUntil && !emptyMag) {
            return new Decision(currentMode, Action.SUPPRESS_AFTER_GRENADE, focus.id, focus.pos, false);
        }

        if (currentMode == TacticMode.DEFENCE) {
            if (focus.visible && focus.shootable) {
                return new Decision(TacticMode.DEFENCE,
                        inCover ? Action.SHOOT_FROM_PLACE : Action.ATTACK_MOVING, focus.id, focus.pos, false);
            }
            boolean hitRecently = now - lastHitAt <= HOLD_DELAY_TICKS;
            return new Decision(TacticMode.DEFENCE,
                    (inCover && !hitRecently) ? Action.HOLD_COVER : Action.RUN_TO_COVER, focus.id, focus.pos, false);
        }

        // ASSAULT mode distance bands (8m / 22m / 41m).
        if (focus.dist <= CLOSE_DIST) {
            return new Decision(TacticMode.ASSAULT, Action.DOGFIGHT, focus.id, focus.pos, false);
        }
        if (focus.dist <= MID_DIST) {
            if (focus.visible && focus.shootable) {
                boolean hitRecently = now - lastHitAt <= HOLD_DELAY_TICKS;
                return new Decision(TacticMode.ASSAULT,
                        hitRecently ? Action.ZIGZAG_ADVANCE : Action.ATTACK_MOVING, focus.id, focus.pos, false);
            }
            return new Decision(TacticMode.ASSAULT, Action.ZIGZAG_ADVANCE, focus.id, focus.pos, false);
        }
        if (focus.visible && focus.shootable) {
            return new Decision(TacticMode.ASSAULT,
                    focus.dist <= FAR_DIST ? Action.ATTACK_MOVING : Action.ZIGZAG_ADVANCE, focus.id, focus.pos, false);
        }
        if (now - lastSeenTick <= SEARCH_TICKS) {
            return new Decision(TacticMode.ASSAULT, Action.ZIGZAG_ADVANCE, focus.id, focus.pos, false);
        }
        return new Decision(TacticMode.ASSAULT, Action.SEARCH, focus.id, focus.pos, false);
    }

    private Decision decideTagilla(int now, double healthRatio, boolean inCover, boolean hasMedical,
                                   boolean hasGrenade, boolean emptyMag, boolean lowAmmo,
                                   List<EnemySnapshot> enemies, BrotherState brother, double roll) {
        var focus = pickPrimary(enemies);
        boolean engaged = focus != null;
        boolean callHelp = false;
        if (engaged && now >= nextCallHelp) {
            nextCallHelp = now + TAGILLA_CALL_HELP_COOLDOWN;
            callHelp = true;
        }

        // BossTagillaHelpsKillaLayer: activate when Killa is alive and threatened or self is idle.
        boolean helpingBrother = brother != null && brother.alive()
                && (brother.underFire() || brother.healthRatio() <= 0.70
                || (focus == null && brother.threatId() != null));
        if (helpingBrother) {
            UUID bThreat = brother.threatId() != null ? brother.threatId() : (focus == null ? null : focus.id);
            var threatSnap = find(enemies, bThreat);
            int bClose = closeCount(enemies, ONE_IS_CLOSE);
            if (threatSnap != null && bClose <= TAGILLA_MELEE_MAX_ENEMIES
                    && Math.abs(threatSnap.dy) <= TAGILLA_MELEE_ABORT_DY
                    && (threatSnap.dist <= 7.0 || (threatSnap.dist <= 15.0 && threatSnap.visible && threatSnap.vulnerable))) {
                if (!meleeActive || !threatSnap.id.equals(meleeTarget)) {
                    meleeActive = true;
                    meleeTarget = threatSnap.id;
                    meleeStartedAt = now;
                }
                currentMode = TacticMode.BROTHER_SUPPORT;
                Action meleeAct = (threatSnap.dist * threatSnap.dist <= TAGILLA_MELEE_REACH_SQR && Math.abs(threatSnap.dy) <= 2.2)
                        ? Action.MELEE_STRIKE : Action.MELEE_CHASE;
                return new Decision(TacticMode.BROTHER_SUPPORT, meleeAct, threatSnap.id, threatSnap.pos, callHelp);
            }
            meleeActive = false;
            meleeTarget = null;
            currentMode = TacticMode.BROTHER_SUPPORT;
            Vec3 goal = brother.threatPos() != null ? brother.threatPos() : brother.pos();
            return new Decision(TacticMode.BROTHER_SUPPORT, Action.GUARD_BROTHER, bThreat, goal, callHelp);
        }

        // If brother died or no longer needs help, drop out of BROTHER_SUPPORT cleanly.
        if (focus == null) {
            meleeActive = false;
            meleeTarget = null;
            currentMode = TacticMode.ASSAULT;
            if (lastKnownGoal != null && now - lastSeenTick <= SEARCH_TICKS) {
                return new Decision(currentMode, Action.SEARCH, null, lastKnownGoal, false);
            }
            return new Decision(currentMode, Action.IDLE, null, null, false);
        }
        if (focus.visible) {
            lastSeenTick = now;
            lastKnownGoal = focus.pos;
        }

        // Heal in cover when out of sight and injured.
        if (!focus.visible && healthRatio <= 0.52 && hasMedical) {
            meleeActive = false;
            meleeTarget = null;
            return new Decision(TacticMode.DEFENCE, inCover ? Action.HEAL_IN_COVER : Action.RUN_TO_COVER, focus.id, focus.pos, callHelp);
        }

        int closeEnemies = closeCount(enemies, ONE_IS_CLOSE);
        // Check abort conditions for active melee assault (EndOneMeleeAttack).
        if (meleeActive) {
            var targetSnap = find(enemies, meleeTarget);
            if (closeEnemies > TAGILLA_MELEE_MAX_ENEMIES
                    || targetSnap == null
                    || targetSnap.dist > TAGILLA_MELEE_ABORT_DIST
                    || Math.abs(targetSnap.dy) > TAGILLA_MELEE_ABORT_DY
                    || now - meleeStartedAt > TAGILLA_MELEE_TIMEOUT_TICKS) {
                meleeActive = false;
                meleeTarget = null;
            } else {
                currentMode = TacticMode.MELEE;
                Action meleeAct = (targetSnap.dist * targetSnap.dist <= TAGILLA_MELEE_REACH_SQR && Math.abs(targetSnap.dy) <= 2.2)
                        ? Action.MELEE_STRIKE : Action.MELEE_CHASE;
                return new Decision(TacticMode.MELEE, meleeAct, targetSnap.id, targetSnap.pos, callHelp);
            }
        }

        // Check melee entry conditions (WantMeleeAssault).
        if (closeEnemies <= TAGILLA_MELEE_MAX_ENEMIES && Math.abs(focus.dy) <= TAGILLA_MELEE_ABORT_DY) {
            boolean directCharge = focus.dist <= 7.0;
            boolean opportunistic = focus.dist <= 15.0 && focus.visible && focus.vulnerable && roll < TAGILLA_MELEE_CHANCE;
            boolean dryRush = focus.dist <= 12.0 && emptyMag;
            if (directCharge || opportunistic || dryRush) {
                meleeActive = true;
                meleeTarget = focus.id;
                meleeStartedAt = now;
                currentMode = TacticMode.MELEE;
                Action meleeAct = (focus.dist * focus.dist <= TAGILLA_MELEE_REACH_SQR && Math.abs(focus.dy) <= 2.2)
                        ? Action.MELEE_STRIKE : Action.MELEE_CHASE;
                return new Decision(TacticMode.MELEE, meleeAct, focus.id, focus.pos, callHelp);
            }
        }

        // Ambush grenade when target hides or holds cover at medium range.
        if (hasGrenade && now >= nextGrenade && focus.dist >= 7.0 && focus.dist <= 26.0
                && (!focus.visible || focus.vulnerable)) {
            currentMode = TacticMode.ASSAULT;
            return new Decision(TacticMode.ASSAULT, Action.AMBUSH_GRENADE, focus.id, focus.pos, callHelp);
        }

        // Smoke suppress.
        if (focus.inSmoke) {
            boolean canShootSmoke = !emptyMag && !lowAmmo;
            currentMode = TacticMode.ASSAULT;
            return new Decision(currentMode, canShootSmoke ? Action.SHOOT_TO_SMOKE : Action.RUN_TO_COVER, focus.id, focus.pos, callHelp);
        }

        // Gun combat fallback.
        int nearby = countEnemies(enemies);
        boolean close = anyClose(enemies);
        currentMode = (!close && nearby >= ENEMIES_TO_DEFEND) ? TacticMode.DEFENCE : TacticMode.ASSAULT;
        if (currentMode == TacticMode.DEFENCE) {
            if (focus.visible && focus.shootable) {
                return new Decision(TacticMode.DEFENCE,
                        inCover ? Action.SHOOT_FROM_PLACE : Action.ATTACK_MOVING, focus.id, focus.pos, callHelp);
            }
            return new Decision(TacticMode.DEFENCE, inCover ? Action.HOLD_COVER : Action.RUN_TO_COVER, focus.id, focus.pos, callHelp);
        }
        if (focus.dist <= CLOSE_DIST) {
            return new Decision(TacticMode.ASSAULT, Action.DOGFIGHT, focus.id, focus.pos, callHelp);
        }
        return new Decision(TacticMode.ASSAULT,
                (focus.visible && focus.shootable) ? Action.ATTACK_MOVING : Action.ZIGZAG_ADVANCE,
                focus.id, focus.pos, callHelp);
    }
}
