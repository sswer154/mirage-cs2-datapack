package com.sandrone.cs2ai;

import java.util.*;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

/** Bounded by life, not by account: a respawn cannot inherit a previous life. */
final class BotIntel {
    enum Kind { VISUAL, REPORT, SOUND, HIT }
    record Clue(Vec3 point, double confidence, int tick, int lifetime) {
        double strength(int now) {
            return confidence * Math.clamp(1.0 - (now - tick) / (double) lifetime, 0, 1);
        }
    }
    static final class Entry {
        final EnumMap<Kind, Clue> clues = new EnumMap<>(Kind.class);
        final BotVision parts = new BotVision();
        int investigated = -1;
    }
    private final Map<LivingEntity, Entry> entries = new LinkedHashMap<>(32, .75f, true);
    Entry entry(LivingEntity who) {
        var e = entries.computeIfAbsent(who, k -> new Entry());
        if (entries.size() > 24) entries.remove(entries.keySet().iterator().next());
        return e;
    }
    void note(LivingEntity who, Kind kind, Vec3 point, double value, int tick, int ttl) {
        if (who == null || point == null) return;
        var e = entry(who);
        var old = e.clues.get(kind);
        if (old == null || old.tick <= tick) e.clues.put(kind, new Clue(point, Math.clamp(value, 0, 1), tick, ttl));
    }
    double score(LivingEntity who, int now, Vec3 eye) {
        var e = entries.get(who);
        if (e == null) return 0;
        double result = 0;
        for (var row : e.clues.entrySet()) {
            var c = row.getValue();
            double multiplier = switch (row.getKey()) {
                case HIT -> 5;
                case VISUAL -> 4;
                case REPORT -> 2;
                case SOUND -> 3 * Math.max(0, c.point.subtract(eye).normalize()
                        .dot(who.position().subtract(eye).normalize())) * (e.investigated >= c.tick ? .25 : 1);
            };
            result += multiplier * c.strength(now);
        }
        return Math.min(9, result);
    }
    void prune(int now) {
        entries.entrySet().removeIf(row -> {
            var e = row.getValue();
            e.clues.values().removeIf(c -> c.strength(now) <= 0);
            return !row.getKey().isAlive() || e.clues.isEmpty() && e.parts.stale(now);
        });
    }
    void clear() { entries.clear(); }
    void forget(LivingEntity who) { entries.remove(who); }
}
