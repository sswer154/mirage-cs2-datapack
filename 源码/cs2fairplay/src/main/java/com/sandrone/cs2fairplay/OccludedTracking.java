package com.sandrone.cs2fairplay;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Server-observed tracking through solid blocks. This is a replay cue, not a client integrity check. */
final class OccludedTracking {
    private static final boolean SHARED_GEOMETRY = net.neoforged.fml.ModList.get().getModContainerById("cs2grenade")
            .map(mod -> mod.getModInfo().getVersion().compareTo(
                    new org.apache.maven.artifact.versioning.DefaultArtifactVersion("0.1.15")) >= 0).orElse(false);
    static final int INTERVAL = 5;
    private static final int EPISODE_COOLDOWN = 40;
    private static final int RECENT_VISIBILITY = 40;
    static final int MAX_EVIDENCE = 20;

    record Context(int serverTick, int round, String tracking, float yaw, float pitch, int rttMillis,
                   Integer targetFireTick) {}

    record Episode(UUID target, String targetId, int startTick, int endTick,
                   double bearingTurnDegrees, double viewTurnDegrees, Context startContext, Context endContext) {}

    private record Trace(UUID target, int start, int last, Vec3 eye, Vec3 direction, Vec3 bearing,
                         boolean recorded, Context startContext) {}

    private final List<Episode> evidence = new ArrayList<>();
    private Trace trace;
    private UUID lastVisibleTarget;
    private int lastVisibleTick;
    private int lastEpisode = -EPISODE_COOLDOWN;

    List<Episode> evidence() {
        return evidence;
    }

    Episode sample(Player viewer, List<? extends Player> players, int tick, MatchReview.Config config) {
        Vec3 eye = viewer.getEyePosition();
        Vec3 direction = viewer.getLookAngle();
        Vec3 end = eye.add(direction.scale(config.maxRange()));
        Player target = alignedTarget(viewer, players, eye, end);
        if (target == null) {
            trace = null;
            return null;
        }

        UUID id = target.getUUID();
        if (!occluded(viewer, target, eye)) {
            lastVisibleTarget = id;
            lastVisibleTick = tick;
            trace = null;
            return null;
        }
        if (id.equals(lastVisibleTarget) && tick - lastVisibleTick < RECENT_VISIBILITY) return null;

        Vec3 bearing = target.getBoundingBox().getCenter().subtract(eye).normalize();
        int size = evidence.size();
        Context context = viewer instanceof ServerPlayer observer && target instanceof ServerPlayer opponent
                ? InputAuditServer.observation(observer, opponent, tick) : null;
        observe(id, target.getScoreboardName(), tick, eye, direction, bearing, config, context);
        return evidence.size() == size ? null : evidence.getLast();
    }

    void observe(UUID id, String targetId, int tick, Vec3 eye, Vec3 direction, Vec3 bearing, MatchReview.Config config) {
        observe(id, targetId, tick, eye, direction, bearing, config, null);
    }

    private void observe(UUID id, String targetId, int tick, Vec3 eye, Vec3 direction, Vec3 bearing,
                         MatchReview.Config config, Context context) {
        if (trace == null || !trace.target().equals(id) || tick - trace.last() != INTERVAL
                || eye.distanceToSqr(trace.eye()) > 0.64) {
            trace = new Trace(id, tick, tick, eye, direction, bearing, false, context);
            return;
        }

        boolean recorded = trace.recorded();
        if (!recorded && tick - trace.start() >= config.minTrackingTicks() && tick - lastEpisode >= EPISODE_COOLDOWN) {
            double targetTurn = angleDegrees(trace.bearing(), bearing);
            double lookTurn = angleDegrees(trace.direction(), direction);
            if (targetTurn >= config.minTurnDegrees() && lookTurn >= config.minTurnDegrees()) {
                if (evidence.size() < MAX_EVIDENCE) {
                    evidence.add(new Episode(id, targetId, trace.start(), tick, targetTurn, lookTurn, trace.startContext(), context));
                }
                lastEpisode = tick;
                recorded = true;
            }
        }
        trace = new Trace(id, trace.start(), tick, trace.eye(), trace.direction(), trace.bearing(), recorded, trace.startContext());
    }

    static double angleDegrees(Vec3 a, Vec3 b) {
        return Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, a.dot(b)))));
    }

    private static Player alignedTarget(Player viewer, List<? extends Player> players, Vec3 eye, Vec3 end) {
        Player closest = null;
        double distance = eye.distanceToSqr(end);
        if (viewer.getTeam() == null) return null;
        for (var other : players) {
            if (!isOpponent(viewer, other)
                    || other.level() != viewer.level() || !other.isAlive() || other.isSpectator()) continue;
            var hit = other.getBoundingBox().clip(eye, end);
            if (hit.isEmpty()) continue;
            double candidate = hit.get().distanceToSqr(eye);
            if (candidate < distance) {
                closest = other;
                distance = candidate;
            }
        }
        return closest;
    }

    private static boolean isOpponent(Player viewer, Player other) {
        if (other == viewer || viewer.getTeam() == null || other.getTeam() == null) return false;
        String a = viewer.getTeam().getName();
        String b = other.getTeam().getName();
        if (a.equals("cs2_t")) return b.equals("cs2_ct");
        if (a.equals("cs2_ct")) return b.equals("cs2_t");
        if (a.startsWith("cs2dm_t_")) return b.startsWith("cs2dm_ct_");
        if (a.startsWith("cs2dm_ct_")) return b.startsWith("cs2dm_t_");
        if (a.startsWith("cs2dm_s_")) return b.startsWith("cs2dm_s_") && !a.equals(b);
        return false;
    }

    private static boolean occluded(Player viewer, Player target, Vec3 eye) {
        var box = target.getBoundingBox();
        var centre = box.getCenter();
        var lower = new Vec3(centre.x, box.minY + box.getYsize() * .25, centre.z);
        return solidWallBetween(viewer, eye, target.getEyePosition())
                && solidWallBetween(viewer, eye, centre)
                && solidWallBetween(viewer, eye, lower);
    }

    static boolean solidWallBetween(Player viewer, Vec3 start, Vec3 end) {
        return solidWallBetween(viewer, start, end, false);
    }

    static boolean solidWallBetween(Player viewer, Vec3 start, Vec3 end, boolean vanillaOnly) {
        if (SHARED_GEOMETRY) return com.sandrone.cs2grenade.VisibilityGeometry.solidWallBetween(viewer, start, end, vanillaOnly);
        var level = viewer.level();
        var hit = level.clip(new ClipContext(start, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, viewer));
        if (hit.getType() != HitResult.Type.BLOCK || hit.getLocation().distanceToSqr(start) + .01 >= end.distanceToSqr(start)) return false;
        var block = level.getBlockState(hit.getBlockPos());
        return block.isSolidRender(level, hit.getBlockPos())
                && (!vanillaOnly || net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(block.getBlock()).getNamespace().equals("minecraft"));
    }
}
