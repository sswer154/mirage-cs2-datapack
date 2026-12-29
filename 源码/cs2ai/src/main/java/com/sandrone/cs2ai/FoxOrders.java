package com.sandrone.cs2ai;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

/** Per encounter and zone. An assault is a movement order only, never a target or firing permit. */
final class FoxOrders {
    static final int ASSAULT = 80 * 20;
    private static final int BURST = 40;
    private final Map<UUID, Trail> trails = new HashMap<>();
    private UUID pusher, opponent;
    private int until, nextPush;

    private static final class Trail {
        Vec3 last, start, away, facing;
        int tick, since, assaultUntil;
        boolean inside;

        void see(Vec3 feet, Vec3 observer, Vec3 look, boolean legal, int now) {
            if (last != null && now <= tick) return;
            boolean moving = legal && inside && last != null && now == tick + 1
                    && Math.abs(feet.y - last.y) <= 1.25
                    && feet.subtract(last).horizontalDistanceSqr() <= .64;
            if (!legal) assaultUntil = 0;
            // Project actual displacement onto a fixed axis. Swapping observers, a bot backing
            // away and a lateral strafe must not look like a fleeing player.
            if (!moving || feet.subtract(last).dot(away) < .10 || now - since > 24) {
                start = feet;
                since = now;
                away = feet.subtract(observer).multiply(1, 0, 1).normalize();
            } else if (now - since >= 14 && feet.subtract(start).dot(away) >= 3.2
                    && now >= assaultUntil) {
                assaultUntil = now + ASSAULT;
            }
            facing = look.multiply(1, 0, 1).normalize();
            tick = now;
            last = feet;
            inside = legal;
        }
    }

    void see(UUID id, Vec3 position, Vec3 from, Vec3 facing, boolean inside, int now) {
        trails.computeIfAbsent(id, unused -> new Trail()).see(position, from, facing, inside, now);
        if (!inside && id.equals(opponent)) release(pusher);
    }

    boolean assault(UUID id, int now) {
        var t = trails.get(id);
        return t != null && t.inside && now < t.assaultUntil;
    }

    Vec3 facing(UUID id, Vec3 seen, int now) {
        var t = trails.get(id);
        return t != null && t.inside && now - t.tick <= 40 && t.facing.lengthSqr() > .5
                && t.last.distanceToSqr(seen) <= 4 ? t.facing : null;
    }

    boolean pressing(UUID member, UUID id, int now) {
        return now < until && member.equals(pusher) && id.equals(opponent);
    }

    /** A single lane advances while the rest provide overwatch. Repeated polling cannot extend a burst. */
    boolean press(UUID member, UUID id, int now, boolean canStart) {
        if (pressing(member, id, now)) return true;
        var t = trails.get(id);
        if (!canStart || now < nextPush || t == null || !t.inside || t.tick != now || assault(id, now)) return false;
        pusher = member;
        opponent = id;
        until = now + BURST;
        nextPush = until + 40;
        return true;
    }

    void release(UUID member) {
        if (pusher != null && pusher.equals(member)) {
            pusher = opponent = null;
            until = 0;
        }
    }

    void forget(UUID id) {
        trails.remove(id);
        if (id.equals(opponent) || id.equals(pusher)) release(pusher);
    }
}
