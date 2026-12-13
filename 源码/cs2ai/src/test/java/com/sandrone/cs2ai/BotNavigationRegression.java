package com.sandrone.cs2ai;

import java.util.function.IntFunction;
import net.minecraft.world.phys.Vec3;

/** Deterministic checks for the same classes shipped to the server. No game bootstrap required. */
public final class BotNavigationRegression {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static void trajectory(String name, IntFunction<Vec3> feet, int ticks, String expected) {
        var progress = new BotProgress();
        var goal = new Vec3(80, 0, 0);
        for (int tick = 0; tick <= ticks; tick++) {
            String failure = progress.advance(goal, feet.apply(tick), tick);
            if (tick < ticks || expected == null) check(failure == null, name + " stopped at " + tick);
            else check(expected.equals(failure), name + " failed to stop at " + tick);
        }
    }

    public static void main(String[] args) {
        trajectory("straight", t -> new Vec3(t * .2, 0, 0), 160, null);
        trajectory("long wall", t -> new Vec3(0, 0, t * .2), 160, null);
        trajectory("backtrack", t -> new Vec3(-t * .16, 0, 0), 160, null);
        trajectory("stationary", t -> Vec3.ZERO, 75, "stationary");
        trajectory("oscillation", t -> new Vec3(0, 0, Math.min(t % 40, 40 - t % 40) * .2), 140, "no_approach");
        trajectory("endless detour", t -> new Vec3(0, 0, .2 * t), 420, "no_approach");

        var retry = new InquiryRetry();
        for (int i = 0; i < 12; i++) check(!retry.failed(Vec3.ZERO, true), "budget exhausted");
        for (int i = 1; i <= 3; i++) check(retry.failed(Vec3.ZERO, false) == (i == 3), "failure limit");
        check(!retry.failed(new Vec3(5, 0, 0), false), "new clue");
        var forward = new Vec3(1, 0, 0);
        check(BotCoordination.exitCrowding(forward, forward.scale(6)) > 0, "occupied exit");
        check(BotCoordination.exitCrowding(forward, new Vec3(0, 0, 6)) == 0, "side exit");
    }
}
