package com.sandrone.cs2ai;

import com.google.gson.JsonObject;
import java.util.List;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

public final class FoxOrdersRegression {
    private static final Vec3 LOOK = new Vec3(0, 0, -1);
    private static final UUID A = new UUID(1, 1), B = new UUID(2, 2), PLAYER = new UUID(3, 3);

    private static void check(boolean ok, String name) {
        if (!ok) throw new AssertionError(name);
    }

    private static void pursuit() {
        var board = new RaidOrders();
        var orders = board.fox;
        for (int i = 0; i <= 14; i++) {
            var feet = new Vec3(0, 0, 7 + .25 * i);
            orders.see(PLAYER, feet, Vec3.ZERO, LOOK, true, i);
            orders.see(PLAYER, feet, feet.add(0, 0, 3), LOOK, true, i);
            check(orders.assault(PLAYER, i) == (i == 14), "outward evidence " + i);
        }
        check(!board.retaliate(PLAYER, 14) && board.recentIntel(PLAYER, 14) == null, "no acquisition or retaliation");
        check(!orders.assault(A, 20) && !new RaidOrders().fox.assault(PLAYER, 20), "zone and target isolation");
        check(orders.assault(PLAYER, 1613) && !orders.assault(PLAYER, 1614), "80 second absolute deadline");
        orders.see(PLAYER, new Vec3(0, 0, 13), Vec3.ZERO, LOOK, false, 21);
        check(!orders.assault(PLAYER, 21) && orders.facing(PLAYER, new Vec3(0, 0, 13), 21) == null, "exit");
        for (int i = 30; i <= 48; i++) orders.see(PLAYER, new Vec3(0, 0, 4 + i * .3), Vec3.ZERO, LOOK, true, i);
        check(orders.assault(PLAYER, 48), "new encounter");
        board.forget(PLAYER);
        check(!orders.assault(PLAYER, 49), "disconnect");
        for (int kind = 0; kind < 6; ++kind) {
            var sample = new FoxOrders();
            for (int t = 0; t < 80; t++) {
                var feet = switch (kind) {
                    case 0 -> new Vec3(0, 0, 5);
                    case 1 -> new Vec3(t * .25, 0, 12);
                    case 2 -> new Vec3(0, 0, 60 - t * .3);
                    case 3 -> new Vec3(0, 0, 10 + (t % 2) * .4);
                    case 4 -> new Vec3(0, 0, 10 + t);
                    default -> new Vec3(0, 0, 10 + t * .25);
                };
                var observer = switch (kind) {
                    case 0 -> new Vec3(0, 0, -t);
                    case 1 -> new Vec3(t * .25, 0, 0);
                    default -> Vec3.ZERO;
                };
                int tick = kind == 5 ? t * 2 : t;
                sample.see(PLAYER, feet, observer, LOOK, true, tick);
                check(!sample.assault(PLAYER, tick), "no false pursuit " + kind + " step " + t);
            }
        }
    }

    private static void pressure() {
        var orders = new FoxOrders();
        var feet = new Vec3(0, 0, 9);
        check(!orders.press(A, PLAYER, 10, true), "no blind grant");
        orders.see(PLAYER, feet, Vec3.ZERO, LOOK, true, 10);
        check(orders.press(A, PLAYER, 10, true), "first pusher");
        check(orders.press(A, PLAYER, 49, false) && !orders.press(B, PLAYER, 49, true), "one per zone");
        check(!orders.press(A, PLAYER, 50, true), "burst expiry");
        orders.see(PLAYER, feet, Vec3.ZERO, LOOK, true, 89);
        check(!orders.press(B, PLAYER, 89, true), "cooldown");
        orders.see(PLAYER, feet, Vec3.ZERO, LOOK, true, 90);
        check(orders.press(B, PLAYER, 90, true), "rotation");
        orders.forget(PLAYER);
        check(!orders.pressing(B, PLAYER, 91), "release on departure");
        orders.see(PLAYER, feet, Vec3.ZERO, LOOK, false, 190);
        check(!orders.press(A, PLAYER, 190, true), "never outside");
    }

