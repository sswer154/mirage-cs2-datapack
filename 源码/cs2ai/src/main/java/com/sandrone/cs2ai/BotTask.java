package com.sandrone.cs2ai;

import net.minecraft.world.phys.Vec3;

/** Deadlines are in server ticks. Emergency and order handling always run. */
final class BotTask {
    int decision, path, aim;
    private int lastSense = -1;

    boolean senseDue(int now, int deadline) {
        if (now < deadline || now == lastSense) return false;
        lastSense = now;
        return true;
    }
    private Vec3 anchor;
    private int movingTicks, lastMove = -100;
    boolean timedOut(Vec3 feet, int now, boolean waiting) {
        if (now == lastMove) return false;
        if (anchor == null || now - lastMove > 5 || feet.distanceToSqr(anchor) > 1) {
            anchor = feet;
            movingTicks = 0;
        }
        lastMove = now;
        if (waiting || ++movingTicks < 48) return false;
        movingTicks = 0;
        return true;
    }
    void reset() {
        anchor = null;
        lastSense = -1;
        lastMove = -100;
        decision = path = aim = 0;
    }
}
