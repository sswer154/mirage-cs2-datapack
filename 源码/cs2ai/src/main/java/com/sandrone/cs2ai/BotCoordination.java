package com.sandrone.cs2ai;

import java.util.*;
import net.minecraft.world.phys.Vec3;

final class BotCoordination {
    enum Duty { ENTRY, SUPPORT, FLANK, ANCHOR }
    static Duty duty(int index, int count) {
        if (index == 0) return Duty.ENTRY;
        if (index == 1 || count >= 6 && index == 3) return Duty.FLANK;
        if (count >= 4 && index == count - 1) return Duty.ANCHOR;
        return Duty.SUPPORT;
    }
    private record Risk(Vec3 point, int at, int ttl) {}
    private final ArrayDeque<Risk> risks = new ArrayDeque<>();
    void lost(Vec3 point, int now, int ttl) {
        if (risks.size() == 16) risks.removeFirst();
        risks.addLast(new Risk(point, now, ttl));
    }
    double cost(Vec3 from, Vec3 to, int now) {
        risks.removeIf(r -> now - r.at >= r.ttl);
        if (risks.isEmpty()) return 0;
        Vec3 delta = to.subtract(from);
        double total = 0;
        for (var r : risks) {
            double t = Math.clamp(r.point.subtract(from).dot(delta) / Math.max(.01, delta.lengthSqr()), 0, 1);
            double d = from.add(delta.scale(t)).distanceTo(r.point);
            total += Math.max(0, 8 - d) * (1 - (now - r.at) / (double)r.ttl);
        }
        return Math.min(24, total);
    }
    void clear() { risks.clear(); }

    static double exitCrowding(Vec3 axis, Vec3 offset) {
        if (offset.horizontalDistanceSqr() < .04) return 0;
        double alignment = axis.dot(offset.multiply(1, 0, 1).normalize());
        return Math.max(0, (alignment - .80) * 18);
    }

    static boolean allies(TrainingBot a, TrainingBot b) {
        if (a.mode != b.mode || a.level() != b.level()) return false;
        if (a.raid != null || b.raid != null) return a.raid != null && a.raid.sameZone(b);
        return switch (a.mode) {
            case EXPEDITION -> !a.expeditionGroup.isEmpty() && a.expeditionGroup.equals(b.expeditionGroup);
            case DEATHMATCH -> a.getTeam() != null && a.getTeam() == b.getTeam();
            case TRAINING -> false;
        };
    }

    // Elect from actual recipients only. Prefer the incumbent while it can keep moving.
    private static void assignDeaths(List<TrainingBot> bots, int now) {
        var eligible = new LinkedHashMap<TrainingBot, Vec3>();
        for (var bot : bots) {
            Vec3 point = bot.brain.deathInquiry(now);
            if (point == null) bot.brain.deathAssigned = false;
            else eligible.put(bot, point);
        }
        while (!eligible.isEmpty()) {
            var first = eligible.pollFirstEntry();
            var owner = first.getKey();
            Vec3 point = first.getValue();
            for (var it = eligible.entrySet().iterator(); it.hasNext();) {
                var row = it.next();
                var peer = row.getKey();
                if (!allies(first.getKey(), peer) || row.getValue().distanceToSqr(point) > 16) continue;
                if (peer.brain.deathAssigned || !owner.brain.deathAssigned
                        && peer.distanceToSqr(point) < owner.distanceToSqr(point)) {
                    owner.brain.deathAssigned = false;
                    owner = peer;
                } else peer.brain.deathAssigned = false;
                it.remove();
            }
            owner.brain.deathAssigned = true;
        }
    }

    // Elect investigators only among bots that actually received the sound.
    static void dispatch(List<TrainingBot> bots, int now) {
        assignDeaths(bots, now);
        // Complete the team's copy before electing a replacement. Keep newer sounds intact.
        for (var b : bots) {
            if (!b.brain.assigned) continue;
            var point = b.brain.inquiry(now);
            if (point == null || b.distanceToSqr(point) >= 4) continue;
            for (var peer : bots) if (peer != b && allies(b, peer)) peer.brain.completedInquiry(b.brain, now);
            b.brain.completedInquiry(b.brain, now);
        }
        var pending = new LinkedHashMap<TrainingBot, Vec3>();
        for (var b : bots) {
            var point = b.brain.inquiry(now);
            b.brain.assigned = false;
            if (point != null) pending.put(b, point);
        }
        while (!pending.isEmpty()) {
            var first = pending.pollFirstEntry();
            var b = first.getKey();
            var point = first.getValue();
            TrainingBot nearest = b;
            for (var it = pending.entrySet().iterator(); it.hasNext();) {
                var row = it.next();
                var peer = row.getKey();
                if (!allies(b, peer) || row.getValue().distanceToSqr(point) > 36) continue;
                if (peer.distanceToSqr(point) < nearest.distanceToSqr(point)) nearest = peer;
                it.remove();
            }
            nearest.brain.assigned = true;
        }
    }

    static List<Vec3> activeAllyWaypoints(TrainingBot self, List<TrainingBot> peers, int now) {
        if (peers == null || peers.isEmpty()) return List.of();
        List<Vec3> points = new ArrayList<>();
        for (var peer : peers) {
            if (peer == self || !peer.isAlive() || peer.level() != self.level() || !allies(self, peer)) continue;
            Vec3 flank = peer.brain.activeFlankWaypoint(now);
            if (flank != null) {
                points.add(flank);
                continue;
            }
            Vec3 lane = peer.brain.activeLaneWaypoint(now);
            if (lane != null) {
                points.add(lane);
                continue;
            }
            points.add(peer.position());
        }
        return points;
    }

    static int activeFlankers(TrainingBot self, List<TrainingBot> peers, int now) {
        if (peers == null || peers.isEmpty()) return 0;
        int count = 0;
        for (var peer : peers) {
            if (peer != self && peer.isAlive() && peer.level() == self.level()
                    && allies(self, peer) && peer.brain.isFlanking(now)) {
                count++;
            }
        }
        return count;
    }

    static double minDistanceTo(Vec3 candidate, List<Vec3> points) {
        if (points.isEmpty()) return 24.0;
        double minSqr = Double.POSITIVE_INFINITY;
        for (Vec3 point : points) {
            double d = candidate.distanceToSqr(point);
            if (d < minSqr) minSqr = d;
        }
        return Math.sqrt(minSqr);
    }
}
