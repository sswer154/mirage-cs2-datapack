package com.sandrone.cs2ai;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

/** A dimension-local zone's reservations. No entity or target references. */
final class RaidSquad {
    private final Map<UUID, Vec3> posts = new HashMap<>();
    private final LinkedHashMap<UUID, Integer> waiting = new LinkedHashMap<>();
    private UUID flanker;
    private int flankDeadline;
    private int nextFlank;
    private UUID priority;
    private int priorityUntil;
    private int fireAt;
    private int nextThrow;

    void reserve(UUID id, Vec3 point) {
        posts.put(id, point);
    }

    boolean occupied(UUID id, Vec3 point) {
        for (var entry : posts.entrySet()) {
            if (!id.equals(entry.getKey()) && point.distanceToSqr(entry.getValue()) < 1.0) return true;
        }
        return false;
    }

    boolean empty() { return posts.isEmpty(); }

    void leave(UUID id) {
        posts.remove(id);
        waiting.remove(id);
        endFlank(id);
        if (id.equals(priority)) priority = null;
    }

    boolean mayFlank(int now) {
        return posts.size() > 1 && now >= nextFlank && (flanker == null || now >= flankDeadline);
    }

    boolean beginFlank(UUID id, int now) {
        if (!mayFlank(now)) return false;
        flanker = id;
        flankDeadline = now + 45;
        return true;
    }

    boolean ownsFlank(UUID id, int now) { return id.equals(flanker) && now < flankDeadline; }

    void endFlank(UUID id) {
        if (id.equals(flanker)) {
            flanker = null;
            nextFlank = flankDeadline + 20;
        }
    }

    // Reserve Wedge's short window during the slide. A stale reservation expires
    // even if a chunk stops ticking. Every shot must still respect fireAt.
    void prioritize(UUID id, int now) {
        priority = id;
        priorityUntil = now + 2;
    }

    boolean permit(UUID id, int now) {
        waiting.entrySet().removeIf(entry -> now - entry.getValue() > 1);
        waiting.put(id, now);
        if (now < fireAt) return false;
        if (priority != null && now < priorityUntil) return id.equals(priority);
        if (!waiting.firstEntry().getKey().equals(id)) return false;
        // Rotate even on a failed TaCZ attempt or during acquisition.
        waiting.remove(id);
        return true;
    }

    void fired(UUID id, int now, int gap) {
        waiting.remove(id);
        fireAt = now + Math.clamp(gap, 3, 7);
    }

    boolean mayThrow(int now) { return now >= nextThrow; }
    void threw(int now) { nextThrow = now + 42; }

    static boolean permittedUtility(String namespace, String kind) {
        return "cs2".equals(namespace) && ("he".equals(kind) || "flash".equals(kind) || "teargas".equals(kind));
    }

    static boolean nonFrontal(Vec3 offset, Vec3 forward) {
        return offset.dot(forward) <= .40 * offset.horizontalDistance();
    }
}
