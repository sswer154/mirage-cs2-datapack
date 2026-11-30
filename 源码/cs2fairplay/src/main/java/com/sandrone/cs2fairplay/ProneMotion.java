package com.sandrone.cs2fairplay;

import net.minecraft.world.phys.Vec3;

final class ProneMotion {
    static final double EPSILON_SQUARED = 1.0e-8;
    private static final int MOVEMENT_HOLD_TICKS = 2;

    private Vec3 sampled;
    private int movingUntil;

    ProneMotion(Vec3 position, int tick) {
        sampled = position;
        movingUntil = tick;
    }

    boolean moving(int tick) {
        return movingUntil - tick > 0;
    }

    boolean observe(Vec3 position, boolean grounded, int tick) {
        boolean wasMoving = moving(tick);
        if (!grounded || position.distanceToSqr(sampled) > EPSILON_SQUARED) {
            sampled = position;
            movingUntil = tick + MOVEMENT_HOLD_TICKS;
        }
        return !wasMoving && moving(tick);
    }
}
