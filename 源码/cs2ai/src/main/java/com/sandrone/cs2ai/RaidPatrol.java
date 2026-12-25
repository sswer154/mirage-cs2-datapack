package com.sandrone.cs2ai;

import net.minecraft.world.phys.Vec3;

/** Per-life black fox patrol state. Only active simulation ticks count towards losing sight. */
final class RaidPatrol {
    private static final int LOST_TICKS = 100;
    private int unseen;
    private int lastAimTick, retryUntil;
    private Object weapon, pending;
    private Vec3 previous;

    boolean lost(boolean tracking, boolean visible) {
        return lost(tracking, visible, LOST_TICKS);
    }

    boolean lost(boolean tracking, boolean visible, int limit) {
        int cap = Math.max(1, limit);
        unseen = !tracking || visible ? 0 : Math.min(unseen + 1, cap);
        return unseen == cap;
    }

    void reset() {
        unseen = 0;
        clearAim();
    }

    void clearAim() {
        previous = null;
        weapon = pending = null;
    }

    void walking(int now, Vec3 feet, Object gun) {
        lastAimTick = now;
        previous = feet;
        weapon = gun;
        pending = null;
    }

    // Keep the first opportunity through turning, squad arbitration and gun cooldown.
    // A report, standing still, changing weapon or a pause cannot grant a free shot.
    boolean engage(int now, Vec3 feet, Object gun, Object seen) {
        if (gun == null || gun != weapon || now != lastAimTick + 1) {
            clearAim();
            return false;
        }
        boolean moving = previous != null && feet.subtract(previous).horizontalDistanceSqr() > 1.0e-6;
        previous = null;
        // A weapon that keeps rejecting the trigger must not pin the bot in place.
        if (moving) retryUntil = now + 40;
        if (seen == null || !moving && (pending != seen || now >= retryUntil)) {
            clearAim();
            return false;
        }
        pending = seen;
        lastAimTick = now;
        return true;
    }
}
