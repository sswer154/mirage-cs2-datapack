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
        if (id.equals(flanker)) flanker = null;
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

    void slowFlank(UUID id, int now) {
        // A 9-block route at .22 * .54 takes 76 ticks. Do not let another lane acquire it midway.
        if (ownsFlank(id, now)) flankDeadline = now + 84;
    }

    boolean ownsFlank(UUID id, int now) { return id.equals(flanker) && now < flankDeadline; }

    void endFlank(UUID id, int now) {
        if (id.equals(flanker)) {
            flanker = null;
            nextFlank = now + 8;
        }
    }

    // Reserve Wedge's short window during the slide. A stale reservation expires
    // even if a chunk stops ticking. Every shot must still respect fireAt.
    void prioritize(UUID id, int now) {
        priority = id;
        priorityUntil = now + 2;
    }

    boolean ready(UUID id, int now) {
        waiting.entrySet().removeIf(entry -> now - entry.getValue() > 1);
        waiting.put(id, now);
        if (now < fireAt) return false;
        if (priority != null && now < priorityUntil) return id.equals(priority);
        return waiting.firstEntry().getKey().equals(id);
    }

    // Advance only on an actual trigger opportunity. Waiting for the zone's slot
    // must not keep handing the same two members every slot in consecutive pairs.
    void rotate(UUID id) { waiting.remove(id); }

    boolean permit(UUID id, int now) {
        if (!ready(id, now)) return false;
        rotate(id);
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
