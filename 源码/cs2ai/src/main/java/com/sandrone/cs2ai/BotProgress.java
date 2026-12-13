package com.sandrone.cs2ai;

import net.minecraft.world.phys.Vec3;

/** Only count ticks on which this final goal is being pursued, not interruptions or path segments. */
final class BotProgress {
    private Vec3 goal, anchor;
    private double best;
    private int idle, sideways, lastTick;
    // Sample actual positions, never path indices (which restart on every repath).
    private final Vec3[] trail = new Vec3[16];
    private int samples, lastNewGround;

    private void restartTrail(Vec3 feet) {
        samples = 1;
        trail[0] = feet;
        lastNewGround = sideways = 0;
    }

    boolean unexplored(Vec3 feet) {
        for (int i = 0; i < samples; i++) {
            if (feet.distanceToSqr(trail[i]) < 36) return false;
        }
        return true;
    }

    void clear() { goal = null; }

    String advance(Vec3 destination, Vec3 position, int now) {
        double distance = destination.distanceTo(position);
        if (!destination.equals(goal)) {
            goal = destination;
            anchor = position;
            best = distance;
            idle = 0;
            restartTrail(position);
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
            restartTrail(position);
        } else {
            sideways++;
            if (samples < trail.length && unexplored(position)) {
                trail[samples++] = position;
                lastNewGround = sideways;
            }
        }
        if (idle >= 75) return "stationary";
        // Allow a bounded detour only after crossing two new stretches of ground.
        int grace = samples >= 3 ? lastNewGround : 0;
        return sideways >= 420 || sideways - grace >= 140 ? "no_approach" : null;
    }
}
