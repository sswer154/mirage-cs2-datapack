package com.sandrone.cs2ai;

import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import static com.sandrone.cs2ai.AimEscalation.Mode.*;
import static com.sandrone.cs2ai.AimEscalation.Stage.*;

public final class RaidRegression {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static void timing(boolean fast, int delay, boolean los) {
        var aim = new AimEscalation();
        var first = new Object();
        int scale = fast ? 76 : 40;
        if (!los) scale /= 4;
        aim.tick(first, 0, false, fast, delay);
        aim.tick(first, 100, true, fast, delay);
        for (int n = 0; n <= 200; n++) {
            aim.tick(first, 100 + n, los, fast, delay);
            int units = (n - delay) * scale;
            var expected = units < 0 ? ACQUIRING : units < 360 ? AIR : units < 960 ? LIMB : units < 1840 ? CHEST : HEAD;
            check(aim.stage() == expected, "phase " + fast + "/" + delay + "/" + los + "/" + n);
            int progress = aim.progress();
            aim.tick(first, 100 + n, true, fast, delay);
            check(progress == aim.progress(), "duplicate tick");
            if (expected == ACQUIRING) continue;
            var box = new AABB(-.3, 0, -.3, .3, 1.8, .3);
            for (int side : new int[]{-1, 1}) {
                for (int i = 0; i < 8; i++) {
                    double angle = i * Math.PI / 4;
                    var eye = new Vec3(10 * Math.cos(angle), 1.6, 10 * Math.sin(angle));
                    var point = aim.point(eye, box, 1.62, side, .75);
                    if (expected == AIR) {
                        double width = .3 * (Math.abs(eye.x) + Math.abs(eye.z)) / 10;
                        check(Math.abs(point.horizontalDistance() - width - .75) < 1e-6, "air offset");
                        check(box.clip(eye, point).isEmpty(), "air intersects hitbox");
                    } else if (expected == LIMB) {
                        check(box.contains(point) && point.y < .4 && point.horizontalDistance() >= .27, "limb");
                    } else {
                        check(point.horizontalDistance() == 0 && Math.abs(point.y - (expected == HEAD ? 1.62 : 1.098)) < 1e-6, "center");
                    }
                }
            }
        }
        aim.tick(new Object(), 301, true, fast, delay);
        check(aim.stage() == ACQUIRING && aim.progress() == 0, "switch");
        aim.reset();
        aim.tick(first, 1000, false, fast, delay);
        check(aim.stage() == ACQUIRING && aim.progress() == 0, "lost target");
    }

    private static void icebreakerTiming(BotRole role, int delay, boolean covered) {
        var aim = new AimEscalation();
        var player = new Object();
        int speed = role.fastAim() ? 76 : 40;
        for (int n = 0; n < 100; n++) {
            aim.tick(player, n, false, role.fastAim(), delay, true);
            check(aim.stage() == ACQUIRING && aim.progress() == 0 && !aim.ready(n), role + " report only");
        }
        for (int i = 0; i < 200; i++) {
            int tick = 100 + i;
            boolean contact = i == 0 || !covered;
            aim.tick(player, tick, contact, role.fastAim(), delay, true);
            int units = Math.min(1840, speed + i * (covered ? speed / 4 : speed));
            var expected = units < 360 ? AIR : units < 960 ? LIMB : units < 1840 ? CHEST : HEAD;
            String label = role + " delay=" + delay + " covered=" + covered + " t=" + i;
            check(aim.progress() == units && aim.stage() == expected, "progress independent of delay " + label);
            check(aim.ready(tick) == (contact && (expected != AIR || i >= delay)), "reaction gate " + label);
            if (expected != AIR) check(aim.turnFraction(tick) == 1, "no residual turn buffer " + label);
            aim.tick(player, tick, contact, role.fastAim(), delay, true);
            check(aim.progress() == units, "one sample per tick " + label);
        }
        aim.tick(player, 300, true, role.fastAim(), delay, true);
        check(aim.ready(300) && aim.stage() == HEAD, "reacquired own target " + role);
        var next = new Object();
        aim.tick(next, 301, false, role.fastAim(), delay, true);
        check(aim.stage() == ACQUIRING && aim.progress() == 0 && !aim.ready(301), "unconfirmed switch " + role);
        aim.tick(next, 302, true, role.fastAim(), delay, true);
        check(aim.stage() == AIR && aim.progress() == speed && !aim.ready(302), "first real sample " + role);
        aim.tick(next, 420, true, role.fastAim(), delay, true);
        check(aim.progress() == 2 * speed, "do not backfill skipped ticks " + role);
        aim.tick(player, 421, true, role.fastAim(), delay, true);
        check(aim.progress() == speed && !aim.ready(421), "normal visible switch resets " + role);
        aim.reset();
        aim.tick(player, 422, false, role.fastAim(), delay, true);
        check(aim.progress() == 0 && aim.stage() == ACQUIRING, "blindness clears inherited credit " + role);
        aim.tick(player, 423, true, role.fastAim(), delay, true);
        aim.tick(null, 424, false, role.fastAim(), delay, true);
        check(aim.progress() == 0 && !aim.ready(424), "target loss " + role);
    }

