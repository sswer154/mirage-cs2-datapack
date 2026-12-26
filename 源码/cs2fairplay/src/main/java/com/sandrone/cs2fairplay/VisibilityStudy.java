package com.sandrone.cs2fairplay;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

final class VisibilityStudy {
    static final String FILE = "visibility-study.tsv";
    private static final int INTERVAL = 5;
    private static final int RANGE_BLOCKS = 64;
    private static final double SIDE_MARGIN = 2.0;
    private static final int HOLD_TICKS = 10;
    private static final int MAX_SAMPLE_GAP = 15;
    private static final int CACHE_TICKS = 10;
    private static final int MAX_PAIRS_PER_PASS = 64;
    private static final long PASS_BUDGET_NANOS = 1_500_000;
    private static final long SLOW_TICK_NANOS = 80_000_000;
    private static final long HIGH_MSPT_NANOS = 45_000_000;
    private static final int MAX_RTT_MILLIS = 150;
    private static final int MAX_FILTERED_PAIRS = 50;
    private static final Vec3 JUMP_MARGIN = new Vec3(0, 0.7, 0);
    private static final double LEAD_TICKS = 4.0;
    private static final double MAX_VELOCITY_LEAD = 1.5;
    private static final double MIN_LEAD_SPEED = 0.05;
    private static final double MAX_LEAD_SPEED = 1.2;
    private static final int MAX_MOTION_GAP = 15;

    enum Mode { OFF, SHADOW, FILTER }
    enum Geometry { OPEN, MARGIN_OPEN, WALL, SMOKE, UNAVAILABLE }

    static boolean isOccluded(Geometry geometry) {
        return geometry == Geometry.WALL || geometry == Geometry.SMOKE;
    }

    private record Pair(UUID viewer, UUID target) {}
    private record TrackedPair(ServerPlayer viewer, ServerPlayer target) {}
    private record CellGeometry(BlockPos viewer, BlockPos target, int expires) {}
    record MotionSample(ResourceKey<Level> dimension, Vec3 pos, int tick, Vec3 lead) {}

    static final class Window {
        private int lastTick = -MAX_SAMPLE_GAP - 1;
        private int blockedSince;
        private int blockedSamples;
        private boolean candidate;

        boolean observe(Geometry geometry, int tick) {
            boolean consecutive = tick - lastTick <= MAX_SAMPLE_GAP;
            boolean blocked = isOccluded(geometry);
            if (!blocked || !consecutive || blockedSamples == 0) {
                blockedSince = tick;
                blockedSamples = 0;
            }
            if (blocked) blockedSamples++;
            candidate = blockedSamples >= 3 && tick - blockedSince >= HOLD_TICKS;
            lastTick = tick;
            return candidate;
        }
    }

    private static final class PairState {
        final Window window = new Window();
        CellGeometry margin;
        Geometry lastGeometry;
    }

    private final AuditJournal journal;
    private final Path pendingFile;
    private final Mode mode;
    private final Map<Pair, PairState> studies = new HashMap<>();
    private final Map<Pair, TrackedPair> filtered = new HashMap<>();
    private final Map<ServerPlayer, MotionSample> motions = new IdentityHashMap<>();
    private int cursor;
    private int round = -1;
    private int passes;
    private int clippedPasses;
    private long pairs;
    private long candidates;
    private long unavailable;
    private long directOpenAfterCandidate;
    private long totalNanos;
    private long maxNanos;
    private long lastTickNanos;
    private int resumeAt;
    private long filteredStarts;
    private long filteredRestores;

    VisibilityStudy(Path directory, Mode mode) throws IOException {
        this.mode = mode;
        pendingFile = directory.resolve(FILE + ".pending");
        journal = new AuditJournal(pendingFile, 4L * 1024 * 1024);
        journal.write(0, 0, "mode", mode.name().toLowerCase(Locale.ROOT)
                + " interval_ticks=5 hold_ticks=10 range_blocks=" + RANGE_BLOCKS + " pass_budget_us=1500");
    }

