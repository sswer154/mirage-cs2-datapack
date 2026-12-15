package com.sandrone.cs2ai;

import java.util.ArrayDeque;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Predicate;
import net.minecraft.world.phys.Vec3;

/** Long rooms exceed one vanilla navigation query. Keep the chosen leg while it is usable. */
final class RaidRoute {
    private final ArrayDeque<Vec3> visited = new ArrayDeque<>();
    private Vec3 destination, leg;
    private int retryAt;
    private int lastRequest;

    void reset() {
        destination = leg = null;
        retryAt = 0;
        visited.clear();
    }

    Vec3 next(Vec3 feet, Vec3 goal, int now, int id, Predicate<Vec3> inside, Predicate<Vec3> rejected,
              BooleanSupplier budget, Function<Vec3, Vec3> segment) {
        if (!inside.test(goal)) {
            reset();
            return null;
        }
        if (destination == null || now - lastRequest > 5 || destination.distanceToSqr(goal) > 4) {
            reset();
            destination = goal;
        }
        lastRequest = now;
        if (leg != null) {
            if (!RaidInvestigation.arrived(feet, leg) && inside.test(leg) && !rejected.test(leg)) return leg;
            remember(leg);
            leg = null;
            retryAt = now;
        }
        // A short request can use the normal complete path plus the nearby-slot fallback.
        if (feet.distanceToSqr(goal) <= 22 * 22 && !rejected.test(goal)) return goal;
        if (now < retryAt || !budget.getAsBoolean()) return null;
        var step = segment.apply(goal);
        if (usable(feet, step, inside, rejected)) return leg = step;

        // The nearest partial endpoint can be the wall immediately in front of us.
        // Try both sides, without repeatedly choosing a recently visited dead end.
        Vec3 offset = goal.subtract(feet);
        Vec3 side = new Vec3(-offset.z, 0, offset.x).normalize().scale((id & 1) == 0 ? 10 : -10);
        if (side.lengthSqr() < 1) side = new Vec3(10, 0, 0);
        for (int i = 0; i < 2 && budget.getAsBoolean(); i++, side = side.scale(-1)) {
            Vec3 via = feet.add(side);
            if (!inside.test(via)) via = feet.add(side.scale(.5));
            if (!inside.test(via)) continue;
            step = segment.apply(via);
            if (usable(feet, step, inside, rejected)) {
                remember(feet);
                return leg = step;
            }
        }
        retryAt = now + (budget.getAsBoolean() ? 8 + Math.floorMod(id, 5) : 1);
        return null;
    }

    private void remember(Vec3 point) {
        if (visited.size() == 4) visited.removeFirst();
        visited.addLast(point);
    }

    private boolean usable(Vec3 feet, Vec3 step, Predicate<Vec3> inside, Predicate<Vec3> rejected) {
        if (step == null || !inside.test(step) || rejected.test(step) || feet.distanceToSqr(step) <= 4) return false;
        for (var previous : visited) if (previous.distanceToSqr(step) < 4) return false;
        return true;
    }
}
