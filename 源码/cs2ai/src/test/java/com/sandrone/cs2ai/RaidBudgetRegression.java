package com.sandrone.cs2ai;

import java.util.UUID;
import net.minecraft.world.phys.Vec3;

/** Exercise the production work gates without depending on wall-clock speed. */
final class RaidBudgetRegression {
    private static void check(boolean condition, String what) {
        if (!condition) throw new AssertionError(what);
    }

    static void verify() {
        var work = new BotWork();
        work.start();
        check(!RaidLoop.suppressed(null) && !RaidLoop.suppressed(
                new com.tacz.guns.resource.modifier.AttachmentCacheProperty()), "uninitialized attachment state");
        var a = new UUID(0, 0);
        var b = new UUID(0, 1);
        var c = new UUID(0, 2);
        var q = work.raidPost;
        check(q.take(a, 10) && !q.take(b, 10) && !q.take(c, 10), "one cover plan");
        check(!q.take(a, 11) && q.take(b, 11) && !q.take(c, 11), "first waiting bot");
        check(!q.take(a, 12) && !q.take(b, 12) && q.take(c, 12), "no starvation");
        check(q.take(c, 14), "discard departed waiters");
        check(work.raidThrow.take(c, 14) && !work.raidThrow.take(b, 14), "independent throw budget");
        var board = new RaidOrders();
        board.solved(10, false);
        check(!board.maySolve(25) && board.maySolve(26), "shared failure delay");
        board.solved(26, true);
        check(!board.maySolve(67) && board.maySolve(68), "successful cooldown");
        var solver = new RaidThrow();
        var eye = new Vec3(0, 1.6, 0);
        var face = new Vec3(0, 0, 1);
        solver.observe(a, Vec3.ZERO, face, 1.62, 10);
        solver.failed("flash", eye, Vec3.ZERO, 10);
        check(solver.unchangedFailure("flash", eye, Vec3.ZERO, 26)
                && !solver.unchangedFailure("he", eye, Vec3.ZERO, 26)
                && !solver.unchangedFailure("flash", eye.add(1, 0, 0), Vec3.ZERO, 26)
                && !solver.unchangedFailure("flash", eye, Vec3.ZERO, 50), "negative cache scope");
        solver.observe(a, Vec3.ZERO, face.scale(-1), 1.62, 26);
        check(!solver.unchangedFailure("flash", eye, Vec3.ZERO, 26), "a turn can make a flash useful");
        var sight = new RaidOrders.Sighting(Vec3.ZERO, 10, a, new Vec3(.5, 0, .5), false, false, false);
        var exit = RaidManeuver.cutoff(eye, Vec3.ZERO, sight, 10, point -> true);
        check(Math.abs(exit.lengthSqr() - 9) < 1e-6 && RaidManeuver.guarding(Vec3.ZERO, sight, 65)
                && !RaidManeuver.guarding(Vec3.ZERO, sight, 70)
                && !RaidManeuver.guarding(new Vec3(5, 0, 0), sight, 35), "hold a diagonal exit until order expiry");
        check(!work.raidProbe(0, a, 11, 10) && work.raidProbe(0, a, 12, 10)
                && work.raidProbe(0, b, 11, 10), "alternate without starvation");
        work.raidRay();
        work.environment(false);
        work.environment(true);
        work.throwFailed();
        var status = work.status(new long[]{0});
        check(status.contains("破冰船视觉射线 1") && status.contains("环境读取 1 复用 1")
                && status.contains("掩体 4 次") && status.contains("投掷求解 1 次")
                && status.contains("无解 1"), "perf accounts for raid work");
        work.start();
        check(work.status(new long[]{0}).contains("投掷求解 0 次"), "new measurement clears stats");
    }
}