    static LiteralArgumentBuilder<CommandSourceStack> command() {
        return Commands.literal("visibility")
                .then(Commands.literal("on").executes(c -> InputAuditServer.setVisibilityStudy(c.getSource(), Mode.SHADOW)))
                .then(Commands.literal("filter").requires(source -> source.hasPermission(4))
                        .executes(c -> InputAuditServer.setVisibilityStudy(c.getSource(), Mode.FILTER)))
                .then(Commands.literal("off").executes(c -> InputAuditServer.setVisibilityStudy(c.getSource(), Mode.OFF)))
                .then(Commands.literal("status").executes(c -> InputAuditServer.visibilityStudyStatus(c.getSource())));
    }

    Mode mode() { return mode; }

    boolean blocks(ServerPlayer viewer, ServerPlayer target) {
        if (mode != Mode.FILTER || filtered.isEmpty()) return false;
        var value = filtered.get(new Pair(viewer.getUUID(), target.getUUID()));
        return value != null && value.viewer() == viewer && value.target() == target && canFilter(viewer, target);
    }

    void tick(MinecraftServer server, int tick, int currentRound, boolean combat) {
        if (!combat || round != currentRound) {
            restoreAll(tick, "phase");
            studies.clear();
            motions.clear();
            cursor = 0;
            round = currentRound;
        }
        long start = System.nanoTime();
        boolean tickGap = lastTickNanos != 0 && start - lastTickNanos >= SLOW_TICK_NANOS;
        lastTickNanos = start;
        if (!combat) return;

        if (tickGap || server.getAverageTickTimeNanos() >= HIGH_MSPT_NANOS) {
            if (tick >= resumeAt || !filtered.isEmpty()) journal.write(tick, round, "fail_open", "server_slow");
            resumeAt = tick + 20;
            restoreAll(tick, "server_slow");
            studies.clear();
            motions.clear();
        }
        if (tick < resumeAt) return;
        recheckFiltered(tick, start);
        if (tick % INTERVAL != 0) return;

        List<ServerPlayer> players = server.getPlayerList().getPlayers().stream()
                .filter(MatchFairPlay::participant)
                .filter(p -> p.isAlive() && !p.isSpectator() && MatchFairPlay.score(server, p, "cs2_alive") == 1)
                .toList();
        motions.entrySet().removeIf(e -> e.getKey().isRemoved() || tick - e.getValue().tick() > MAX_MOTION_GAP);
        int count = players.size();
        if (count < 2) return;
        int combinations = count * count;
        int inspected = 0;
        for (; inspected < Math.min(combinations, MAX_PAIRS_PER_PASS); inspected++) {
            if (System.nanoTime() - start >= PASS_BUDGET_NANOS) break;
            int index = cursor++ % combinations;
            var viewer = players.get(index / count);
            var target = players.get(index % count);
            if (viewer.getTeam() == target.getTeam() || viewer.level() != target.level()
                    || viewer.distanceToSqr(target) > RANGE_BLOCKS * RANGE_BLOCKS) continue;
            sample(viewer, target, tick, currentRound);
        }
        cursor %= combinations;
        studies.values().removeIf(s -> tick - s.window.lastTick > MAX_SAMPLE_GAP);
        long nanos = System.nanoTime() - start;
        passes++;
        if (inspected < combinations) clippedPasses++;
        totalNanos += nanos;
        maxNanos = Math.max(maxNanos, nanos);
        if (tick % 100 == 0) {
            journal.write(tick, round, "snapshot", stats() + " server_mspt=" + ms(server.getAverageTickTimeNanos()));
            journal.flush();
        }
    }

