package com.sandrone.cs2ai;

import java.util.function.Predicate;
import net.minecraft.world.phys.Vec3;

/** Bounded geometry and timing, driven only by friendly positions and observations. */
final class RaidManeuver {
    private RaidManeuver() {}

    // Keep the local flank's six probes. From the threat's perspective the new
    // firing line has to diverge from the guard's, even on the fallback side.
    static Vec3 crossfire(Vec3 feet, Vec3 threat, Vec3 guard, Predicate<Vec3> usable) {
        Vec3 front = RaidMovement.horizontal(threat.subtract(feet));
        Vec3 side = RaidMovement.side(front);
        Vec3 anchor = guard.subtract(threat).multiply(1, 0, 1);
        if (anchor.lengthSqr() < 1) return null;
        Vec3 lane = anchor.normalize();
        double before = -front.dot(lane);
        int sign = side.dot(lane) > 0 ? -1 : 1;
        for (int pass = 0; pass < 2; pass++, sign = -sign) {
            for (int width = 5; width >= 3; width--) {
                Vec3 point = feet.add(side.scale(sign * width)).add(front.scale(width * .25));
                Vec3 delta = point.subtract(threat).multiply(1, 0, 1);
                if (delta.lengthSqr() <= 16 || point.distanceToSqr(guard) < 4
                        || delta.normalize().dot(lane) >= before - 1.0e-5) continue;
                if (usable.test(point)) return point;
            }
        }
        return null;
    }

    // Aim the guard's post at a reachable exit from the observed position. A
    // stale report is never extrapolated, and the result never grants a shot.
    static Vec3 cutoff(Vec3 feet, Vec3 lastSeen, RaidOrders.Sighting sight, int now, Predicate<Vec3> open) {
        if (sight == null || !sight.fresh(now, 20) || sight.point().distanceToSqr(lastSeen) > 4)
            return lastSeen;
        Vec3 drift = sight.motion().multiply(1, 0, 1).scale(8);
        if (drift.lengthSqr() > .25) {
            Vec3 ahead = lastSeen.add(drift.lengthSqr() > 9 ? drift.normalize().scale(3) : drift);
            if (open.test(ahead)) return ahead;
        }
        Vec3 side = RaidMovement.side(RaidMovement.horizontal(lastSeen.subtract(feet))).scale(2.5);
        if (open.test(lastSeen.add(side))) return lastSeen.add(side);
        if (open.test(lastSeen.subtract(side))) return lastSeen.subtract(side);
        return lastSeen;
    }

    // Compare new observations to the original anchor, not to the predicted point three
    // blocks beyond it. Only keep a previously planned angle for the life of its order.
    static boolean guarding(Vec3 anchor, RaidOrders.Sighting sight, int now) {
        return anchor != null && sight != null && sight.fresh(now, 59)
                && sight.point().distanceToSqr(anchor) <= 6.25;
    }

    static boolean canPush(boolean ready, double distanceSqr, boolean enemyReload, int guardShot, int now) {
        return ready && distanceSqr > 9 && (enemyReload || guardShot >= 0 && now >= guardShot && now - guardShot <= 10);
    }
}
