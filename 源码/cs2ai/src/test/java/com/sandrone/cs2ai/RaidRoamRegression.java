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
        patrol();
        coverage();
        scheduling();
        progress();
        wedgeExclusion();
        smokeSeal();
        System.out.println("Raid roam regression passed (zone, decks, stagger, interruptions, blocked destinations)");
    }

    private static void smokeSeal() {
        var roam = new RaidRoam();
        Vec3 post = START.add(9, 0, 0);
        var random = RandomSource.create(229);
        roam.opening(java.util.List.of(post));
        check(post.equals(roam.smokePost(START, 1, false, post::equals)) && roam.goal() == null,
                "covered opening is a watch direction, not a movement goal");
        check(roam.openingPending() && roam.smokePost(START, 2, true, OPEN) == null,
                "release a cleared post on the next tick");
        for (int tick = 2; tick < 202; tick++) {
            // The post itself is clear, but the only corridor to it is sealed for longer than stall detection.
            check(roam.smokePost(START, tick, true, OPEN) == null, "clear endpoint");
            check(post.equals(roam.next(DECK, START, 0, tick, random, OPEN, p -> true, p -> true, true)),
                    "no collision recovery during smoke watch");
        }
        check(post.equals(roam.smokePost(START, 202, true, post::equals)), "bank expands onto the post");
        check(roam.next(DECK, post, 0, 203, random, OPEN, p -> true, p -> true, true) == null
                && !roam.openingPending() && roam.dwelling(204), "arrival consumes the post once");
    }

    private static void patrol() {
        var roam = new RaidRoam();
        var random = RandomSource.create(1186);
        var first = roam.next(DECK, START, 0, 1, random, OPEN, p -> true, p -> true);
        check(first != null && first.y == START.y && DECK.contains(first) && first.distanceTo(START) < 13,
                "immediate same-deck move on alarm outside the normal sample slot");
        check(first.equals(roam.next(DECK, START, 0, 2, random, OPEN, p -> true, p -> true)), "hold leg");
        var next = roam.next(DECK, first, 0, 5, random, OPEN, p -> true, p -> true);
        check(next != null && !next.equals(first), "rotate on arrival");
        var count = new AtomicInteger();
        var blocked = new RaidRoam();
        check(blocked.next(DECK, START, 0, 1, random, OPEN, p -> {
            count.incrementAndGet();
            return false;
        }, p -> true) == null && count.get() <= 20, "alarm probes stay bounded");
        var state = new RaidPatrol();
        for (int i = 0; i < 99; i++) check(!state.lost(true, false), "wait for lost sight");
        check(!state.lost(true, true), "real contact refreshes the timer");
        for (int i = 0; i < 99; i++) check(!state.lost(true, false), "heard reports cannot refresh sight");
        check(state.lost(true, false), "return to patrol after five seconds");
        check(state.lost(true, false), "deferred return after committed treatment");
        state.reset();
        check(!state.lost(true, false) && !state.lost(false, false), "a new contact has its own timer");
        for (int i = 0; i < 199; i++) check(!state.lost(true, false, 200), "blackfox 10s hot memory");
        check(state.lost(true, false, 200), "blackfox hot memory expires at 200 ticks");

        var anchored = new RaidRoam();
        var anchors = java.util.List.of(new Vec3(10.5, 68, 40.5), new Vec3(-10.5, 68, 60.5));
        anchored.setAnchors(anchors);
        var chosen = anchored.next(DECK, START, 1, 1, random, OPEN, p -> true, p -> false, true);
        check(chosen != null && anchors.contains(chosen), "anchors bypass localSight to patrol across rooms");
        check(anchored.next(DECK, chosen, 1, 6, random, OPEN, p -> true, p -> false, true) == null
                && anchored.dwelling(10), "paced roam dwells on arrival");
        check(!anchored.dwelling(100), "paced roam dwell expires");
        check(anchored.goal() == null, "arrived patrol no longer owns a movement goal");
        anchored.reset();
        check(!anchored.dwelling(10) && anchored.goal() == null, "contact releases a stationary patrol");
        var longRoute = new RaidRoam();
        var route = java.util.stream.IntStream.range(0, 20).mapToObj(i -> new Vec3(7.5, 68, 20.5 + i)).toList();
        longRoute.setAnchors(route);
        var startAnchor = longRoute.next(DECK, START, 1, 1, random, OPEN, route::contains, p -> false, true);
        var valid = route.get((route.indexOf(startAnchor) + 11) % route.size());
        check(startAnchor != null && longRoute.next(DECK, START, 1, 4, random, OPEN, valid::equals, p -> false, true) == null,
                "first window after blocked goal is bounded");
        check(valid.equals(longRoute.next(DECK, START, 1, 9, random, OPEN, valid::equals, p -> false, true)),
                "unreachable first eight anchors do not hide the rest of the route");

        var gun = new Object();
        var target = new Object();
        var step = START.add(.1, 0, 0);
        state.walking(1, START, gun);
        check(!state.engage(2, START, gun, target), "no stationary shortcut");
        state.walking(3, START, gun);
        check(!state.engage(5, step, gun, target), "pause");
        state.walking(6, START, gun);
        check(!state.engage(7, step, new Object(), target), "weapon switch");
        state.walking(8, START, gun);
        check(!state.engage(9, step, gun, null), "no sight");
        state.walking(10, START, gun);
        check(state.engage(11, step, gun, target) && state.engage(12, step, gun, target), "turn and retry");
        check(!state.engage(13, step, gun, new Object()), "no transfer to another target");
        state.walking(14, START, gun);
        state.clearAim();
        check(!state.engage(15, step, gun, target), "interrupt");
        state.walking(16, START, gun);
        for (int i = 17; i < 57; i++) check(state.engage(i, step, gun, target), "bounded weapon retry");
        check(!state.engage(57, step, gun, target), "return to tactics on repeated failure");
        for (boolean fast : new boolean[]{false, true}) {
            var aim = new AimEscalation();
            aim.tick(target, 1, false, fast, 8, true);
            aim.preAimed(1);
            check(!aim.ready(1), "team reports cannot fire");
            aim.tick(target, 2, true, fast, 8, true);
            check(!aim.ready(2), "ordinary reaction remains");
            aim.preAimed(2);
            check(aim.ready(2) && aim.stage() == AimEscalation.Stage.LIMB, "aimed patrol shot on sight");
            aim.tick(target, 3, false, fast, 8, true);
            aim.preAimed(3);
            check(!aim.ready(3), "no continued authority without sight");
            aim.tick(target, 4, true, fast, 8, false);
            aim.preAimed(4);
            check(!aim.ready(4), "legacy expedition unaffected");
        }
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

    private static void wedgeExclusion() {
        for (var off : java.util.List.of(net.minecraft.core.BlockPos.ZERO, new net.minecraft.core.BlockPos(1028, -19, -2912))) {
            var zone = AABB.encapsulatingFullBlocks(off.offset(-21, 80, 33), off.offset(21, 87, 85));
            var excluded = java.util.List.of(
                    AABB.encapsulatingFullBlocks(off.offset(10, 80, 36), off.offset(12, 83, 71)),
                    AABB.encapsulatingFullBlocks(off.offset(10, 80, 33), off.offset(21, 83, 36)));
            Predicate<Vec3> inExcluded = p -> excluded.stream().anyMatch(box -> box.contains(p));
            var corridorAnchor = new Vec3(off.getX() + 11.5, off.getY() + 80.0, off.getZ() + 46.5);
            var gymAnchor = new Vec3(off.getX() + 0.5, off.getY() + 80.0, off.getZ() + 50.5);
            var sideAnchor = new Vec3(off.getX() + 5.5, off.getY() + 80.0, off.getZ() + 54.5);
            var diningAnchor = new Vec3(off.getX() + 10.5, off.getY() + 80.0, off.getZ() + 76.5);
            var random = RandomSource.create(1291);

            // Anchored & random probes never enter the excluded corridor or foyer.
            var anchored = new RaidRoam();
            anchored.setAnchors(java.util.List.of(corridorAnchor, gymAnchor, sideAnchor, diningAnchor));
            Vec3 feet = gymAnchor;
            int anchoredPicks = 0;
            for (int tick = 0; tick < 2000; tick++) {
                var picked = anchored.next(zone, feet, 0, tick, random, inExcluded, p -> p.y == off.getY() + 80.0, p -> false, true);
                if (picked != null) {
                    check(!inExcluded.test(picked), "anchored roam picked excluded " + picked);
                    feet = picked;
                    anchoredPicks++;
                }
            }
            check(anchoredPicks >= 20, "anchored roam exercised enough picks: " + anchoredPicks);
            var freeRoam = new RaidRoam();
            feet = gymAnchor;
            for (int tick = 0; tick < 1200; tick += 5) {
                var picked = freeRoam.next(zone, feet, 0, tick, random, inExcluded, p -> p.y == off.getY() + 80.0, p -> true, false);
                check(picked != null && !inExcluded.test(picked), "random roam picked excluded " + picked);
                feet = picked;
            }

            // Stale active goal inside the excluded corridor is immediately discarded.
            var stale = new RaidRoam();
            stale.setAnchors(java.util.List.of(corridorAnchor));
            check(corridorAnchor.equals(stale.next(zone, gymAnchor, 0, 0, random, OPEN, p -> true, p -> false, true)),
                    "seed stale corridor goal");
            stale.setAnchors(java.util.List.of(corridorAnchor, sideAnchor));
            var redirected = stale.next(zone, gymAnchor, 0, 5, random, inExcluded, p -> true, p -> false, true);
            check(redirected != null && !inExcluded.test(redirected) && redirected.equals(sideAnchor),
                    "stale corridor goal rejected immediately");

            // Post-combat disengage inside the corridor picks an inner destination outside.
            var insideCorridor = new Vec3(off.getX() + 11.5, off.getY() + 80.0, off.getZ() + 44.5);
            var retreatRoam = new RaidRoam();
            retreatRoam.setAnchors(java.util.List.of(corridorAnchor, sideAnchor));
            var exit = retreatRoam.next(zone, insideCorridor, 0, 0, random, inExcluded, p -> true, p -> false, true);
            check(exit != null && !inExcluded.test(exit), "disengage inside corridor exits inward");

            // Strict RaidRoute rejects corridor goals, corridor relays and corridor side detours.
            var route = new RaidRoute();
            Predicate<Vec3> strictInside = p -> zone.contains(p) && !inExcluded.test(p);
            check(route.next(gymAnchor, corridorAnchor, 1, 5, strictInside, inExcluded, () -> true, p -> p) == null,
                    "route rejects corridor goal");
            var farDining = new Vec3(off.getX() + 10.5, off.getY() + 80.0, off.getZ() + 76.5);
            check(route.next(gymAnchor, farDining, 2, 5, strictInside, inExcluded, () -> true, p -> corridorAnchor) == null,
                    "route rejects corridor relay and side detour");
        }
    }
}