    private static void approaches() {
        var orders = new RaidOrders();
        var lane = orders.advance;
        var door = new Vec3(0, 0, 3);
        var target = new Vec3(0, 0, 9);
        check(lane.choose(A, Vec3.ZERO, target, door, 10, false, p -> false, p -> true).equals(target),
                "lead may enter");
        var offset = lane.choose(B, new Vec3(0, 0, -2), target, door, 10, false, p -> false, p -> true);
        check(offset != null && Math.abs(offset.x) > 2 && offset.distanceToSqr(target) > 4, "split search");
        check(lane.choose(B, new Vec3(0, 0, -2), target, door, 10, false, p -> false, p -> false).equals(offset),
                "stable local task");
        lane.release(B);
        check(lane.choose(B, new Vec3(0, 0, -2), target, door, 11, false, p -> false, p -> false) == null,
                "cover rather than follow into a single lane");
        lane.release(A);
        check(!orders.loss(door, 11) && orders.crossesLoss(Vec3.ZERO, target, 12)
                && !orders.crossesLoss(Vec3.ZERO, target, 61), "first loss blocks a short bound only");
        check(!orders.crossesLoss(Vec3.ZERO, new Vec3(3, 0, 0), 12)
                && !orders.crossesLoss(Vec3.ZERO.add(0, 4, 0), target.add(0, 4, 0), 12), "alternate route");
        check(lane.choose(B, Vec3.ZERO, target, door, 18, false, p -> false, p -> true).equals(target),
                "resume when clear");
        var squad = new RaidSquad();
        squad.reserve(A, Vec3.ZERO);
        squad.reserve(B, target);
        check(squad.beginFlank(A, 1), "early flank");
        squad.slowFlank(A, 1);
        squad.endFlank(A, 6);
        check(!squad.mayFlank(7) && squad.beginFlank(B, 14), "early handover without stale deadline");
    }

    private static void flank() {
        var orders = new FoxOrders();
        var squad = new RaidSquad();
        var feet = new Vec3(0, 0, 9);
        squad.reserve(A, Vec3.ZERO);
        squad.reserve(B, LOOK);
        check(squad.beginFlank(A, 12), "flank owner");
        squad.slowFlank(A, 12);
        check(squad.ownsFlank(A, 95) && !squad.ownsFlank(A, 96), "bounded quiet flank");
        orders.see(PLAYER, feet, Vec3.ZERO, LOOK, true, 1);
        check(FoxPosition.rear(feet.add(4, 0, 1), feet, orders.facing(PLAYER, feet, 41)), "rear");
        check(!FoxPosition.rear(Vec3.ZERO, feet, LOOK), "front");
        check(orders.facing(PLAYER, feet, 42) == null && orders.facing(PLAYER, Vec3.ZERO, 3) == null,
                "no tracking stale facing");
    }

    private static void suppressionQueue() {
        // Every ready member gets a chance, including a slower regular alongside faster elites.
        for (int count = 2; count <= 6; ++count) for (int order = 0; order < count; ++order) {
            var board = new RaidOrders();
            int[] fired = new int[count];
            int[] first = new int[count];
            int[] laneTick = new int[(count + 1) / 2];
            int[] rolling = new int[20];
            int sum = 0;
            for (int now = 1; now <= 43; ++now) {
                sum -= rolling[now % 20];
                rolling[now % 20] = 0;
                for (int j = 0; j < count; ++j) {
                    int i = (j + order) % count;
                    if (now < (i == 0 ? 8 : 5)) continue;
                    var lane = new UUID(1, i / 2);
                    var unit = new UUID(2, i);
                    if (!board.permit(lane, unit, now, false)) continue;
                    check(now - laneTick[i / 2] >= 3 && ++sum <= 8, "squad limits");
                    laneTick[i / 2] = now;
                    rolling[now % 20]++;
                    board.fired(lane, unit, now, 3, false);
                    if (++fired[i] == 1) first[i] = now;
                }
            }
            for (int i = 0; i < count; ++i)
                check(first[i] > 0 && first[i] <= 23 && fired[i] >= 2, "starvation " + count + "/" + order + "/" + i);
        }
    }

