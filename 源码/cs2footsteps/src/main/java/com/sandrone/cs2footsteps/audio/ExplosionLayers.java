package com.sandrone.cs2footsteps.audio;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

public final class ExplosionLayers {
    private static final boolean ENABLED = Boolean.parseBoolean(System.getProperty("cs2footsteps.layeredExplosions", "true"));
    private static final String ROOT = "sounds/throwables/";
    private static final float HE_GAIN = .42f;
    private static final float STONE_GAIN = .23f;
    private static final float SHOCK_GAIN = .3f;
    private static final List<Integer> BASE_VARIANTS = List.of(1, 2, 3, 4);
    private static final List<Integer> HE_VARIANTS = List.of(2, 3);

    private ExplosionLayers() {}

    public record Variant(int number, ResourceLocation clip) {}
    public record Plan(ResourceLocation base, float baseGain, List<Pipeline.Layer> additions) {}
    private record Blend(String base, String other, float otherGain) {}

    public static boolean controls(String event) {
        return event.startsWith("grenade.dry_") || event.startsWith("flash.dry_burst");
    }

    public static String profile(String event, boolean stone) {
        if (!ENABLED) return null;
        if (controls(event)) return event;
        String group = switch (event) {
            case "grenade.explosion_close", "grenade.explosion_far", "grenade.explosion_distant",
                    "grenade.explosion_far3", "grenade.explosion_indoor" -> "grenade.dry_he";
            case "grenade.impact_explosion_close", "grenade.impact_explosion_far", "grenade.impact_explosion_distant",
                    "grenade.impact_explosion_far3", "grenade.impact_explosion_indoor" -> "grenade.dry_impact";
            case "flash.burst", "flash.burst_indoor" -> "flash.dry_burst";
            default -> null;
        };
        if (group == null) return null;
        return group + (event.endsWith("_indoor") ? "_indoor" : "")
                + (group.equals("grenade.dry_he") && stone ? "_stone" : "");
    }

    public static boolean usesLegacyGain(String event) {
        return !controls(event) && profile(event, false) != null;
    }

    public static double reflections(String name, ResourceLocation clip, double amount) {
        return BlastHistory.kind(name) != null && (name.contains("_indoor")
                || clip.getPath().startsWith(ROOT + "base/indoor/")) ? 0 : amount;
    }

    public static String band(boolean indoor, double distance) {
        if (distance < 20) return "close";
        return indoor || distance < 40 ? "mid" : "far";
    }

    private static ResourceLocation path(String group, int variant) {
        return ResourceLocation.fromNamespaceAndPath("cs2", ROOT + group + "/" + variant + ".ogg");
    }

    private static Variant pick(String group, List<Integer> variants, long seed, Predicate<ResourceLocation> exists) {
        var available = new ArrayList<Variant>();
        for (int variant : variants) {
            var id = path(group, variant);
            if (exists.test(id)) available.add(new Variant(variant, id));
        }
        if (available.isEmpty()) return null;
        return available.stream().max((a, b) -> Long.compareUnsigned(score(seed, a.number), score(seed, b.number))).orElseThrow();
    }

    private static long score(long seed, int variant) {
        long hash = seed + 0x9e3779b97f4a7c15L * variant;
        hash = (hash ^ hash >>> 30) * 0xbf58476d1ce4e5b9L;
        hash = (hash ^ hash >>> 27) * 0x94d049bb133111ebL;
        return hash ^ hash >>> 31;
    }

    public static Plan choose(String event, double distance, long seed, Predicate<ResourceLocation> exists) {
        return choose(event, distance, seed, exists, 80, 20, 40, 0, 0);
    }

    public static Plan choose(String event, double distance, long seed, Predicate<ResourceLocation> exists,
                              float range, float near, float far, float nearTransition, float farTransition) {
        boolean indoor = event.contains("_indoor");
        boolean highExplosive = event.startsWith("grenade.dry_he");
        boolean stone = event.endsWith("_stone");
        var bands = blend(indoor, distance, near, far, nearTransition, farTransition);
        String basePath = "base/" + (indoor ? "indoor/" : "outdoor/");
        var base = pick(basePath + bands.base, BASE_VARIANTS, seed, exists);
        var other = bands.other == null ? null : pick(basePath + bands.other, BASE_VARIANTS, seed, exists);
        if (base == null && other == null) return null;

        String primary = base != null ? bands.base : bands.other;
        // The indoor recordings already contain a room response. Keep a single onset, even
        // in the transition band, using the other recording only if the preferred one is missing.
        float otherGain = !indoor && base != null && other != null ? bands.otherGain : 0;
        float baseGain = 1 - otherGain;
        var additions = new ArrayList<Pipeline.Layer>();
        if (otherGain > 0) add(additions, other, otherGain);
        if (highExplosive) {
            add(additions, pick("he/" + primary, HE_VARIANTS, seed ^ 0x43abL, exists), HE_GAIN * baseGain);
            if (otherGain > 0) add(additions, pick("he/" + bands.other, HE_VARIANTS, seed ^ 0x43abL, exists), HE_GAIN * otherGain);
            if (stone) add(additions, pick("stone", List.of(1, 3), seed ^ 0x417cL, exists), STONE_GAIN);
            if (!indoor) {
                double progress = Math.clamp((distance - far) / ((range - far) * .8), 0, 1);
                if (progress > 0) add(additions, pick("shock", List.of(4), seed, exists),
                        (float)(SHOCK_GAIN * progress * progress * (3 - 2 * progress)));
            }
        }
        return new Plan((base != null ? base : other).clip, baseGain, List.copyOf(additions));
    }

    private static Blend blend(boolean indoor, double distance, float near, float far,
                               float nearTransition, float farTransition) {
        float half = nearTransition * .5f;
        if (half > 0 && Math.abs(distance - near) < half) {
            return across("close", "mid", distance, near, half);
        }
        half = farTransition * .5f;
        if (!indoor && half > 0 && Math.abs(distance - far) < half) {
            return across("mid", "far", distance, far, half);
        }
        return new Blend(distance < near ? "close" : indoor || distance < far ? "mid" : "far", null, 0);
    }

    private static Blend across(String lower, String upper, double distance, float boundary, float half) {
        float fraction = (float)((distance - boundary + half) / (2 * half));
        return fraction <= .5f ? new Blend(lower, upper, fraction) : new Blend(upper, lower, 1 - fraction);
    }

    public static long seed(ResourceLocation fallbackClip, Vec3 position) {
        return 31L * fallbackClip.hashCode() + position.hashCode();
    }

    private static void add(List<Pipeline.Layer> additions, Variant variant, float gain) {
        if (variant != null) additions.add(new Pipeline.Layer(variant.clip, gain));
    }
}