    private static void boundaryTiming(BotRole role) {
        var aim = new AimEscalation();
        var player = new Object();
        boolean fast = role.fastAim();
        int speed = fast ? 76 : 40;
        // Six short peeks. Hidden ticks neither authorize a shot nor earn accuracy.
        for (int t = 0; t < 120; t++) {
            boolean seen = t % 20 < 4;
            aim.tick(player, t, seen, fast, 8, seen ? ICEBREAKER : CROSS_ZONE);
            int samples = t / 20 * 4 + Math.min(t % 20 + 1, 4);
            check(aim.progress() == samples * speed, role + " boundary progress " + t);
            check(aim.ready(t) == (seen && t >= 8), role + " boundary permission " + t);
        }
        aim.tick(player, 120, true, fast, 8, CROSS_ZONE);
        int peak = 25 * speed;
        check(aim.progress() == Math.min(1840, peak) && aim.ready(120), role + " visible outside");
        for (int t = 121; t <= 252; t++) {
            // Re-entry behind a wall must not resume quarter-speed growth or restart the hold.
            var mode = t % 2 == 0 ? CROSS_ZONE : ICEBREAKER;
            aim.tick(player, t, false, fast, 8, mode);
            aim.tick(player, t, false, fast, 8, mode);
            int expected = Math.max(0, Math.min(1840, peak) - Math.max(0, t - 160) * 20);
            var stage = expected == 0 ? ACQUIRING : expected < 360 ? AIR
                    : expected < 960 ? LIMB : expected < 1840 ? CHEST : HEAD;
            check(!aim.ready(t) && aim.progress() == expected && aim.stage() == stage,
                    role + " hidden decay " + t);
        }
        aim.tick(player, 253, true, fast, 8, ICEBREAKER);
        check(!aim.ready(253) && aim.progress() == speed, role + " reacquire after decay");
        aim.tick(new Object(), 254, false, fast, 8, CROSS_ZONE);
        check(aim.progress() == 0 && !aim.ready(254), role + " no inherited aim on report");
    }

    private static void smokeResponse() {
        var random = net.minecraft.util.RandomSource.create(1328);
        var shooter = new java.util.UUID(13, 28);
        var axis = RaidSuppression.direction(new Vec3(-8, 0, 0));
        check(axis.distanceToSqr(new Vec3(1, 0, 0)) < 1e-9, "incoming reversed");
        check(RaidSuppression.direction(Vec3.ZERO) == null
                && RaidSuppression.direction(new Vec3(0, -1, 0)) == null
                && RaidSuppression.direction(new Vec3(Double.NaN, 0, 0)) == null, "no false bearing");
        var profiles = List.of(new RaidSuppression.Profile(8, 3, 5, 8, 3, 100),
                new RaidSuppression.Profile(5, 5, 7, 5, 2, 80),
                new RaidSuppression.Profile(3, 6, 9, 4, 1.5, 60));
        int j = 0;
        for (var role : List.of(BotRole.BLACK_DIV, BotRole.BLACK_DIV_ELITE, BotRole.WEDGE)) {
            var p = profiles.get(j++);
            check(p.equals(RaidSuppression.profile(role)), "suppression profile " + role);
            for (int i = 0; i < 1000; i++) {
                var dir = RaidSuppression.scatter(axis, p, random);
                check(Math.abs(dir.length() - 1) < 1e-8 && dir.x > 0
                        && Math.abs(Math.toDegrees(Math.atan2(dir.z, dir.x))) <= p.yaw()
                        && Math.abs(Math.toDegrees(Math.asin(dir.y))) <= p.pitch(), "scatter " + role);
            }
            var reaction = new RaidSuppression();
            check(!reaction.begin(role, shooter, axis, -1, 0, random), "no smoke");
            check(reaction.begin(role, shooter, axis, 5, 0, random), "start");
            check(!reaction.begin(role, shooter, axis, 5, 1, random), "no extension");
            reaction.forget(new java.util.UUID(0, 0));
            check(reaction.active(), "unrelated player");
            reaction.forget(shooter);
            check(!reaction.active() && !reaction.available(p.cooldown() - 1)
                    && reaction.available(p.cooldown()), "invalidate without clearing cooldown");
        }
        for (var role : List.of(BotRole.KNIGHT, BotRole.ROGUE))
            check(!new RaidSuppression().begin(role, shooter, axis, 1, 5, random), "non-fox");
        var box = new AABB(4, 0, -.3, 5, 2, .3);
        check(RaidSuppression.blocks(box, new Vec3(0, 1, 0), new Vec3(10, 1, 0)), "ally crosses");
        check(!RaidSuppression.blocks(box, new Vec3(0, 1, 0), new Vec3(-10, 1, 0)), "ally behind");
        check(!RaidSuppression.blocks(box, new Vec3(0, 3, 0), new Vec3(10, 3, 0)), "another deck");
        var end = new Vec3(4, 0, 0);
        check(RaidSmokeShift.crosses(Vec3.ZERO, end, new Vec3(1.5, 0, .4)), "side step through ally");
        check(RaidSmokeShift.crosses(Vec3.ZERO, end, new Vec3(4.7, 0, 0)), "occupied landing");
        check(!RaidSmokeShift.crosses(Vec3.ZERO, end, new Vec3(2, 3, 0)), "same lane on other deck");
        check(!RaidSmokeShift.crosses(Vec3.ZERO, end, new Vec3(-.2, 0, 0)), "leaving an overlap");
        check(!RaidSmokeShift.crosses(Vec3.ZERO, end, new Vec3(2, 0, .9)), "clear lateral path");
        System.out.println("Raid suppression profiles, 3000 scatter samples, cooldown and friendly lanes passed");
    }

