package com.sandrone.cs2ai;

import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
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

    public static void main(String[] args) {
        for (int i = 5; i <= 8; i++) for (boolean fast : new boolean[]{false, true})
            for (boolean visible : new boolean[]{false, true}) timing(fast, i, visible);
        check(RaidCombat.inZone(List.of("cs2_zone.hold", "cs2_icebreaker"), "hold"), "same");
        check(!RaidCombat.inZone(List.of("cs2_zone.pad"), "hold"), "cross");
        check(!RaidCombat.inZone(List.of("cs2_zone.pad", "cs2_zone.hold"), "hold"), "ambiguous");
        check(!RaidCombat.inZone(List.of(), "hold") && !RaidCombat.validZone(""), "unassigned");
        check(BotRole.KNIGHT.health(1) == 42 && BotRole.KNIGHT.health(4) == 61, "knight");
        double[] scales = {.60, .80, .85, 1, 1.10};
        int[] caps = {9, 10, 10, 11, 12};
        for (var role : BotRole.values()) {
            var config = new CompoundTag();
            config.putDouble("shotCap", 100);
            var rules = RaidDamage.read(config, role);
            check(rules.cap() == caps[role.ordinal()] && rules.outgoing() == scales[role.ordinal()], "outgoing");
            for (double base : new double[]{4, 6.5, 7.5, 10, 13, 16, 28}) {
                for (double ap : new double[]{.30, .4, .5, .75}) {
                    double damage = rules.playerDamage(base, ap, true);
                    int hits = (int) Math.ceil(role.health / damage);
                    if (role == BotRole.BLACK_DIV) check(hits == 1, "ordinary");
                    if (role == BotRole.BLACK_DIV_ELITE) check(hits <= 2, "elite");
                    if (role == BotRole.WEDGE) check(hits >= 4 && hits <= 6, "boss");
                }
            }
            check(rules.playerDamage(1, .5, true) < 10 && rules.playerDamage(6, .3, false) < 10, "pellet/body");
        }
        System.out.println("Raid aim, zone and damage regression passed");
    }
}
