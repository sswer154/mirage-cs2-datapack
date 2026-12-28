package com.sandrone.cs2ai;

import com.sandrone.cs2ai.RaidPerception.Environment;
import com.sandrone.cs2ai.RaidPerception.Posture;
import com.sandrone.cs2ai.RaidPerception.Weather;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

final class RaidPerceptionRegression {
    private static final UUID A = new UUID(0, 0), B = new UUID(0, 1);
    private static final Vec3 ORIGIN = new Vec3(0, 1.62, 0);
    private static final AABB BOX = new AABB(-.30, 0, 19.7, .30, 1.80, 20.3);
    private static final Vec3 EYE = new Vec3(0, 1.62, 20);
    private static final Environment CLEAR = new Environment(15, Posture.STANDING, false, Weather.CLEAR, 0, false);

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static void near(double actual, double expected) {
        check(Math.abs(actual - expected) < 1.e-6, "expected " + expected + ", got " + actual);
    }

    private static int detect(int part, Environment e, BotRole role) {
        var vision = new RaidPerception();
        Vec3 point = part == 1 ? EYE : RaidPerception.extra(BOX, ORIGIN, part);
        for (int now = 1; now <= 80; now++) {
            var frame = vision.observe(A, Math.max(0, part - 2), now, role, 400, true, false,
                    BOX, EYE.y, ORIGIN, point::equals, () -> e);
            if (frame.confirmed()) return now;
        }
        throw new AssertionError("part " + part + " did not accumulate");
    }

    private static void samples() {
        // Include prone-size AABBs and diagonal rays. No part can extend the hit box.
        for (var origin : new Vec3[]{ORIGIN, BOX.getCenter(), new Vec3(20, 1.6, 40)}) {
            for (var box : new AABB[]{BOX, new AABB(-.3, 0, 19.7, .3, .6, 20.3)}) {
                for (int part = 2; part <= 10; ++part) {
                    check(box.contains(RaidPerception.extra(box, origin, part)), "outside body " + part);
                }
            }
        }
        int[] rays = {0};
        var open = RaidPerception.probe(BOX, EYE.y, ORIGIN, -1, 0, p -> { rays[0]++; return true; });
        check(rays[0] == 2 && open.mask() == 3, "skip optional rays in open");
        for (int part = 2; part <= 10; ++part) {
            var point = RaidPerception.extra(BOX, ORIGIN, part);
            var vision = new RaidPerception();
            int firstVisible = 0;
            for (int tick = 1; tick <= 22; tick++) {
                rays[0] = 0;
                var frame = vision.observe(A, 4, tick, BotRole.ROGUE, 400, true, false, BOX, EYE.y,
                        ORIGIN, p -> { rays[0]++; return p.equals(point); }, () -> CLEAR);
                check(rays[0] <= 5, "ray budget");
                if (frame.mask() != 0 && firstVisible == 0) firstVisible = tick;
                if (firstVisible != 0) check(frame.mask() == 1 << part, "lost narrow opening " + part);
            }
            check(firstVisible > 0 && firstVisible <= 5, "starved probe " + part);
            var frame = vision.current(A, 22);
            check(frame != null && point.equals(frame.choose(AimEscalation.Stage.CHEST,
                    BOX.getCenter(), point::equals)), "waited at blocked chest " + part);
            var blocked = vision.observe(A, 4, 23, BotRole.ROGUE, 400, true, true, BOX, EYE.y,
                    ORIGIN, p -> false, () -> { throw new AssertionError("read behind wall"); });
            check(!blocked.confirmed() && vision.current(A, 23) == null, "stale shot through smoke or cover");
        }
        int arm = detect(3, CLEAR, BotRole.ROGUE), leg = detect(5, CLEAR, BotRole.ROGUE);
        check(detect(1, CLEAR, BotRole.ROGUE) < arm && arm < leg && leg < detect(7, CLEAR, BotRole.ROGUE),
                "exposure weights");
    }