    private void sample(ServerPlayer viewer, ServerPlayer target, int tick, int round) {
        var pair = new Pair(viewer.getUUID(), target.getUUID());
        boolean filteredNow = filtered.containsKey(pair);
        if (!filteredNow && !viewer.serverLevel().getChunkSource().chunkMap.getPlayersWatching(target).contains(viewer)) {
            studies.remove(pair);
            return;
        }
        var state = studies.computeIfAbsent(pair, ignored -> new PairState());
        Geometry geometry = filteredNow
                ? (state.lastGeometry == Geometry.SMOKE ? Geometry.SMOKE : Geometry.WALL)
                : geometry(viewer, target, state, tick);
        boolean hadCandidate = state.window.candidate && tick - state.window.lastTick <= MAX_SAMPLE_GAP;
        boolean candidate = state.window.observe(geometry, tick);
        pairs++;
        if (candidate) candidates++;
        if (geometry == Geometry.UNAVAILABLE) unavailable++;
        if (hadCandidate && geometry == Geometry.OPEN) directOpenAfterCandidate++;
        if (state.lastGeometry != geometry || hadCandidate != candidate) {
            journal.write(tick, round, "pair", viewer.getScoreboardName() + " " + viewer.getUUID()
                    + " -> " + target.getScoreboardName() + " " + target.getUUID()
                    + " " + geometry.name() + " candidate=" + candidate
                    + " viewer_rtt_ms=" + viewer.connection.latency() + " target_rtt_ms=" + target.connection.latency());
        }
        state.lastGeometry = geometry;
        if (candidate && !filteredNow && canFilter(viewer, target) && filtered.size() < MAX_FILTERED_PAIRS) {
            filtered.put(pair, new TrackedPair(viewer, target));
            if (mode == Mode.FILTER) VisibilityTracking.refresh(viewer, target);
            filteredStarts++;
            journal.write(tick, round, mode == Mode.FILTER ? "filter_drop" : "shadow_drop",
                    viewer.getScoreboardName() + " -> " + target.getScoreboardName());
        }
    }

    private boolean canFilter(ServerPlayer viewer, ServerPlayer target) {
        if (viewer.connection == null || target.connection == null || viewer.level() != target.level()
                || viewer.getCamera() != viewer || viewer.isSpectator() || target.isSpectator()
                || !viewer.isAlive() || !target.isAlive() || viewer.getTeam() == target.getTeam()
                || viewer.distanceToSqr(target) > RANGE_BLOCKS * RANGE_BLOCKS
                || viewer.connection.latency() >= MAX_RTT_MILLIS || target.connection.latency() >= MAX_RTT_MILLIS) return false;
        var server = viewer.getServer();
        return MatchFairPlay.participant(viewer) && MatchFairPlay.participant(target)
                && MatchFairPlay.score(server, viewer, "cs2_alive") == 1
                && MatchFairPlay.score(server, target, "cs2_alive") == 1;
    }

