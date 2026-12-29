package com.sandrone.cs2ai;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Server ticks only. Forty units per normal visible tick. */
final class AimEscalation {
    enum Stage { ACQUIRING, AIR, LIMB, CHEST, HEAD }
    enum Mode { EXPEDITION, ICEBREAKER, CROSS_ZONE }

    private static final int HOLD_TICKS = 40;
    private static final int DECAY_PER_TICK = 20;

    private int readyAt;
    private int lastTick;
    private int progress;
    private Stage stage = Stage.ACQUIRING;
    private Object tracking;
    private boolean awaitingSwitch;
    private boolean icebreaker;
    private boolean contact;
    private boolean crossZone;
    private int hiddenTicks;

    void reset() {
        tracking = null;
        awaitingSwitch = false;
        contact = false;
        crossZone = false;
        hiddenTicks = 0;
        progress = 0;
        stage = Stage.ACQUIRING;
    }

    /** Wedge keeps the level, but neither the old player nor permission to fire. */
    boolean releaseTarget(boolean wedgeDown, boolean inRange, boolean blind, boolean evading) {
        if (!wedgeDown || tracking == null || !inRange || blind || evading) {
            reset();
            return false;
        }
        tracking = null;
        awaitingSwitch = true;
        return true;
    }

    private boolean reactionPending(int now) {
        return now < readyAt && !(icebreaker && stage.ordinal() >= Stage.LIMB.ordinal());
    }

    boolean ready(int now) {
        return tracking != null && stage != Stage.ACQUIRING && !reactionPending(now)
                && (!icebreaker || contact && now == lastTick);
    }

    // A patrol can have the gun up before seeing anyone. Credit only the initial
    // reaction, never accumulate chest/head accuracy from walking without a target.
    void preAimed(int now) {
        if (!icebreaker || tracking == null || !contact || lastTick != now || stage != Stage.AIR) return;
        progress = 9 * 40;
        stage = Stage.LIMB;
    }

    // Killa fires without warning rounds (SHALL_WARN = false). Advance AIR straight to LIMB.
    void skipWarning(int now) {
        if (tracking == null || !contact || lastTick != now || stage != Stage.AIR) return;
        progress = 9 * 40;
        updateStage();
    }

    /** Share the remaining turn over the switch buffer instead of snapping to the new heading. */
    float turnFraction(int now) {
        return tracking != null && stage != Stage.ACQUIRING && reactionPending(now)
                ? 1f / (readyAt - now + 1) : 1f;
    }

    Stage stage() { return stage; }
    int progress() { return progress; }

    void tick(Object target, int now, boolean visible, boolean fast, int delay) {
        tick(target, now, visible, fast, delay, false);
    }

    void tick(Object target, int now, boolean visible, boolean fast, int delay, boolean icebreaker) {
        tick(target, now, visible, fast, delay, icebreaker ? Mode.ICEBREAKER : Mode.EXPEDITION);
    }

    void tick(Object target, int now, boolean visible, boolean fast, int delay, Mode mode) {
        boolean icebreaker = mode != Mode.EXPEDITION;
        if (this.icebreaker != icebreaker) reset();
        this.icebreaker = icebreaker;
        if (awaitingSwitch) {
            // No retained progress is spent or gained until the next personal observation.
            if (target == null || !visible) return;
            awaitingSwitch = false;
            tracking = target;
            lastTick = now;
            readyAt = now + 5;
            contact = true;
            crossZone = mode == Mode.CROSS_ZONE;
            hiddenTicks = 0;
            if (icebreaker) advance(fast, true);
            return;
        }
        if (target == null) {
            reset();
            return;
        }
        if (tracking != target) {
            reset();
            // An ally's report or a sound cannot pay the initial visual acquisition cost.
            if (!visible) return;
            tracking = target;
            lastTick = now;
            readyAt = now + Math.clamp(delay, 5, 8);
            contact = true;
            crossZone = mode == Mode.CROSS_ZONE;
            // On the ship, the reaction timer gates only the first level. The first
            // confirmed sample already counts, independent of the delay roll.
            if (icebreaker) advance(fast, true);
            return;
        }
        if (now <= lastTick) return;
        lastTick = now;
        contact = visible;
        // A hidden return over the line is not a new sighting. Keep holding/decaying until seen.
        if (visible) {
            crossZone = mode == Mode.CROSS_ZONE;
            hiddenTicks = 0;
        } else if (crossZone || mode == Mode.CROSS_ZONE) {
            crossZone = true;
            if (++hiddenTicks > HOLD_TICKS) {
                progress -= DECAY_PER_TICK;
                if (progress <= 0) reset();
                else updateStage();
            }
            return;
        }
        if (!icebreaker) {
            if (now < readyAt) return;
            if (stage == Stage.ACQUIRING) {
                stage = Stage.AIR;
                return;
            }
        }
        advance(fast, visible);
    }

    private void advance(boolean fast, boolean visible) {
        int step = fast ? 76 : 40;
        progress = Math.min(46 * 40, progress + (visible ? step : step / 4));
        updateStage();
    }

    private void updateStage() {
        stage = progress < 9 * 40 ? Stage.AIR
                : progress < 24 * 40 ? Stage.LIMB
                : progress < 46 * 40 ? Stage.CHEST : Stage.HEAD;
    }

    Vec3 point(Vec3 origin, AABB box, double eyeY, int side, double offset) {
        Vec3 center = box.getCenter();
        double dx = center.x - origin.x, dz = center.z - origin.z;
        double length = Math.hypot(dx, dz);
        double x = length < 1e-6 ? 1 : -dz / length;
        double z = length < 1e-6 ? 0 : dx / length;
        double halfX = box.getXsize() * .5, halfZ = box.getZsize() * .5;
        double height = box.getYsize();
        // Width projected onto the screen horizontal. Also works for diagonal sightlines.
        double extent = Math.abs(x) * halfX + Math.abs(z) * halfZ;
        double shift = switch (stage) {
            case AIR -> extent + Math.clamp(offset, .55, .95);
            case LIMB -> .92 * Math.min(halfX / Math.max(1e-6, Math.abs(x)), halfZ / Math.max(1e-6, Math.abs(z)));
            default -> 0;
        };
        double y = switch (stage) {
            case HEAD -> Math.clamp(eyeY, box.minY + height * .80, box.maxY - .02);
            case LIMB -> box.minY + height * .20;
            case AIR -> box.minY + height * .81;
            default -> box.minY + height * .61;
        };
        return new Vec3(center.x + side * x * shift, y, center.z + side * z * shift);
    }
}