    private static void counters() {
        var entry = new Vec3(8, 1, 0);
        var exit = new Vec3(14, 1, 0);
        var look = new Vec3(1, 0, 0);
        check(RaidSmokeCounter.aligned(Vec3.ZERO, look, entry, exit)
                && !RaidSmokeCounter.aligned(Vec3.ZERO, look, entry, new Vec3(0, 1, 12))
                && !RaidSmokeCounter.aligned(Vec3.ZERO, look.scale(-1), entry, exit), "cover only the watched angle");
        for (int volume = 0; volume < 20; volume++) {
            var w = new RaidSmokeCounter.Window(volume, 100);
            w.observe("deck", A, entry, exit, RaidSuppression.Trigger.LOST, 100);
            check(w.next >= 110 && w.next <= 118 && !w.due("deck", 109) && !w.due("cargo", 118)
                    && w.due("deck", 118), "one delayed response");
            var target = w.goal("he");
            w.observe("deck", A, entry.scale(2), exit.scale(2), RaidSuppression.Trigger.HIT, 117);
            check(target.equals(w.goal("he")) && target.x < w.goal("teargas").x
                    && w.goal("flash").x > exit.x, "fixed observed corridor");
            w.used(118);
            for (int t = 120; t <= 208; t += 8)
                w.observe("deck", A, entry, exit, RaidSuppression.Trigger.LOST, t);
            check(!w.due("deck", 208), "no second throw on loss alone");
            w.observe("deck", A, entry, exit, RaidSuppression.Trigger.GRAZE, 208);
            check(w.due("deck", 208), "continued fire");
            w.used(208);
            w.observe("cargo", B, entry, exit, RaidSuppression.Trigger.HIT, 320);
            check(!w.due("cargo", 340) && !w.due("deck", 340), "no quota reset on another zone");
        }
        check(RaidSmokeCounter.closest(entry, exit, new Vec3(10, 1, 1)) != null
                && RaidSmokeCounter.closest(entry, exit, new Vec3(10, 1, 2)) == null
                && RaidSmokeCounter.closest(entry, exit, new Vec3(15, 1, 0)) == null,
                "near miss bounded by the actual segment");
        var rng = net.minecraft.util.RandomSource.create(835);
        var suppression = new RaidSuppression();
        for (var reason : List.of(RaidSuppression.Trigger.SOUND, RaidSuppression.Trigger.GRAZE,
                RaidSuppression.Trigger.LOST, RaidSuppression.Trigger.HIT))
            check(suppression.begin(BotRole.BLACK_DIV, A, entry, 3, 100, rng, reason), "upgrade " + reason);
        check(!suppression.begin(BotRole.BLACK_DIV, A, entry, 3, 101, rng, RaidSuppression.Trigger.SOUND),
                "never downgrade a hit");
        check(!suppression.yieldToSight(A, 100) && !suppression.yieldToSight(A, 105)
                && !suppression.yieldToSight(null, 106) && !suppression.yieldToSight(A, 107)
                && suppression.yieldToSight(A, 113) && suppression.yieldToSight(B, 100),
                "flicker vs lasting sight or fresh threat");
    }

