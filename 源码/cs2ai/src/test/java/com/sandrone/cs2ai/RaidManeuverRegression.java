package com.sandrone.cs2ai;

import java.util.List;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;
import static com.sandrone.cs2ai.RaidPairs.Duty.*;

final class RaidManeuverRegression {
    private static void check(boolean ok, String why) {
        if (!ok) throw new AssertionError(why);
    }

    static void verify() {
        lanes();
        windows();
        sweep();
        System.out.println("Raid maneuvers passed (crossfire, cutoff, pressure, search, relief)");
    }

    private static void lanes() {
        Vec3 start = new Vec3(2, 68, -15);
        Vec3 threat = start.add(18, 0, 0);
        for (int sign : new int[]{1, -1}) {
            Vec3 guard = start.add(2, 0, sign * 4);
            Vec3 end = RaidManeuver.crossfire(start, threat, guard, p -> true);
            check(end != null && (end.z - start.z) * sign < 0, "complement guard side");
            Vec3 lane = guard.subtract(threat).normalize();
            check(end.subtract(threat).normalize().dot(lane) < start.subtract(threat).normalize().dot(lane),
                    "larger angular separation at enemy");
            check(RaidSquad.nonFrontal(end.subtract(start), new Vec3(1, 0, 0)), "checked lateral move");
            Vec3 closer = RaidManeuver.crossfire(start, threat, guard, p -> Math.abs(p.z - start.z) <= 3);
            check(closer != null && Math.abs(closer.z - start.z) == 3, "shorter open lane");
        }
        int[] probes = {0};
        check(RaidManeuver.crossfire(start, threat, start, p -> { probes[0]++; return false; }) == null
                && probes[0] == 6, "bounded failed crossfire");
        check(RaidManeuver.crossfire(start, threat, threat.add(8, 0, 0), p -> true) == null,
                "never close an existing opposite angle");

        var board = new RaidOrders();
        UUID a = new UUID(0, 1), b = new UUID(0, 2);
        board.report(a, threat.add(-.5, 0, 0), 50);
        board.report(a, threat, 51);
        board.report(b, start, 52);
        var sample = board.recentIntel(a, 53);
        check(threat.add(3, 0, 0).equals(RaidManeuver.cutoff(start, threat, sample, 53, p -> true)),
                "project only the assigned player and cap the lead");
        check(threat.equals(RaidManeuver.cutoff(start, threat, sample, 72, p -> true)), "stale report");
        check(threat.equals(RaidManeuver.cutoff(start, threat, board.recentIntel(b, 53), 53, p -> true)),
                "unrelated cover cannot redirect the guard");
        check(threat.equals(RaidManeuver.cutoff(start, threat, sample, 53, p -> false)), "blocked exits");
        var side = RaidManeuver.cutoff(start, threat, sample, 53, p -> p.z < threat.z);
        check(side.z < threat.z && side.x == threat.x, "blocked heading tries a side exit");
    }

    private static void windows() {
        check(!RaidManeuver.canPush(true, 100, false, -1, 0), "unfired gun");
        check(RaidManeuver.canPush(true, 100, false, 10, 20), "recent confirmed guard shot");
        check(!RaidManeuver.canPush(true, 100, false, 10, 21), "expired covering fire");
        check(!RaidManeuver.canPush(true, 100, false, 23, 21), "future shot");
        check(RaidManeuver.canPush(true, 100, true, -1, 21), "confirmed enemy reload alone");
        check(!RaidManeuver.canPush(false, 100, true, 20, 21), "actor cannot advance");
        check(!RaidManeuver.canPush(true, 9, true, 20, 21), "already close");
    }

    private static void sweep() {
        Vec3 start = new Vec3(4, 68, 8), origin = start.add(10, 0, 0), heading = new Vec3(1, 0, 0);
        var search = new RaidInvestigation();
        var guard = new RaidInvestigation();
        var pairs = new RaidPairs();
        var a = new RaidPairs.Member(new UUID(1, 1), BotRole.BLACK_DIV, start);
        var b = new RaidPairs.Member(new UUID(1, 2), BotRole.BLACK_DIV_ELITE, start.add(0, 0, 2));
        pairs.form("hold", List.of(a, b));
        check(b.id().equals(pairs.partner(a.id())), "paired guard");
        search.offerSearch(origin, heading, 5, 80, pairs.duty(a.id()));
        guard.offerSearch(origin, heading, 5, 80, pairs.duty(b.id()));
        check(guard.searching(5) && search.searching(5), "both hold an active search");
        check(origin.equals(search.next(start, 1, 6, p -> true, p -> false, 40)), "inspect origin");
        Vec3 exit = guard.next(start, 2, 6, p -> true, p -> false, 40, (p, o) -> o.equals(origin) && p.z < o.z);
        check(exit != null && exit.x > origin.x && exit.z < origin.z, "seal visible exit");
        check(guard.watch(6) == null, "do not stop while moving");
        check(guard.next(exit, 2, 7, p -> true, p -> false, 40) == null
                && origin.equals(guard.watch(8)), "face the shared clue on arrival");
        pairs.leave(a.id());
        guard.assign(pairs.duty(b.id()));
        check(pairs.partner(b.id()) == null && guard.watch(9) == null
                && origin.equals(guard.next(exit, 2, 9, p -> true, p -> false, 40)), "relieve fallen searcher");
        check(!guard.searching(85) && guard.next(exit, 2, 85, p -> true, p -> false, 40) == null,
                "relief preserves expiry");

        guard.offerSearch(origin, heading, 90, 100, HOLD);
        int[] probes = {0};
        Vec3 fallback = guard.next(start, 2, 91, p -> true, p -> false, 40,
                (p, o) -> { probes[0]++; return false; });
        check(origin.equals(fallback) && probes[0] == 4, "blocked exits restore normal sweep");
        guard.next(origin, 2, 92, p -> true, p -> false, 40);
        check(guard.watch(93) == null, "fallback does not hold a blocked angle");
        guard.offerSearch(origin, heading, 200, 80, HOLD);
        check(guard.next(origin.add(4, 0, 3), 2, 201, p -> true, p -> false, 40) == null
                && origin.equals(guard.watch(201)), "already on exit");
        guard.offer(RaidInvestigation.Event.LOSS, start, 202);
        guard.assign(HOLD);
        check(!guard.searching(202) && guard.watch(202) == null
                && start.equals(guard.next(origin, 2, 203, p -> true, p -> false)),
                "casualty takes precedence over exit watch");
    }
}
