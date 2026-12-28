package com.sandrone.cs2ai;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import net.minecraft.world.phys.Vec3;
import static com.sandrone.cs2ai.BotRole.*;
import static com.sandrone.cs2ai.RaidInvestigation.Event.*;

final class RaidInvestigationRegression {
    private static final Predicate<Vec3> INSIDE = v -> v.x >= -21 && v.x < 19
            && v.y >= 68 && v.y < 76 && v.z >= 8 && v.z < 103;
    private static final Predicate<Vec3> OPEN = p -> false;
    private static final Vec3 KNIGHT_FEET = new Vec3(.5, 68, 47.5);
    private static final Vec3 REPORTER = new Vec3(-.5, 68, 74.5);

    static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }

    static void verify() {
        check(!RaidMovement.sameFloor(KNIGHT_FEET, KNIGHT_FEET.add(0, 4, 0)), "same XZ on another floor");
        check(RaidMovement.sameFloor(KNIGHT_FEET, KNIGHT_FEET.add(0, .5, 0)), "half-block steps");
        for (double height : new double[]{-1, 1}) {
            var ledge = KNIGHT_FEET.add(.8, height, 0);
            check(!RaidInvestigation.arrived(KNIGHT_FEET, ledge), "nearby ledge still needs a path");
            var clue = new RaidInvestigation();
            clue.offer(LOSS, ledge, 1);
            check(ledge.equals(clue.next(KNIGHT_FEET, 1, 2, p -> true, OPEN)), "keep clue above/below");
            check(ledge.equals(clue.next(KNIGHT_FEET, 1, 3, p -> true, OPEN)), "pending step kept");
            check(!ledge.equals(clue.next(ledge, 1, 4, p -> true, OPEN)), "search after landing");
        }
        Object run = new Object();
        for (var sender : new BotRole[] {ROGUE, KNIGHT}) for (var receiver : new BotRole[] {KNIGHT, ROGUE}) {
            check(RaidInvestigation.sameGroup(REPORT, sender, receiver, run, run, "deck", "deck", "", ""), "V3 peers");
            check(!RaidInvestigation.sameGroup(REPORT, sender, receiver, run, run, "deck", "hall", "", ""), "other zone");
            check(!RaidInvestigation.sameGroup(REPORT, sender, receiver, run, new Object(), "deck", "deck", "", ""), "other run");
            check(!RaidInvestigation.sameGroup(REPORT, sender, receiver, null, null, "deck", "deck", "a", "b"), "other encounter");
            check(RaidInvestigation.sameGroup(REPORT, sender, receiver, null, null, "deck", "deck", "a", "a"), "same encounter");
        }
        check(!RaidInvestigation.sameGroup(REPORT, ROGUE, WEDGE, run, run, "deck", "deck", "", ""), "other role");
        check(RaidInvestigation.sameGroup(REPORT, BLACK_DIV, WEDGE, run, run, "deck", "deck", "", ""), "foxes share report");
        check(RaidInvestigation.sameGroup(FIGHT, BLACK_DIV_ELITE, BLACK_DIV, run, run, "deck", "deck", "", ""), "foxes share fight");
        check(!RaidInvestigation.sameGroup(REPORT, BLACK_DIV, BLACK_DIV_ELITE, null, null, "deck", "deck", "a", "a"), "legacy foxes isolated");
        for (var sender : BotRole.values()) for (var receiver : BotRole.values()) {
            check(RaidInvestigation.sameGroup(LOSS, sender, receiver, run, run, "A", "A", "", ""), "whole team");
            check(!RaidInvestigation.sameGroup(LOSS, sender, receiver, run, run, "A", "B", "", ""), "other zone");
            check(!RaidInvestigation.sameGroup(LOSS, sender, receiver, run, new Object(), "A", "A", "", ""), "other raid");
            check(!RaidInvestigation.sameGroup(LOSS, sender, receiver, run, null, "A", "A", "", ""), "legacy");
        }
        check(!RaidInvestigation.sameGroup(LOSS, WEDGE, BLACK_DIV, null, null, "A", "A", "a", "a"), "legacy foxes");
        check(RaidInvestigation.sameGroup(LOSS, ROGUE, KNIGHT, null, null, "A", "A", "a", "a"), "legacy loss");
        var rally = new RaidInvestigation();
        check(rally.offer(REPORT, REPORTER, 0) && rally.offer(RALLY, KNIGHT_FEET, 0),
                "knight rally after same-tick report");
        check(!rally.offer(REPORT, REPORTER, 5) && !rally.offer(FIGHT, REPORTER, 10), "protect rally");
        check(KNIGHT_FEET.equals(rally.next(REPORTER, 1, 20, INSIDE, OPEN)), "rally destination");
        check(rally.offer(LOSS, REPORTER, 22) && !rally.offer(RALLY, KNIGHT_FEET, 23), "loss priority");
        check(rally.offer(RALLY, KNIGHT_FEET, 103), "rally after casualty cooldown");
        var search = new RaidInvestigation();
        check(search.next(KNIGHT_FEET, 1, 0, INSIDE, OPEN) == null, "idle before entry");
        check(search.offer(ENTER, REPORTER, 10), "activate");
        check(search.next(KNIGHT_FEET, 1, 10, INSIDE, OPEN).equals(REPORTER), "go to group landmark");
        check(!search.offer(ENTER, KNIGHT_FEET, 11), "second player cannot redirect group");
        Vec3 loss = new Vec3(-10.5, 72, 57.5);
        check(search.offer(LOSS, loss, 12), "death preempts previous event");
        check(!search.offer(REPORT, REPORTER, 13), "ordinary reports do not cause oscillation");
        check(search.next(KNIGHT_FEET, 1, 13, INSIDE, OPEN).equals(loss), "loss independent of previous sight");
        check(search.next(KNIGHT_FEET, 1, 14, INSIDE, OPEN).equals(loss), "stable between ticks");
        var nearby = search.next(loss, 1, 15, INSIDE, OPEN);
        check(nearby != null && INSIDE.test(nearby) && nearby.distanceToSqr(loss) > 4, "search after arrival");
        check(!nearby.equals(search.next(loss, 1, 16, INSIDE, nearby::equals)), "skip blocked clue");
        check(search.next(loss, 1, 312, INSIDE, OPEN) == null && !search.moving(), "expire stale clue");
        check(search.offer(LOSS, loss, 400), "unseen death without prior activation");
        check(search.next(KNIGHT_FEET, 2, 401, INSIDE, OPEN).equals(loss), "unseen death location");
        search.clear();
        check(search.next(KNIGHT_FEET, 2, 402, INSIDE, OPEN) == null, "real sight supersedes search");

        check(search.offer(ENTER, REPORTER, 420), "idle landmark");
        check(search.offer(FIGHT, loss, 421) && loss.equals(search.next(KNIGHT_FEET, 1, 421, INSIDE, OPEN)),
                "nearby fight takes precedence");
        check(!search.offer(REPORT, REPORTER, 422) && !search.offer(FIGHT, REPORTER, 422), "no event jitter");
        var route = new RaidRoute();
        var calls = new AtomicInteger();
        Vec3 far = new Vec3(.5, 72, 96.5);
        var step = new Vec3(2.5, 71, 63.5);
        check(route.next(KNIGHT_FEET, far, 1, 2, INSIDE, OPEN, () -> false,
                p -> { throw new AssertionError("exceeded shared budget"); }) == null, "defer without budget");
        check(route.next(KNIGHT_FEET, far, 2, 2, INSIDE, OPEN, () -> true,
                p -> { calls.incrementAndGet(); return step; }).equals(step), "long leg via stairs");
        check(route.next(KNIGHT_FEET, far, 3, 2, INSIDE, OPEN, () -> true,
                p -> { throw new AssertionError("unexpected repath"); }).equals(step), "reuse active leg");
        Vec3 side = route.next(step, far, 4, 2, INSIDE, OPEN, () -> true,
                p -> { calls.incrementAndGet(); return p.equals(far) ? step : p; });
        check(side != null && INSIDE.test(side) && side.distanceToSqr(step) > 4 && calls.get() == 3, "wall detour");
        check(route.next(side, far, 5, 2, INSIDE, OPEN, () -> true, p -> step) == null, "do not loop");
        check(route.next(side, far, 6, 2, INSIDE, OPEN, () -> true,
                p -> { throw new AssertionError("unreachable point retried too soon"); }) == null, "backoff");
        route.reset();
        Vec3 close = new Vec3(.5, 68, 56.5);
        check(route.next(KNIGHT_FEET, close, 7, 3, INSIDE, OPEN, () -> true, p -> null).equals(close), "direct");
        var detour = route.next(KNIGHT_FEET, close, 8, 3, INSIDE, close::equals, () -> true, p -> p);
        check(detour != null && !detour.equals(close) && INSIDE.test(detour), "dynamic obstruction");
        check(route.next(KNIGHT_FEET, far.add(0, 0, 8), 9, 2, INSIDE, OPEN, () -> true, p -> p) == null, "zone boundary");
        var wide = new RaidInvestigation();
        Predicate<Vec3> largeArea = v -> Math.abs(v.x) <= 20 && Math.abs(v.z) <= 20;
        check(wide.offerSearch(Vec3.ZERO, new Vec3(1, 0, 0), 100, 600), "offer search");
        check(wide.label().contains("搜索"), "search label");
        var visitedRings = new java.util.ArrayList<Double>();
        Vec3 cur = new Vec3(-5, 0, 0);
        for (int ringStep = 0; ringStep < 12; ringStep++) {
            var next = wide.next(cur, 1, 100 + ringStep * 50, largeArea, OPEN, 0);
            if (next == null) break;
            visitedRings.add(next.distanceTo(Vec3.ZERO));
            cur = next;
        }
        check(visitedRings.stream().anyMatch(d -> d >= 4.0 && d <= 6.5)
                && visitedRings.stream().anyMatch(d -> d >= 8.0 && d <= 12.0), "3-ring outward sweep: " + visitedRings);
        var pendingFight = new RaidInvestigation();
        check(pendingFight.offer(FIGHT, new Vec3(7, 0, 0), 55)
                && pendingFight.offerSearch(Vec3.ZERO, null, 56, 600, RaidPairs.Duty.HOLD),
                "a footstep before losing sight cannot suppress the exit assignment");
        check(!pendingFight.offer(FIGHT, new Vec3(10, 0, 0), 98) && pendingFight.searching(655)
                && !pendingFight.searching(656), "impacts cannot relocate or extend a search");
        for (var role : BotRole.values()) {
            var memory = new RaidInvestigation();
            memory.offerSearch(new Vec3(7, 0, 0), null, role.hotMemory, role.warmMemory - role.hotMemory);
            check(memory.next(Vec3.ZERO, 1, role.warmMemory - 1, largeArea, OPEN) != null
                    && memory.next(Vec3.ZERO, 1, role.warmMemory, largeArea, OPEN) == null,
                    "total search lifetime " + role);
        }
        var paced = new RaidInvestigation();
        paced.offerSearch(new Vec3(4, 0, 0), new Vec3(1, 0, 0), 0, 600);
        var firstGoal = paced.next(Vec3.ZERO, 1, 1, largeArea, OPEN, 30);
        check(firstGoal != null && firstGoal.equals(paced.activeGoal()), "active goal tracked");
        check(paced.next(firstGoal, 1, 2, largeArea, OPEN, 30) == null && paced.dwelling(10), "dwell on arrival");
        check(paced.next(firstGoal, 1, 32, largeArea, OPEN, 30) != null, "resume after dwell");
        System.out.println("Raid investigation regression passed (group scope, loss, timeout, stairs, detour, budget)");
    }
}