    private static void smoke() {
        var contact = new Vec3(7, 1.2, 0);
        var reverse = new Vec3(1, 0, 0);
        var rng = net.minecraft.util.RandomSource.create(721);
        var hit = new RaidSuppression();
        check(hit.begin(BotRole.BLACK_DIV, PLAYER, reverse.scale(-1), 9, 100, rng), "valid hit");
        check(!hit.available(115), "victim on cooldown");
        for (int i = 0; i < 5; ++i) {
            BotRole role = i == 0 ? BotRole.WEDGE : i < 3 ? BotRole.BLACK_DIV_ELITE : BotRole.BLACK_DIV;
            var eye = new Vec3(-2, 1.65, i * 2 - 4);
            var ray = RaidSuppression.bearing(eye, contact, reverse);
            check(ray != null && Math.abs(ray.length() - 1) < 1e-8
                    && eye.add(ray.scale(eye.distanceTo(contact))).distanceToSqr(contact) < 1e-10, "own bearing");
            var mate = new RaidSuppression();
            check(mate.begin(role, PLAYER, ray.scale(-1), 9, 115, rng), "independent grant " + role);
            check(!mate.begin(role, PLAYER, ray.scale(-1), 9, 116, rng), "no burst reset");
            mate.forget(B);
            check(mate.active(), "forget only the correct attacker");
            mate.forget(PLAYER);
            int until = 115 + RaidSuppression.profile(role).cooldown();
            check(!mate.active() && !mate.available(until - 1) && mate.available(until), "personal cooldown");
        }
        check(RaidSuppression.bearing(new Vec3(9, 1, 4), contact, reverse) == null, "far side");
        check(RaidSuppression.bearing(new Vec3(-100, 1, 4), contact, reverse) == null, "out of range");
        check(RaidSuppression.bearing(contact, contact, reverse).equals(reverse), "inside");
        check(RaidSuppression.bearing(new Vec3(Double.NaN, 0, 0), contact, reverse) == null, "invalid");
        var stranger = new RaidSuppression();
        check(!stranger.begin(BotRole.ROGUE, PLAYER, reverse, 9, 115, rng)
                && !stranger.begin(BotRole.WEDGE, PLAYER, reverse, -1, 115, rng), "no role or smoke");
    }

    private static void factions() {
        for (var a : RaidFaction.values()) for (var b : RaidFaction.values()) {
            check(a.fights(b) == b.fights(a), "symmetric");
            if (a == b || a == RaidFaction.LEGACY || a == RaidFaction.CIVILIAN) check(!a.fights(b), "protected");
        }
        check(RaidFaction.FOX.fights(RaidFaction.SCAV) && RaidFaction.FOX.fights(RaidFaction.RUAF)
                && RaidFaction.FOX.fights(RaidFaction.BOSS), "multi faction combat");
        check(!RaidFaction.RUAF.hostilePlayer(false) && RaidFaction.RUAF.hostilePlayer(true)
                && !RaidFaction.CIVILIAN.hostilePlayer(true), "garrison alert");
        var row = new JsonObject();
        check(RaidFaction.placement(row, BotRole.WEDGE) == RaidFaction.LEGACY, "opt in only");
        row.addProperty("faction", "fox");
        check(RaidFaction.placement(row, BotRole.BLACK_DIV) == RaidFaction.FOX, "map field");
        try {
            RaidFaction.placement(row, BotRole.ROGUE);
            throw new AssertionError("mismatched faction");
        } catch (IllegalArgumentException expected) { }
        for (var role : BotRole.values()) {
            if (!role.terminalUnit()) continue;
            row.addProperty("faction", "boss");
            check(RaidFaction.placement(row, role) == RaidFaction.BOSS, "boss team " + role);
            check(RaidFaction.placement(new JsonObject(), role) == RaidFaction.LEGACY,
                    "standalone remains opt-in " + role);
            for (String wrong : List.of("ruaf", "scav", "fox", "civilian")) {
                row.addProperty("faction", wrong);
                try {
                    RaidFaction.placement(row, role);
                    throw new AssertionError("misassigned " + role + " as " + wrong);
                } catch (IllegalArgumentException expected) { }
            }
        }
    }

    public static void main(String[] args) {
        pursuit();
        pressure();
        flank();
        approaches();
        smoke();
        counters();
        suppressionQueue();
        factions();
        System.out.println("Fox tactics and factions regression passed");
    }
}