    private void recheckFiltered(int tick, long start) {
        var iterator = filtered.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            var tracked = entry.getValue();
            var state = studies.get(entry.getKey());
            String reason;
            if (System.nanoTime() - start >= PASS_BUDGET_NANOS) reason = "budget";
            else if (state == null || !canFilter(tracked.viewer(), tracked.target())) reason = "unavailable";
            else {
                var geometry = geometry(tracked.viewer(), tracked.target(), state, tick);
                if (isOccluded(geometry)) {
                    state.lastGeometry = geometry;
                    continue;
                }
                reason = geometry.name().toLowerCase(Locale.ROOT);
            }
            iterator.remove();
            studies.remove(entry.getKey());
            restore(tracked, tick, reason);
        }
    }

    private void restoreAll(int tick, String reason) {
        if (filtered.isEmpty()) return;
        var previous = List.copyOf(filtered.values());
        filtered.clear();
        for (var tracked : previous) restore(tracked, tick, reason);
    }

    private void restore(TrackedPair tracked, int tick, String reason) {
        if (mode == Mode.FILTER) VisibilityTracking.refresh(tracked.viewer(), tracked.target());
        filteredRestores++;
        journal.write(tick, round, mode == Mode.FILTER ? "filter_restore" : "shadow_restore", tracked.viewer().getScoreboardName()
                + " -> " + tracked.target().getScoreboardName() + " reason=" + reason);
    }

    /** 烟内/烟后开火时为被烟幕过滤的对侧玩家保留枪口火光，避免实体隐藏导致完全看不到火光。 */
    void onGunFire(ServerPlayer shooter) {
        if (mode != Mode.FILTER || filtered.isEmpty() || shooter == null || shooter.isSpectator() || !shooter.isAlive()) {
            return;
        }
        ServerLevel level = shooter.serverLevel();
        Vec3 muzzle = shooter.getEyePosition().add(shooter.getLookAngle().scale(0.65));
        UUID shooterId = shooter.getUUID();
        for (var entry : filtered.entrySet()) {
            var tracked = entry.getValue();
            if (!entry.getKey().target().equals(shooterId) || tracked.target() != shooter) continue;
            var state = studies.get(entry.getKey());
            if (state == null || state.lastGeometry != Geometry.SMOKE) continue;
            ServerPlayer viewer = tracked.viewer();
            if (viewer.connection == null || viewer.serverLevel() != level
                    || viewer.distanceToSqr(shooter) > RANGE_BLOCKS * RANGE_BLOCKS) continue;
            if (wall(viewer, viewer.getEyePosition(), muzzle)) continue;
            level.sendParticles(viewer, ParticleTypes.FLAME, true, muzzle.x, muzzle.y, muzzle.z, 2, 0.05, 0.05, 0.05, 0.02);
            level.sendParticles(viewer, ParticleTypes.SMALL_FLAME, true, muzzle.x, muzzle.y, muzzle.z, 3, 0.08, 0.08, 0.08, 0.03);
            level.sendParticles(viewer, ParticleTypes.SMOKE, true, muzzle.x, muzzle.y, muzzle.z, 2, 0.06, 0.06, 0.06, 0.02);
        }
    }

    private Geometry geometry(ServerPlayer viewer, ServerPlayer target, PairState state, int tick) {
        var eye = viewer.getEyePosition();
        var head = target.getEyePosition();
        var centre = target.getBoundingBox().getCenter();
        var low = centre.lerp(target.position(), 0.6);
        // Keep the last visible sample too. Every pair in one pass sees the same velocity.
        Vec3 viewerLead = sampleLead(viewer, tick);
        Vec3 targetLead = sampleLead(target, tick);
        var level = viewer.serverLevel();
        if (!level.hasChunksAt(BlockPos.containing(Math.min(eye.x, head.x) - SIDE_MARGIN, Math.min(eye.y, head.y),
                                                  Math.min(eye.z, head.z) - SIDE_MARGIN),
                               BlockPos.containing(Math.max(eye.x, head.x) + SIDE_MARGIN, Math.max(eye.y, head.y),
                                                  Math.max(eye.z, head.z) + SIDE_MARGIN))) return Geometry.UNAVAILABLE;
        boolean hasSmoke = SmokeOcclusion.hasActiveSmoke(level);
        boolean wallHead = wall(viewer, eye, head);
        boolean wallCentre = wall(viewer, eye, centre);
        boolean wallLow = wall(viewer, eye, low);
        boolean blockedHead = wallHead || (hasSmoke && SmokeOcclusion.occluded(level, eye, head));
        boolean blockedCentre = wallCentre || (hasSmoke && SmokeOcclusion.occluded(level, eye, centre));
        boolean blockedLow = wallLow || (hasSmoke && SmokeOcclusion.occluded(level, eye, low));
        if (!blockedHead || !blockedCentre || !blockedLow) return Geometry.OPEN;

        // Cache permissive block-only results when no smoke is active; dynamic smoke bypasses the margin cache.
        var a = cell(eye);
        var b = cell(head);
        var margin = state.margin;
        if (!hasSmoke && margin != null && tick <= margin.expires() && a.equals(margin.viewer()) && b.equals(margin.target())) {
            return Geometry.MARGIN_OPEN;
        }
        Vec3 sideways = new Vec3(head.z - eye.z, 0, eye.x - head.x).normalize().scale(SIDE_MARGIN);
        if (!blocked(viewer, level, hasSmoke, eye.add(sideways), head)
                || !blocked(viewer, level, hasSmoke, eye.subtract(sideways), head)
                || !blocked(viewer, level, hasSmoke, eye, head.add(sideways))
                || !blocked(viewer, level, hasSmoke, eye, head.subtract(sideways))
                || !blocked(viewer, level, hasSmoke, eye.add(JUMP_MARGIN), head.add(JUMP_MARGIN))) {
            if (!hasSmoke) state.margin = new CellGeometry(a, b, tick + CACHE_TICKS);
            return Geometry.MARGIN_OPEN;
        }
        // A prediction is valid for this pass only, and must not jump through a wall or smoke.
        if ((targetLead.lengthSqr() >= 0.04 && !blocked(viewer, level, hasSmoke, head, head.add(targetLead))
                && !blocked(viewer, level, hasSmoke, eye, head.add(targetLead)))
                || (viewerLead.lengthSqr() >= 0.04 && !blocked(viewer, level, hasSmoke, eye, eye.add(viewerLead))
                && !blocked(viewer, level, hasSmoke, eye.add(viewerLead), head))) {
            return Geometry.MARGIN_OPEN;
        }
        return (wallHead && wallCentre && wallLow) ? Geometry.WALL : Geometry.SMOKE;
    }

    private Vec3 sampleLead(ServerPlayer player, int tick) {
        var previous = motions.get(player);
        var current = sampleMotion(previous, player.level().dimension(), player.position(), tick);
        if (previous != current) motions.put(player, current);
        return current.lead();
    }

    static MotionSample sampleMotion(MotionSample previous, ResourceKey<Level> dimension, Vec3 pos, int tick) {
        if (previous == null || previous.dimension() != dimension) {
            return new MotionSample(dimension, pos, tick, Vec3.ZERO);
        }
        if (previous.tick() == tick) return previous;
        return new MotionSample(dimension, pos, tick, velocityLead(previous.pos(), previous.tick(), pos, tick));
    }

    static Vec3 velocityLead(Vec3 previousPos, int previousTick, Vec3 currentPos, int currentTick) {
        int dt = currentTick - previousTick;
        if (previousPos == null || currentPos == null || dt <= 0 || dt > MAX_MOTION_GAP) {
            return Vec3.ZERO;
        }
        double dx = currentPos.x - previousPos.x;
        double dz = currentPos.z - previousPos.z;
        double speed = Math.hypot(dx, dz) / dt;
        if (!Double.isFinite(speed) || speed < MIN_LEAD_SPEED || speed > MAX_LEAD_SPEED) {
            return Vec3.ZERO;
        }
        double leadDistance = Math.min(MAX_VELOCITY_LEAD, speed * LEAD_TICKS);
        double scale = leadDistance / (speed * dt);
        return new Vec3(dx * scale, 0.0, dz * scale);
    }

    private boolean blocked(ServerPlayer viewer, ServerLevel level, boolean hasSmoke, Vec3 start, Vec3 end) {
        return wall(viewer, start, end) || (hasSmoke && SmokeOcclusion.occluded(level, start, end));
    }

    private boolean wall(ServerPlayer viewer, Vec3 start, Vec3 end) {
        return OccludedTracking.solidWallBetween(viewer, start, end, true);
    }

    private static BlockPos cell(Vec3 point) {
        return BlockPos.containing(point.scale(0.5));
    }

    private static String ms(long nanos) {
        return String.format(Locale.ROOT, "%.3f", nanos / 1_000_000.0);
    }

    private String stats() {
        return "sampled_pairs=" + pairs + " candidate_pairs=" + candidates + " unavailable_pairs=" + unavailable
                + " direct_open_after_candidate=" + directOpenAfterCandidate + " passes=" + passes
                + " clipped_passes=" + clippedPasses + " mean_pass_ms=" + ms(passes == 0 ? 0 : totalNanos / passes)
                + " max_pass_ms=" + ms(maxNanos) + (mode == Mode.FILTER ? " filter_drop=" : " shadow_drop=") + filteredStarts
                + (mode == Mode.FILTER ? " filter_restore=" : " shadow_restore=") + filteredRestores;
    }

    void finish(int tick, boolean restore) {
        if (restore) restoreAll(tick, "study_finished");
        motions.clear();
        journal.write(tick, round, "summary", stats());
        journal.close();
        try {
            Files.move(pendingFile, pendingFile.resolveSibling(FILE));
        } catch (IOException error) {
            Cs2FairPlay.LOGGER.warn("Could not finalize CS2 visibility study {}", pendingFile, error);
        }
    }
}