    public static void main(String[] args) {
        smokeResponse();
        for (var role : BotRole.values()) if (role.blackFox()) boundaryTiming(role);
        for (var role : BotRole.values()) for (int delay = 5; delay <= 8; delay++)
            for (boolean covered : new boolean[]{false, true}) icebreakerTiming(role, delay, covered);
        for (int i = 5; i <= 8; i++) for (boolean fast : new boolean[]{false, true})
            for (boolean visible : new boolean[]{false, true}) timing(fast, i, visible);
        check(RaidCombat.inZone(List.of("cs2_zone.hold", "cs2_icebreaker"), "hold"), "same");
        check(!RaidCombat.inZone(List.of("cs2_zone.pad"), "hold"), "cross");
        check(!RaidCombat.inZone(List.of("cs2_zone.pad", "cs2_zone.hold"), "hold"), "ambiguous");
        check(!RaidCombat.inZone(List.of(), "hold") && !RaidCombat.validZone(""), "unassigned");
        check(!RaidCombat.acceptsEnter(BotRole.WEDGE)
                && RaidCombat.acceptsEnter(BotRole.BLACK_DIV)
                && RaidCombat.acceptsEnter(BotRole.BLACK_DIV_ELITE)
                && RaidCombat.acceptsEnter(BotRole.KNIGHT)
                && RaidCombat.acceptsEnter(BotRole.ROGUE), "only Wedge ignores pure ENTER notice");
        check(RaidCombat.immuneToGasEffects(BotRole.BLACK_DIV)
                && RaidCombat.immuneToGasEffects(BotRole.BLACK_DIV_ELITE)
                && RaidCombat.immuneToGasEffects(BotRole.WEDGE)
                && !RaidCombat.immuneToGasEffects(BotRole.ROGUE)
                && !RaidCombat.immuneToGasEffects(BotRole.KNIGHT)
                && !RaidCombat.immuneToGasEffects(BotRole.BOSS_KILLA)
                && !RaidCombat.immuneToGasEffects(BotRole.BOSS_TAGILLA)
                && !RaidCombat.immuneToGasEffects(null), "blackfox teargas immunity");
        for (var role : BotRole.values()) {
            check(RaidCombat.immuneToGasEffects(role) == role.blackFox(), "gas immunity matches blackFox " + role);
        }
        check(!BotRole.BOSS_KILLA.warnsBeforeFire() && !BotRole.GUARD_SANITAR.warnsBeforeFire()
                && BotRole.BOSS_TAGILLA.warnsBeforeFire(), "boss warning flags");
        var rifle = ResourceLocation.parse("tacz:m4a1");
        var awm = ResourceLocation.parse("tacz:ai_awp");
        for (int n = 1; n <= 4; n++)
            check(BotRole.KNIGHT.health(n) == List.of(28, 32, 36, 41).get(n - 1), "knight " + n);
        int[] health = {20, 28, 24, 34, 140, 110, 150, 90, 52, 155, 85, 130, 65, 48, 72};
        double[] scales = {.60, .80, .85, 1, 1.10, 1.05, 1.08, .95, .92, .98, .95, 1.06, .98, .90, 1.00};
        int[] caps = {10, 12, 12, 15, 19, 18, 19, 15, 14, 16, 15, 19, 16, 14, 17};
        float[] bonus = {0, 0, .1f, .2f, .2f, .2f, .40f, .10f, .10f, .15f, .15f, .20f, .15f, .10f, .15f};
        check(RaidDamage.botDamage(6, true) == 15 && RaidDamage.botDamage(6, false) == 6, "AI head/body");
        check(BotRole.BOSS_TAGILLA.fixedPenetration(), "Tagilla fixed penetration flag");
        for (var role : BotRole.values()) {
            check(role.fixedPenetration() == (role == BotRole.BOSS_TAGILLA), "fixedPenetration " + role);
        }
        check(RaidDamage.botBaseAp(0f, BotRole.BOSS_TAGILLA) == .40f
                && RaidDamage.botBaseAp(.25f, BotRole.BOSS_TAGILLA) == .40f
                && Math.abs(RaidDamage.botBaseAp(.70f, BotRole.BLACK_DIV) - .80f) < 1e-6
                && Math.abs(RaidDamage.botBaseAp(.70f, BotRole.BLACK_DIV_ELITE) - .90f) < 1e-6,
                "botBaseAp rules for Tagilla and black fox P90");
        check(Math.abs(RaidDamage.pelletWeight(0f, ResourceLocation.parse("tacz:aa12"), 3f) - 0.1) < 1e-9,
                "aa12 pellet fallback weight");
        for (var role : BotRole.values()) {
            var config = new CompoundTag();
            config.putDouble("shotCap", 100);
            var rules = RaidDamage.read(config, role);
            check(rules.cap() == caps[role.ordinal()] && rules.outgoing() == scales[role.ordinal()], "outgoing");
            check(role.health == health[role.ordinal()] && role.apBonus == bonus[role.ordinal()], "role " + role);
            check(RaidDamage.baseAp(.2f, role.apBonus) == .2f + bonus[role.ordinal()], "AP bonus " + role);
            check(RaidDamage.baseAp(.98f, .2f) == 1 && RaidDamage.baseAp(-.1f, 0) == 0, "AP clamp");
            check(rules.bounded(RaidDamage.botDamage(3, true), 0) == 7.5 * role.damage, "scaled head");
            check(rules.bounded(RaidDamage.botDamage(3, false), 0) == 3 * role.damage, "scaled body");
            check(rules.bounded(100, 0) == role.cap && rules.bounded(100, role.cap - .25) == .25
                    && rules.bounded(100, role.cap) == 0, "shared trigger budget " + role);
            check(rules.playerDamage(40, .6, true, awm) == 150 && rules.playerDamage(40, .6, true, rifle) == 48
                    && rules.playerDamage(40, .6, true, ResourceLocation.parse("other:ai_awp")) == 48, "AWM only");
            check(rules.playerDamage(4, .3, true, awm) == 32.01 && rules.playerDamage(4, .3, true, rifle) == 32.01,
                    "same high penetration minimum");
            check(rules.playerDamage(12, .25, true, awm) == rules.playerDamage(12, .25, true, rifle)
                    && rules.playerDamage(40, .6, false, awm) == rules.playerDamage(40, .6, false, rifle),
                    "no special low AP or body handling");
            for (double base : new double[]{4, 6.5, 7.5, 10, 13, 16, 28}) {
                for (double ap : new double[]{.30, .4, .5, .75}) {
                    double damage = rules.playerDamage(base, ap, true, rifle);
                    int hits = (int) Math.ceil(role.health / damage);
                    if (role == BotRole.BLACK_DIV) check(hits == 1, "ordinary");
                    if (role == BotRole.BLACK_DIV_ELITE) check(hits <= 2, "elite");
                    if (role == BotRole.WEDGE) check(hits >= 3 && hits <= 5, "boss");
                }
            }
            check(rules.playerDamage(1, .5, true, rifle) < 10 && rules.playerDamage(6, .3, false, rifle) < 10, "pellet/body");
        }
        System.out.println("Raid aim, zone and damage regression passed (seven roles and legacy exploration)");
    }
}
