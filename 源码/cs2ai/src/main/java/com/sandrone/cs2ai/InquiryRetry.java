package com.sandrone.cs2ai;

import net.minecraft.world.phys.Vec3;

/** Discard only after completed failures for the same local clue. Budget deferrals do not count. */
final class InquiryRetry {
    private Vec3 origin;
    private int failures;

    void reset() {
        origin = null;
        failures = 0;
    }

    boolean failed(Vec3 point, boolean deferred) {
        if (origin == null || origin.distanceToSqr(point) > 16) {
            origin = point;
            failures = 0;
        }
        return !deferred && ++failures >= 3;
    }
}
