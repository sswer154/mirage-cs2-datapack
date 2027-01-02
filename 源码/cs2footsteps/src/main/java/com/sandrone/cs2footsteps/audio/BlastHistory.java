package com.sandrone.cs2footsteps.audio;

import java.util.LinkedHashMap;
import net.minecraft.world.phys.Vec3;

/** Collapse aliases of one explosion, preserving distinct authoritative throw seeds. */
public final class BlastHistory {
    private record Key(String kind, long x, long y, long z, Long seed, int band) {}
    private final LinkedHashMap<Key, Long> recent = new LinkedHashMap<>();

    public static String kind(String event) {
        if (event.startsWith("grenade.impact_explosion") || event.startsWith("grenade.dry_impact")) return "impact";
        if (event.startsWith("grenade.explosion_fire") || event.startsWith("grenade.dry_fire")) return "fire";
        if (event.startsWith("grenade.explosion") || event.startsWith("grenade.dry_he")) return "he";
        if (event.startsWith("flash.burst") || event.startsWith("flash.dry_burst")
                || event.equals("grenade.flash_bang") || event.equals("flash.bang")) return "flash";
        return null;
    }

    // A legacy outdoor blast can be two simultaneous, complementary volume packets.
    // Only its adjacent named bands may coexist. The configured payload mixes them locally.
    private static int legacyBand(String event) {
        return switch (event) {
            case "grenade.explosion_close", "grenade.impact_explosion_close" -> 1;
            case "grenade.explosion_far", "grenade.impact_explosion_far" -> 2;
            case "grenade.explosion_distant", "grenade.impact_explosion_distant" -> 3;
            default -> 0;
        };
    }

    public synchronized boolean duplicate(String event, Vec3 position, Long seed, long now) {
        String kind = kind(event);
        if (kind == null) return false;
        int band = seed == null ? legacyBand(event) : 0;
        var key = new Key(kind, Math.round(position.x * 2), Math.round(position.y * 2), Math.round(position.z * 2), seed, band);
        recent.values().removeIf(time -> time > now || now - time >= 300);
        for (var prior : recent.keySet()) {
            if (prior.x != key.x || prior.y != key.y || prior.z != key.z || !prior.kind.equals(kind)) continue;
            if (band > 0 && prior.band > 0 && Math.abs(prior.band - band) == 1) continue;
            if (seed == null || prior.seed == null || seed.equals(prior.seed)) return true;
        }
        recent.put(key, now);
        if (recent.size() > 128) recent.pollFirstEntry();
        return false;
    }

    public synchronized void clear() { recent.clear(); }
}
