package com.sandrone.cs2ai;

import net.minecraft.world.phys.Vec3;

/** Only count ticks on which this final goal is being pursued, not interruptions or path segments. */
final class BotProgress {
    private Vec3 goal, anchor;
    private double best;
    private int idle, sideways, lastTick;

    void clear() { goal = null; }

    String advance(Vec3 destination, Vec3 position, int now) {
        double distance = destination.distanceTo(position);
        if (!destination.equals(goal)) {
            goal = destination;
            anchor = position;
            best = distance;
            idle = sideways = 0;
            lastTick = now;
            return null;
        }
        if (lastTick == now) return null;
        lastTick = now;
        if (position.distanceToSqr(anchor) > 1) {
            anchor = position;
            idle = 0;
        } else idle++;
        if (distance < best - .25) {
            best = distance;
            sideways = 0;
        } else sideways++;
        return idle >= 75 ? "stationary" : sideways >= 140 ? "no_approach" : null;
    }
}
