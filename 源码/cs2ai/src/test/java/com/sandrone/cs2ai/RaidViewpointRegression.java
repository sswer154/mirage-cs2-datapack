package com.sandrone.cs2ai;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import net.minecraft.world.phys.Vec3;

final class RaidViewpointRegression {
    private static final Vec3 FEET = new Vec3(-4.5, 72, .5);
    private static final Vec3 EXIT = new Vec3(3.5, 72, -6.5);
    private static final Predicate<Vec3> CLEAR = p -> true;
    private static final Predicate<Vec3> FREE = p -> false;
    private static final BiPredicate<Vec3, Vec3> VISIBLE = (eye, exit) -> true;

    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }

    static void verify() {
        var view = new RaidViewpoint();
        var squad = new RaidSquad();
        var self = new UUID(0, 1);
        var peer = new UUID(0, 2);
        var busy = FEET.add(1, 0, 0);
        var rejected = FEET.add(-1, 0, 0);
        var usable = FEET.add(0, 0, -1);
        squad.reserve(self, FEET);
        squad.reserve(peer, busy);
        Predicate<Vec3> unavailable = p -> p.equals(rejected) || squad.occupied(self, p);
        Predicate<Vec3> deck = p -> p.z <= FEET.z;
        BiPredicate<Vec3, Vec3> ray = (eye, end) -> {
            check(eye.y == FEET.y + 1.6 && end.equals(EXIT.add(0, 1.2, 0)), "eye to predicted torso");
            return !eye.equals(FEET.add(0, 1.6, 0));
        };
        check(usable.equals(view.next(FEET, 1.6, EXIT, 10, false, deck, unavailable, ray)),
                "ignore reserved, rejected and outside positions");
        check(usable.equals(view.next(FEET, 1.6, EXIT, 11, false, deck, unavailable, ray)), "stable destination");
        squad.reserve(peer, usable);
        check(view.next(FEET, 1.6, EXIT, 12, false, deck, unavailable, ray) == null, "reservation invalidates cache");
        view.reset();
        check(FEET.equals(view.next(FEET, 1.6, EXIT, 13, true, deck, unavailable, VISIBLE)),
                "hold existing clear line, ignore own reservation");
        check(view.next(FEET, 1.6, EXIT, 14, true, deck, unavailable, (a, b) -> false) == null,
                "new obstruction or smoke invalidates cached ray");

        view.reset();
        var far = FEET.add(3, 0, 0);
        BiPredicate<Vec3, Vec3> farOnly = (eye, end) -> eye.equals(far.add(0, 1.6, 0));
        check(view.next(FEET, 1.6, EXIT, 20, false, p -> p.x != busy.x, FREE, farOnly) == null,
                "no jump through wall to disconnected destination");
        check(far.equals(view.next(FEET, 1.6, EXIT, 30, false, CLEAR, FREE, farOnly)), "mobile adjustment");
        check(view.next(FEET, 1.6, EXIT, 31, false, CLEAR, far::equals, farOnly) == null,
                "navigation rejection invalidates cache");
        check(view.next(FEET, 1.6, EXIT, 32, true, CLEAR, FREE, farOnly) == null, "hold stays near post");
        var close = FEET.add(2, 0, 0);
        check(close.equals(view.next(FEET, 1.6, EXIT, 42, true, CLEAR, FREE,
                (eye, end) -> eye.x >= close.x)), "short move for view");
        check(view.next(close, 1.6, EXIT, 52, true, CLEAR, FREE, farOnly) == null,
                "repeated adjustments cannot drag the guard away");
        check(view.next(close, 1.6, null, 53, true, CLEAR, FREE, VISIBLE) == null, "no observation");

        var calls = new AtomicInteger();
        Predicate<Vec3> inspect = p -> {
            calls.incrementAndGet();
            return true;
        };
        check(view.next(FEET, 1.6, EXIT, 60, false, inspect, FREE, (a, b) -> false) == null, "no viewpoint");
        int budget = calls.get();
        check(budget > 1 && budget <= 42, "bounded search");
        check(view.next(FEET, 1.6, EXIT, 61, false, inspect, FREE, VISIBLE) == null
                && calls.get() == budget, "miss cooldown");
        check(FEET.equals(view.next(FEET, 1.6, EXIT, 70, false, inspect, FREE, VISIBLE)), "retry after miss");
        check(view.next(FEET.add(0, 4, 0), 1.6, EXIT, 71, false, CLEAR, FREE, VISIBLE) == null,
                "discard cached point on another floor");
        view.reset();
        var corner = FEET.add(1, 0, 1);
        check(view.next(FEET, 1.6, EXIT, 72, false, Set.of(FEET, corner)::contains, FREE,
                (eye, end) -> eye.x == corner.x && eye.z == corner.z) == null, "no diagonal corner cuts");
        view.reset();
        check(far.equals(view.next(FEET.add(.1, .2, -.1), 1.6, EXIT, 73, false, CLEAR, FREE, farOnly)),
                "negative coordinates and partial steps still yield grounded cell centres");
        check(view.next(FEET, 1.6, EXIT, 74, false, p -> !p.equals(far), FREE, farOnly) == null,
                "new hazard invalidates cached position");
    }
}
