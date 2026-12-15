package com.sandrone.cs2ai;

import java.util.function.Predicate;
import net.minecraft.world.phys.Vec3;

/** Short extrapolation of personal observations. This class has no access to player entities. */
final class RaidExitPrediction {
    private static final int WINDOW = 3;
    private Object tracked;
    private Vec3 last, motion;
    private int sampled;
    private boolean spent;

    static boolean enabled(BotRole role) {
        return role == BotRole.BLACK_DIV_ELITE || role == BotRole.WEDGE;
    }

    void clear() {
        last = motion = null;
        tracked = null;
        spent = false;
    }

    void sample(Object id, Vec3 feet, boolean visible, int now) {
        if (tracked != id || now - sampled > WINDOW) clear();
        if (id == null || feet == null) return;
        if (visible) spent = false;
        if (last != null && sampled == now) return;
        motion = null;
        if (last != null && now == sampled + 1) {
            var delta = feet.subtract(last);
            double speed = delta.horizontalDistanceSqr();
            if (speed >= .0016 && speed <= .36 && Math.abs(delta.y) < .6)
                motion = delta.multiply(1, 0, 1);
        }
        tracked = id;
        last = feet;
        sampled = now;
    }

    Vec3 expected(Vec3 fallback, int now, Predicate<Vec3> inside) {
        if (motion == null || now - sampled > WINDOW) return fallback;
        var future = last.add(motion.scale(WINDOW));
        return inside.test(future) ? future : fallback;
    }

    // Require a real blocked-to-open edge. Aim at the near lip, which can still intercept the shot.
    Vec3 crossing(int now, Predicate<Vec3> inside, Predicate<Vec3> solid, Predicate<Vec3> clear) {
        int age = now - sampled;
        if (motion == null || spent || age < 0 || age >= WINDOW) return null;
        Vec3 near = last.add(motion.scale(age));
        if (!inside.test(near) || !solid.test(near)) return null;
        for (int i = age + 1; i <= WINDOW; i++) {
            var next = last.add(motion.scale(i));
            if (!inside.test(next)) return null;
            if (clear.test(next)) return near.lerp(next, .75);
            if (!solid.test(next)) return null;
            near = next;
        }
        return null;
    }

    void fired() { spent = true; }
}
