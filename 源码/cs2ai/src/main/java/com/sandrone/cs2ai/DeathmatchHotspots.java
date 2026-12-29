package com.sandrone.cs2ai;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/** Per-dimension rolling combat hotspot tracker and death-trap penalty scorer for Deathmatch. */
final class DeathmatchHotspots {
    static final int TTL_TICKS = 220;
    static final int TRAP_TTL_TICKS = 440;
    static final double CLUSTER_RADIUS = 10.0;
    static final double CLUSTER_RADIUS_SQR = CLUSTER_RADIUS * CLUSTER_RADIUS;
    static final double WEIGHT_SHOT = 1.0;
    static final double WEIGHT_HIT = 1.5;
    static final double WEIGHT_KILL = 2.5;

    private static final Map<ResourceKey<Level>, Tracker> LEVELS = new HashMap<>();

    static final class Cluster {
        Vec3 center;
        double heat;
        int lastTick;

        Cluster(Vec3 center, double heat, int lastTick) {
            this.center = center;
            this.heat = heat;
            this.lastTick = lastTick;
        }

        double decayedHeat(int now) {
            int age = Math.max(0, now - lastTick);
            if (age >= TTL_TICKS) return 0.0;
            return heat * (1.0 - age / (double) TTL_TICKS);
        }
    }

    static final class Trap {
        final Vec3 pos;
        int count;
        int lastTick;

        Trap(Vec3 pos, int lastTick) {
            this.pos = pos;
            this.count = 1;
            this.lastTick = lastTick;
        }

        double penalty(int now) {
            int age = Math.max(0, now - lastTick);
            if (age >= TRAP_TTL_TICKS) return 0.0;
            return Math.min(8.0, count * 2.2) * (1.0 - age / (double) TRAP_TTL_TICKS);
        }
    }

    static final class Tracker {
        private static final int MAX_CLUSTERS = 24;
        private static final int MAX_TRAPS = 20;
        final List<Cluster> clusters = new ArrayList<>();
        final List<Trap> traps = new ArrayList<>();

        void prune(int now) {
            clusters.removeIf(c -> now - c.lastTick >= TTL_TICKS);
            traps.removeIf(t -> now - t.lastTick >= TRAP_TTL_TICKS);
        }

        void record(Vec3 pos, double weight, int now) {
            if (pos == null || weight <= 0) return;
            prune(now);
            Cluster nearest = null;
            double bestDist = CLUSTER_RADIUS_SQR;
            for (var c : clusters) {
                double d = c.center.distanceToSqr(pos);
                if (d <= bestDist) {
                    bestDist = d;
                    nearest = c;
                }
            }
            if (nearest != null) {
                double current = nearest.decayedHeat(now);
                double next = Math.min(20.0, current + weight);
                double blend = weight / Math.max(0.01, current + weight);
                nearest.center = nearest.center.lerp(pos, Math.clamp(blend, 0.1, 0.5));
                nearest.heat = next;
                nearest.lastTick = now;
                return;
            }
            if (clusters.size() >= MAX_CLUSTERS) {
                clusters.sort((a, b) -> Double.compare(a.decayedHeat(now), b.decayedHeat(now)));
                clusters.removeFirst();
            }
            clusters.add(new Cluster(pos, weight, now));
        }

        void recordDeath(Vec3 pos, int now) {
            record(pos, WEIGHT_KILL, now);
            for (var trap : traps) {
                if (trap.pos.distanceToSqr(pos) <= CLUSTER_RADIUS_SQR) {
                    trap.count = Math.min(6, trap.count + 1);
                    trap.lastTick = now;
                    return;
                }
            }
            if (traps.size() >= MAX_TRAPS) traps.removeFirst();
            traps.add(new Trap(pos, now));
        }

        double trapPenalty(Vec3 point, Collection<Vec3> ownDeaths, int now) {
            double penalty = 0.0;
            for (var trap : traps) {
                if (trap.pos.distanceToSqr(point) <= CLUSTER_RADIUS_SQR) {
                    penalty += trap.penalty(now);
                }
            }
            if (ownDeaths != null) {
                for (var death : ownDeaths) {
                    if (death != null && death.distanceToSqr(point) <= CLUSTER_RADIUS_SQR) {
                        penalty += 3.5;
                    }
                }
            }
            return penalty;
        }

        Vec3 pickTarget(Vec3 botPos, Collection<Vec3> ownDeaths, int now, Random random) {
            prune(now);
            if (clusters.isEmpty()) return null;
            record Scored(Vec3 center, double score) {}
            List<Scored> ranked = new ArrayList<>();
            for (var c : clusters) {
                double heat = c.decayedHeat(now);
                if (heat <= 0.15) continue;
                double dist = botPos.distanceTo(c.center);
                if (dist < 6.0) continue;
                // Sweet spot around 16..42 blocks away so bots route into active skirmishes efficiently.
                double distAffinity = dist <= 45.0 ? 1.0 : Math.max(0.35, 45.0 / dist);
                double score = heat * distAffinity - trapPenalty(c.center, ownDeaths, now);
                if (score > 0.25) ranked.add(new Scored(c.center, score));
            }
            if (ranked.isEmpty()) return null;
            ranked.sort((a, b) -> Double.compare(b.score(), a.score()));
            int choices = Math.min(3, ranked.size());
            double top = ranked.getFirst().score();
            List<Scored> finalists = new ArrayList<>(choices);
            for (int i = 0; i < choices; i++) {
                if (ranked.get(i).score() >= top * 0.65) finalists.add(ranked.get(i));
            }
            return finalists.get(random.nextInt(finalists.size())).center();
        }
    }

    private DeathmatchHotspots() {}

    static Tracker tracker(ResourceKey<Level> dimension) {
        return LEVELS.computeIfAbsent(dimension, ignored -> new Tracker());
    }

    static void recordShot(Level level, Vec3 pos, int now) {
        if (level != null) tracker(level.dimension()).record(pos, WEIGHT_SHOT, now);
    }

    static void recordHit(Level level, Vec3 pos, int now) {
        if (level != null) tracker(level.dimension()).record(pos, WEIGHT_HIT, now);
    }

    static void recordKill(Level level, Vec3 pos, int now) {
        if (level != null) tracker(level.dimension()).recordDeath(pos, now);
    }

    static Vec3 pickTarget(Level level, Vec3 botPos, Collection<Vec3> ownDeaths, int now, Random random) {
        if (level == null) return null;
        return tracker(level.dimension()).pickTarget(botPos, ownDeaths, now, random);
    }

    static void clear(Level level) {
        if (level != null) LEVELS.remove(level.dimension());
    }

    static void clearAll() {
        LEVELS.clear();
    }
}
