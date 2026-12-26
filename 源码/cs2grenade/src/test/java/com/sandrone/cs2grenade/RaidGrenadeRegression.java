package com.sandrone.cs2grenade;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

final class RaidGrenadeRegression {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static GrenadeType read(String kind) throws IOException {
        String file = "/data/cs2/grenade/" + kind + ".json";
        try (var stream = RaidGrenadeRegression.class.getResourceAsStream(file)) {
            check(stream != null, "missing " + file);
            var json = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8));
            return GrenadeType.fromJson(ResourceLocation.fromNamespaceAndPath("cs2", kind), json.getAsJsonObject());
        }
    }

    static void run() throws IOException {
        var ice = Set.of("cs2_icebreaker");
        var exploration = Set.of("cs2_training_bot", "cs2_exploration");
        check(RaidGrenadeRules.participant(ice) && RaidGrenadeRules.participant(exploration), "mode tags");
        check(!RaidGrenadeRules.participant(Set.of("cs2_training_bot", "cs2_inmatch", "cs2_dm")), "legacy modes");
        check(!RaidGrenadeRules.susceptible(Set.of()), "nonparticipant");
        check(RaidGrenadeRules.susceptible(ice) && RaidGrenadeRules.susceptible(exploration), "unmasked");
        check(!RaidGrenadeRules.susceptible(Set.of("cs2_icebreaker", "cs2_gasmask_active")), "masked");
        check(RaidGrenadeRules.susceptible(Set.of("cs2_exploration", "cs2_helmet")), "ordinary helmet");

        for (String kind : List.of("he", "teargas", "flash")) {
            check(RaidGrenadeRules.botAllowed(true, "cs2:" + kind, kind), "bot " + kind);
            check(!RaidGrenadeRules.botAllowed(true, "cs2:" + kind, "impact"), "effect substitution");
        }
        for (String kind : List.of("impact", "he_impact", "he_fast", "fire", "smoke")) {
            check(!RaidGrenadeRules.botAllowed(true, "cs2:" + kind, kind), "raid exclusion " + kind);
        }
        check(!RaidGrenadeRules.botAllowed(false, "cs2:impact", "impact"), "player-only");
        check(RaidGrenadeRules.botAllowed(false, "cs2:he_impact", "impact"), "legacy item preserved");
        check(!RaidGrenadeRules.botAllowed(true, "other:he", "he"), "namespace");
        check(RaidGrenadeRules.warn(true, 0, 0), "immediate player threat");
        check(!RaidGrenadeRules.warn(false, 0, 0) && RaidGrenadeRules.warn(false, 1, 1)
                && RaidGrenadeRules.warn(false, 4, 0), "outgoing AI and rebound");

        var he = RaidGrenadeRules.FRAGMENT;
        check(he.damage(0) == 52 && he.damage(3.5) == 52 && he.damage(4.5) == 26
                && he.damage(5.5) == 0 && he.damage(7) == 0, "raid damage profile");
        check(RaidGrenadeRules.WARNING_RADIUS > he.outer(), "warning margin");
        var impact = read("impact");
        check("impact".equals(impact.effect()) && impact.modelCmd() == 722007
                && impact.pierceDamage() == 30 && impact.pierceOuter() == 4, "impact profile");
        Vec3 start = Vec3.ZERO;
        Vec3 end = new Vec3(2, 0, 0);
        Vec3 wall = new Vec3(.7, 0, 0);
        AABB near = new AABB(.2, -.5, -.5, .4, .5, .5);
        AABB far = new AABB(1, -.5, -.5, 1.5, .5, .5);
        check(RaidGrenadeRules.firstContact(start, end, null, List.of()) == null, "in flight");
        check(RaidGrenadeRules.firstContact(start, end, wall, List.of(far)).equals(wall), "block before entity");
        check(Math.abs(RaidGrenadeRules.firstContact(start, end, null, List.of(far, near)).x - .2) < 1e-6,
                "nearest swept hit");
        check(Math.abs(RaidGrenadeRules.firstContact(start, end, wall, List.of(near)).x - .2) < 1e-6,
                "point-blank entity before wall");
        check(RaidGrenadeRules.firstContact(start, end, null, List.of(near.inflate(.3))).equals(start),
                "starts inside");

        var gas = read("teargas");
        check("teargas".equals(gas.effect()) && gas.fuse() == 32 && gas.cloudSeconds() == 30
                && gas.cloudRadius() == 3.5 && gas.pierceDamage() == 0, "teargas profile");
        check(!GrenadeManager.isRayOccludedBySmoke(null, start, end, false)
                && !GrenadeManager.isRayOccludedBySmoke(null, start, end, true), "smoke occlusion overload");
        Vec3 top = new Vec3(0, 5, 0);
        check(RaidGrenadeRules.obscures(start, 3.5, top, top.reverse()), "vertical through cloud");
        check(RaidGrenadeRules.obscures(start, 3.5, start, end), "inside cloud");
        check(!RaidGrenadeRules.obscures(start, 3.5, top, top.scale(2)), "finite ray");
        check(!RaidGrenadeRules.obscures(start, 3.5, start, start), "zero-length ray");
        check(!RaidGrenadeRules.obscures(start, 3.5, new Vec3(-5, 3.5, 0), new Vec3(5, 3.5, 0)), "tangent");
        System.out.println("Raid grenade regression passed");
    }
}
