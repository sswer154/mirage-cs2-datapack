package com.sandrone.cs2ai;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

final class RaidRoamRegression {
    private static final Predicate<Vec3> OPEN = point -> false;
    private static final Vec3 START = new Vec3(.5, 68, 47.5);
    private static final AABB DECK = new AABB(-21, 68, 8, 19, 76, 103);

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    static void verify() {
        coverage();
        scheduling();
        progress();
        System.out.println("Raid roam regression passed (zone, decks, stagger, interruptions, blocked destinations)");
    }

    private static void coverage() {
        var random = RandomSource.create(1155);
        var roam = new RaidRoam();
        Vec3 feet = START;
        Set<Double> floors = new HashSet<>();
        boolean far = false, bow = false, stern = false, left = false, right = false;
        for (int now = 0; now < 1000; now += 5) {
            var point = roam.next(DECK, feet, 0, now, random, OPEN, p -> {
                check(DECK.contains(p), "probed outside zone");
                return p.y == 68 || p.y == 72;
            });
            check(point != null && !RaidInvestigation.arrived(feet, point), "choose again on arrival");
            floors.add(point.y);
            far |= feet.distanceTo(point) > 28;
            bow |= point.z < 18;
            stern |= point.z > 93;
            left |= point.x < -16;
            right |= point.x > 14;
            feet = point;
        }
        check(floors.equals(Set.of(68d, 72d)) && far && bow && stern && left && right,
                "full zone and both floors beyond one navigation query");
        check(roam.next(null, feet, 0, 1000, random, OPEN, p -> true) == null && roam.goal() == null,
                "missing bounds disable roaming");
        var engine = new AABB(-18, 56, -39, 19, 76, 7);
        floors.clear();
        feet = new Vec3(0, 68, -20);
        for (int now = 1010; now < 2010; now += 5) {
            feet = roam.next(engine, feet, 0, now, random, OPEN, p -> p.y == 60 || p.y == 64 || p.y == 68);
            check(feet != null && engine.contains(feet), "engine room bounds");
            floors.add(feet.y);
        }
        check(floors.equals(Set.of(60d, 64d, 68d)), "all three engine decks");
    }

    private static void scheduling() {
        var random = RandomSource.create(123);
        var probes = new AtomicInteger();
        Predicate<Vec3> solid = p -> { probes.incrementAndGet(); return false; };
        var bots = new RaidRoam[5];
        for (int id = 0; id < bots.length; id++) bots[id] = new RaidRoam();
        for (int now = 0; now < 15; now++) {
            probes.set(0);
            for (int id = 0; id < bots.length; id++) {
                check(bots[id].next(DECK, START, id, now, random, OPEN, solid) == null, "solid zone");
                int spent = probes.get();
                bots[id].next(DECK, START, id, now, random, OPEN, solid);
                check(spent == probes.get(), "duplicate call repeated probes");
            }
            check(probes.get() > 0 && probes.get() <= 20, "stagger failed or exceeded sample budget");
        }
    }

    private static void progress() {
        var random = RandomSource.create(456);
        var roam = new RaidRoam();
        var shaft = new AABB(0, 68, 47, 1, 76, 48);
        Vec3 upper = START.add(0, 4, 0);
        Predicate<Vec3> decks = p -> p.equals(START) || p.equals(upper);
        check(upper.equals(roam.next(shaft, START, 0, 0, random, OPEN, decks)), "same XZ, different floor");
        for (int now = 1; now < 75; now++) {
            check(upper.equals(roam.next(shaft, START, 0, now, random, OPEN, decks)), "stable while approaching");
        }
        check(roam.next(shaft, START, 0, 75, random, OPEN, decks) == null, "idle timeout");
        check(roam.next(shaft, START, 0, 80, random, OPEN, decks) == null, "avoid stalled destination");
        check(upper.equals(roam.next(shaft, START, 0, 175, random, OPEN, decks)), "retry after cooldown");
        check(roam.next(shaft, START, 0, 176, random, upper::equals, decks) == null, "path rejection");
        roam.reset();
        check(upper.equals(roam.next(shaft, START, 0, 180, random, OPEN, decks)), "fresh idle period");
        check(roam.next(shaft, START, 0, 185, random, OPEN, p -> false) == null, "dynamic obstruction");
        Vec3 other = roam.next(DECK, START, 0, 190, random, OPEN, p -> p.y == 68);
        check(other != null && !other.equals(upper) && other.equals(roam.goal()), "new destination");
        roam.reset();
        check(roam.goal() == null, "combat interrupted roaming");

        // Oscillation clears the stationary timer but must not keep an unreachable goal forever.
        var step = START.add(0, 2, 0);
        for (int now = 200; now < 340; now++) {
            var goal = roam.next(shaft, (now & 1) == 0 ? step : START, 0, now, random, OPEN, upper::equals);
            check(upper.equals(goal), "allow bounded detour");
        }
        check(roam.next(shaft, step, 0, 340, random, OPEN, upper::equals) == null, "detour timeout");
    }
}
