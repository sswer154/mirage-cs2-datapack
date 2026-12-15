package com.sandrone.cs2ai;

import net.minecraft.world.phys.Vec3;
import static com.sandrone.cs2ai.BotRole.*;

final class RaidExitPredictionRegression {
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static Vec3 edge(RaidExitPrediction prediction, int now) {
        return prediction.crossing(now, p -> true, p -> p.x < 1, p -> p.x >= 1);
    }

    static void verify() {
        for (var r : values()) check(RaidExitPrediction.enabled(r) == (r == WEDGE || r == BLACK_DIV_ELITE), r.name());
        var p = new RaidExitPrediction();
        var actor = new Object();
        var start = new Vec3(.38, 80, 0);
        var step = new Vec3(.60, 80, 0);
        p.sample(actor, start, false, 5);
        check(edge(p, 5) == null, "one sample");
        p.sample(actor, step, false, 6);
        check(edge(p, 6) != null && edge(p, 6).x < 1, "edge can still block");
        check(p.crossing(6, v -> true, v -> true, v -> false) == null, "full wall");
        check(p.crossing(6, v -> v.x < .95, v -> v.x < 1, v -> v.x >= 1) == null, "zone boundary");
        check(p.crossing(6, v -> true, v -> false, v -> true) == null, "smoke without cover");
        p.fired();
        check(edge(p, 6) == null, "one attempt per crossing");
        p.sample(actor, step, true, 7);
        check(edge(p, 7) == null, "stationary");
        p.sample(actor, start, false, 8);
        check(edge(p, 8) == null, "moving away");
        p.sample(actor, step, false, 9);
        check(edge(p, 9) != null && edge(p, 12) == null, "prediction expires");
        p.sample(new Object(), step, false, 10);
        check(edge(p, 10) == null, "no cross-target history");
        p.clear();
        p.sample(actor, start, true, 15);
        p.sample(actor, step, true, 16);
        p.sample(actor, null, false, 17);
        check(edge(p, 17) != null, "short blind interval extrapolated from observations");
        p.clear();
        p.sample(actor, new Vec3(.4, 80, 0), true, 20);
        p.sample(actor, new Vec3(.65, 80, 0), false, 21);
        check(edge(p, 21) != null && edge(p, 21).x > 1, "edge can also clear the lip");
        p.clear();
        check(edge(p, 21) == null, "interruption clears observation");
        System.out.println("Raid exit prediction regression passed");
    }
}