    private static void selection() {
        var vision = new RaidPerception();
        var head = vision.observe(A, 0, 5, BotRole.WEDGE, 64, false, false, BOX, EYE.y, ORIGIN, EYE::equals,
                () -> { throw new AssertionError("close contact should skip weather"); });
        check(head.confirmed() && head.mask() == 2, "instant close sight");
        var hand = RaidPerception.extra(BOX, ORIGIN, 7);
        var shadow = new Environment(0, Posture.CRAWLING, true, Weather.THUNDER, 0, false);
        var partial = new RaidPerception();
        for (int tick = 1; tick <= 8; tick++) {
            var rear = partial.observe(A, 5, tick, BotRole.ROGUE, 64, false, false, BOX, EYE.y, ORIGIN,
                    hand::equals, () -> shadow);
            check(rear.mask() == 0, "no peripheral recognition from a hidden fingertip");
        }
        var front = partial.observe(A, 5, 9, BotRole.ROGUE, 64, true, false, BOX, EYE.y,
                ORIGIN, hand::equals, () -> shadow);
        check(front.mask() != 0 && !front.confirmed(), "a close fingertip in the cone still needs exposure");
        check(RaidPerception.Frame.warning(hand, ORIGIN, EYE, ORIGIN::equals).equals(ORIGIN)
                && RaidPerception.Frame.warning(hand, ORIGIN, EYE, EYE::equals).equals(EYE)
                && RaidPerception.Frame.warning(hand, ORIGIN, EYE, p -> false) == null,
                "warning checks opposite side and overhead without falling back to a damaging shot");
        var leg = RaidPerception.extra(BOX, ORIGIN, 5);
        check(head.choose(AimEscalation.Stage.LIMB, leg, EYE::equals).equals(EYE), "head only at low aim");
        check(head.choose(AimEscalation.Stage.AIR, leg, EYE::equals).equals(leg), "intentional miss");
        check(vision.current(A, 6) == null, "old frame not authorized");
        var chest = vision.observe(A, 0, 6, BotRole.WEDGE, 400, false, true, BOX, EYE.y, ORIGIN,
                BOX.getCenter()::equals, () -> { throw new AssertionError("continuous sight"); });
        check(chest.confirmed() && chest.choose(AimEscalation.Stage.HEAD, EYE,
                BOX.getCenter()::equals).equals(BOX.getCenter()), "head occluded at high aim");
        var other = vision.observe(B, 0, 6, BotRole.WEDGE, 400, false, false, BOX, EYE.y, ORIGIN,
                p -> { throw new AssertionError("rays outside FOV"); }, () -> CLEAR);
        check(!other.confirmed() && vision.current(A, 6) == chest, "personal tracks are independent");
        vision.forget(A);
        check(vision.current(A, 6) == null, "remove departed player");
        Predicate<Vec3> open = p -> true;
        for (int i = 0; i < 10; ++i) {
            check(!vision.observe(B, 0, 7, BotRole.ROGUE, 400, true, false, BOX, EYE.y, ORIGIN,
                    open, () -> CLEAR).confirmed(), "duplicate gain in one tick");
        }
        vision.prune(51);
        check(!vision.observe(B, 0, 51, BotRole.ROGUE, 400, true, false, BOX, EYE.y, ORIGIN,
                open, () -> CLEAR).confirmed(), "stale target");
        vision.clear();
        check(vision.current(B, 51) == null, "clear on suspension");
    }

    private static void environment() {
        double half = .6f / 2;
        var centered = new AABB(.67 - half, 166, 20.5 - half, .67 + half, 167.8, 20.5 + half);
        check(RaidPerception.touchesLeaves(centered, 166, 167,
                        p -> p.getX() == 1 && p.getY() == 166 && p.getZ() == 20)
                && !RaidPerception.touchesLeaves(centered, 166, 167, p -> p.getX() == 2),
                "leaf on center row of float-width silhouette, bounded neighborhood");
        check(RaidPerception.weather(true, false, true, true) == Weather.CLEAR
                && RaidPerception.weather(true, true, true, true) == Weather.SNOW
                && RaidPerception.weather(false, false, true, true) == Weather.THUNDER
                && RaidPerception.weather(false, false, true, false) == Weather.RAIN,
                "client-local weather replaces overworld precipitation");
        for (var role : BotRole.values()) {
            boolean elite = role == BotRole.BLACK_DIV_ELITE || role == BotRole.WEDGE;
            near(CLEAR.visibility(role, 0), 1);
            near(CLEAR.visibility(role, 3), 1.2);
            near(new Environment(15, Posture.CROUCHING, false, Weather.CLEAR, 0, false)
                    .visibility(role, 0), elite ? .90 : .75);
            near(new Environment(15, Posture.CRAWLING, false, Weather.CLEAR, 0, false)
                    .visibility(role, 0), elite ? .75 : .55);
            near(new Environment(15, Posture.SPRINTING, false, Weather.CLEAR, 0, false)
                    .visibility(role, 0), elite ? 1.50 : 1.40);
            near(new Environment(15, Posture.STANDING, true, Weather.CLEAR, 0, false)
                    .visibility(role, 0), elite ? .80 : .60);
            near(new Environment(15, Posture.STANDING, false, Weather.SNOW, 0, false)
                    .visibility(role, 0), elite ? 1 : .90);
            near(new Environment(15, Posture.STANDING, false, Weather.SNOW, 1, false)
                    .visibility(role, 0), elite ? .90 : .70);
            var dark = new Environment(0, Posture.STANDING, false, Weather.CLEAR, 0, false);
            int brightTicks = detect(3, CLEAR, role);
            int darkTicks = detect(3, dark, role);
            check(role.blackFox() ? brightTicks == darkTicks : brightTicks < darkTicks, "dark vision " + role);
            var hidden = new Environment(0, Posture.CRAWLING, true, Weather.THUNDER, 0, false);
            var shot = new Environment(0, Posture.CRAWLING, true, Weather.THUNDER, 0, true);
            check(detect(9, hidden, role) > detect(9, shot, role), "muzzle flash reveals moving silhouette");
            check(detect(3, new Environment(15, Posture.CROUCHING, true, Weather.RAIN, 0, false), role)
                    > brightTicks, "rain, crouching and grass");
        }
    }

    static void verify() {
        samples();
        selection();
        environment();
        System.out.println("RaidPerceptionRegression passed (11 parts, bounded probes, cover, posture and storm)");
    }
}
