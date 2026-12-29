package com.sandrone.cs2ai;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

/** One memory per bot. Copies observations, never retains actors or consults a live position. */
final class RaidContacts {
    private static final int ZONE_SIGHT_TICKS = 60;

    enum Source { SIGHT, REPORT, PROXIMITY, HIT, SOUND }

    record Fix(UUID player, Vec3 point, int tick, UUID observer, Source source, int parts, Vec3 motion) {
        static Fix signal(UUID player, Vec3 point, int now, UUID observer, Source source) {
            return new Fix(player, point, now, observer, source, 0, Vec3.ZERO);
        }

        Fix relayed() {
            return new Fix(player, point, tick, observer, Source.REPORT, parts, motion);
        }

        boolean fresh(int now, int window) { return now >= tick && now - tick <= window; }
    }

    private static final class Track {
        Fix visual, report, sound;
        int zoneSightUntil;
    }

    private final Map<UUID, Track> tracks = new HashMap<>();

    Fix see(UUID player, Vec3 point, int now, UUID observer, int parts, boolean inZone) {
        var track = tracks.computeIfAbsent(player, ignored -> new Track());
        // An observation beyond the boundary can update the fix, never extend its own permission.
        if (inZone) track.zoneSightUntil = now + ZONE_SIGHT_TICKS;
        var old = track.visual;
        var motion = Vec3.ZERO;
        if (old != null && now == old.tick + 1) {
            var delta = point.subtract(old.point);
            if (delta.horizontalDistanceSqr() <= .64 && Math.abs(delta.y) <= 1.25)
                motion = delta.multiply(1, 0, 1);
        }
        track.visual = new Fix(player, point, now, observer, Source.SIGHT, parts, motion);
        return track.visual;
    }

    boolean receive(Fix fix, int now) {
        if (fix == null || fix.source == Source.SIGHT || !fix.fresh(now, 160)) return false;
        var track = tracks.computeIfAbsent(fix.player, ignored -> new Track());
        if (fix.source == Source.SOUND || fix.source == Source.HIT) {
            if (track.sound != null && (track.sound.tick > fix.tick || track.sound.tick == fix.tick
                    && (fix.source != Source.HIT || track.sound.source == Source.HIT))) return false;
            track.sound = fix;
            return true;
        }
        if (track.visual != null && track.visual.tick >= fix.tick
                || track.report != null && track.report.tick >= fix.tick) return false;
        track.report = fix;
        return true;
    }

    Fix sight(UUID id) {
        var track = tracks.get(id);
        return track == null ? null : track.visual;
    }

    boolean recentZoneSight(UUID id, int now) {
        var track = tracks.get(id);
        return track != null && now < track.zoneSightUntil;
    }

    // Pick the newest confirmed location of this opponent. A sound is only a direction
    // for the subsequent sweep; a report is never promoted into a personal sighting.
    Fix search(UUID id, int now, int lifetime, RaidOrders group) {
        Track track = tracks.get(id);
        var best = track == null ? null : track.visual;
        if (track != null && track.report != null && (best == null || track.report.tick > best.tick))
            best = track.report;
        var shared = group == null ? null : group.recentIntel(id, now);
        if (shared != null && (best == null || shared.tick() > best.tick))
            best = new Fix(id, shared.point(), shared.tick(), shared.observer(), Source.REPORT, 0, shared.motion());
        return best != null && best.fresh(now, lifetime) ? best : null;
    }

    Vec3 sweep(Fix fix, int now) {
        var track = tracks.get(fix.player);
        if (track != null && track.sound != null && track.sound.tick > fix.tick && track.sound.fresh(now, 160)) {
            var toward = track.sound.point.subtract(fix.point);
            if (toward.horizontalDistanceSqr() > .25) return toward;
        }
        return fix.motion;
    }

    void forget(UUID id) { tracks.remove(id); }
    void clear() { tracks.clear(); }
}
