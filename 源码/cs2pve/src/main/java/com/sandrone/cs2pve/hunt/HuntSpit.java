package com.sandrone.cs2pve.hunt;

import java.util.function.BiFunction;
import net.minecraft.world.phys.Vec3;

/** No entity or chunk ticket. The mob and stage own the shot until it splashes. */
final class HuntSpit {
    static final int WINDUP = 14, FLIGHT = 10, TOTAL = WINDUP + FLIGHT;
    static final float RADIUS = 1.9f;
    private final Vec3 target;
    private final int created;
    private Vec3 start, current;
    private boolean finished;

    HuntSpit(Vec3 feet, int now) {
        target = feet.add(0, .08, 0);
        created = now;
    }

    boolean casting() { return !finished && start == null; }
    Vec3 target() { return target; }
    Vec3 current() { return current; }
    boolean finished() { return finished; }

    // Return true on the one and only impact. Sweep the whole segment, including the mouth offset.
    boolean step(int now, Vec3 eye, BiFunction<Vec3, Vec3, Vec3> obstruction) {
        if (finished || now < created + WINDUP) return false;
        if (start == null) {
            current = eye;
            start = eye.add(target.subtract(eye).normalize().scale(.35));
        }
        double t = Math.clamp((now - created - WINDUP) / (double) FLIGHT, 0.0, 1.0);
        double height = Math.min(1.4, target.subtract(start).horizontalDistance() * .085);
        var next = start.lerp(target, t).add(0, 4 * t * (1 - t) * height, 0);
        var hit = obstruction.apply(current, next);
        current = hit == null ? next : hit;
        finished = hit != null || t >= 1;
        return finished;
    }

    boolean covers(Vec3 feet, Vec3 body, BiFunction<Vec3, Vec3, Vec3> obstruction) {
        if (!finished || Math.abs(feet.y - current.y) > 2) return false;
        double dx = feet.x - current.x, dz = feet.z - current.z;
        return dx * dx + dz * dz <= RADIUS * RADIUS && obstruction.apply(current, body) == null;
    }
}
