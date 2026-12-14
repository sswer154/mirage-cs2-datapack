package com.sandrone.cs2grenade;

import java.util.Set;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Gameplay rules shared by launch validation, impact resolution and headless regression. */
final class RaidGrenadeRules {
    private RaidGrenadeRules() {}

    static final Blast FRAGMENT = new Blast(52f, 3.5, 5.5);
    static final double WARNING_RADIUS = FRAGMENT.outer() + 1.5;

    record Blast(float maxDamage, double inner, double outer) {
        float damage(double distance) {
            if (distance >= outer) return 0;
            if (distance <= inner) return maxDamage;
            return (float) (maxDamage * (outer - distance) / (outer - inner));
        }
    }

    static boolean participant(Set<String> tags) {
        return tags.contains("cs2_icebreaker") || tags.contains("cs2_exploration");
    }

    static boolean susceptible(Set<String> tags) {
        return participant(tags) && !tags.contains("cs2_gasmask_active");
    }

    static boolean exclusive(String id) {
        return "cs2:impact".equals(id) || "cs2:teargas".equals(id);
    }

    // Ignore an outgoing AI throw only until it leaves the hand. A rebound is dangerous at once.
    static boolean warn(boolean player, int age, int bounces) {
        return player || age >= 4 || bounces > 0;
    }

    // A data pack cannot turn a permitted AI item into an impact grenade by changing its effect.
    static boolean botAllowed(boolean raid, String id, String effect) {
        if (!raid) return !exclusive(id);
        return switch (id) {
            case "cs2:he" -> "he".equals(effect);
            case "cs2:flash" -> "flash".equals(effect);
            case "cs2:teargas" -> "teargas".equals(effect);
            default -> false;
        };
    }

    /** The segment ends at the first block contact, so an entity beyond that wall cannot win. */
    static Vec3 firstContact(Vec3 from, Vec3 to, Vec3 blockHit, Iterable<AABB> targets) {
        Vec3 closest = blockHit;
        for (AABB box : targets) {
            if (box.contains(from)) return from;
            Vec3 point = box.clip(from, closest == null ? to : closest).orElse(null);
            if (point != null) closest = point;
        }
        return closest;
    }

    // At least half a block of gas must lie on the finite sight line, as for ordinary smoke.
    static boolean obscures(Vec3 center, double radius, Vec3 start, Vec3 end) {
        Vec3 dir = end.subtract(start);
        double length = dir.length();
        if (length < .5) return false;
        Vec3 offset = center.subtract(start);
        double along = offset.dot(dir) / length;
        double halfSquared = radius * radius - (offset.lengthSqr() - along * along);
        if (halfSquared <= 0) return false;
        double half = Math.sqrt(halfSquared);
        return Math.min(length, along + half) - Math.max(0, along - half) >= .5;
    }
}
