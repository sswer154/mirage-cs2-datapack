package com.sandrone.cs2taczcompat;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Transverse bounds measured on TaCZ 1.1.8-hotfix-r6 (#1190). */
public final class HitQueryRegression {
    private static final AABB SEGMENT = new AABB(0, 1, -10, 0, 1, 10);

    public static void main(String[] args) {
        verify(.30, -2.70, -1.50);     // player, 200 ms RTT and 0.30 blocks/tick
        verify(.30, -1.50, -.50);      // player, 100 ms and 0.20 blocks/tick
        verify(.30, -1.80, -.90);      // bot, 0.30 blocks/tick
        verify(.375, -1.875, -.925);   // target minecart, 0.20 blocks/tick
        var distant = new AABB(4, 0, 0, 5, 2, 1);
        if (SEGMENT.inflate(Cs2TaCZCompat.HIT_QUERY_MARGIN).intersects(distant))
            throw new AssertionError("unbounded candidate search");
    }

    private static void verify(double halfWidth, double min, double max) {
        var current = new AABB(-halfWidth, 0, -halfWidth, halfWidth, 2, halfWidth);
        int recovered = 0;
        for (int direction : new int[]{-1, 1}) {
            var corrected = new AABB(min * direction, 0, -halfWidth, max * direction, 2, halfWidth);
            for (int step = -300; step <= 300; step++) {
                double x = step * .01;
                if (corrected.clip(new Vec3(x, 1, -10), new Vec3(x, 1, 10)).isEmpty()) continue;
                var ray = SEGMENT.move(x, 0, 0);
                if (!ray.inflate(1).intersects(current)) recovered++;
                if (!ray.inflate(Cs2TaCZCompat.HIT_QUERY_MARGIN).intersects(current))
                    throw new AssertionError("candidate lost at x=" + x);
            }
        }
        if (recovered == 0) throw new AssertionError("case does not reproduce the old miss");
    }
}
