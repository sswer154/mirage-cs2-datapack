package com.sandrone.cs2fairplay;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.loading.FMLPaths;

/**
 * Server-side lag compensation for TaCZ bullet hit detection (#628).
 * Maintains a bounded ring buffer of recent participant positions/hitboxes per server tick,
 * rewinds target hitbox during TaCZ ray-box checks by half shooter RTT up to a strict cap,
 * never mutates live entity state or damage, respects visibility filtering & anti-abuse checks,
 * and exposes exact rewind metadata to ShootTimeline for post-match auditability.
 */
public final class LagCompensation {
    private static final String CONFIG_FILE = "cs2fairplay-lag-compensation.json";
    private static final double MAX_REWIND_DISPLACEMENT_SQR = 0.35 * 0.35;
    private static final int BUFFER_CAPACITY = 10; // 500ms headroom (10 server ticks)
    private static final double MAX_TELEPORT_STEP_SQR = 16.0; // >4 blocks/tick invalidates continuity
    private static final int MAX_BULLET_DECISIONS = 256;
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().create();

    record Config(
            boolean enabled,
            boolean formal_only,
            int max_rewind_ms,
            double max_range,
            double max_tick_mspt_ms,
            boolean block_when_smoke_occluded) {
        static final Config DEFAULTS = new Config(true, true, 100, 96.0, 50.0, false);

        Config sanitized() {
            int maxRewind = Math.max(0, Math.min(100, max_rewind_ms));
            double range = (Double.isFinite(max_range) && max_range >= 8.0 && max_range <= 256.0) ? max_range : 96.0;
            double mspt = (Double.isFinite(max_tick_mspt_ms) && max_tick_mspt_ms >= 20.0 && max_tick_mspt_ms <= 200.0)
                    ? max_tick_mspt_ms : 50.0;
            return new Config(enabled, formal_only, maxRewind, range, mspt, block_when_smoke_occluded);
        }
    }

    record Snapshot(
            int gameTick,
            ResourceKey<Level> dimension,
            Vec3 pos,
            AABB box,
            float eyeHeight,
            boolean crouching,
            boolean invisible) {}

    record RewindDecision(
            int actualTick,
            int rewoundTick,
            int rewindTicks,
            int rttMillis,
            String status) {}

    private static final class RingBuffer {
        private final Snapshot[] slots = new Snapshot[BUFFER_CAPACITY];
        private int head = -1;
        private int count;

        void push(Snapshot snapshot) {
            if (head >= 0) {
                Snapshot prev = slots[head];
                if (prev != null && prev.gameTick() == snapshot.gameTick()) {
                    slots[head] = snapshot;
                    return;
                }
            }
            head = (head + 1) % BUFFER_CAPACITY;
            slots[head] = snapshot;
            if (count < BUFFER_CAPACITY) count++;
        }

        Snapshot lookup(int targetTick, int currentTick, ResourceKey<Level> dimension) {
            if (count == 0 || head < 0) return null;
            Snapshot latest = slots[head];
            if (latest == null || !latest.dimension().equals(dimension)) return null;
            Snapshot prev = latest;
            for (int step = 0; step < count; step++) {
                int idx = Math.floorMod(head - step, BUFFER_CAPACITY);
                Snapshot cur = slots[idx];
                if (cur == null || !cur.dimension().equals(dimension)) return null;
                if (step > 0) {
                    if (prev.gameTick() - cur.gameTick() > 2
                            || prev.pos().distanceToSqr(cur.pos()) > MAX_TELEPORT_STEP_SQR) {
                        // Discontinuity (teleport/respawn/round reset); do not rewind across it.
                        return null;
                    }
                }
                if (cur.gameTick() == targetTick) {
                    return cur;
                }
                if (cur.gameTick() < targetTick) {
                    // Pick whichever adjacent snapshot is closer to targetTick.
                    return (targetTick - cur.gameTick()) <= (prev.gameTick() - targetTick) ? cur : prev;
                }
                prev = cur;
            }
            return null;
        }
    }

    private record PairKey(UUID shooter, UUID target) {}

    private static volatile Config config = Config.DEFAULTS;
    private static final Map<UUID, RingBuffer> HISTORY = new HashMap<>();
    private static final Map<PairKey, RewindDecision> LAST_EVALUATED = new HashMap<>();
    private static final Map<Integer, RewindDecision> BULLET_DECISIONS = new LinkedHashMap<>();
    private static int lastRound = -1;

    private LagCompensation() {}

    static void loadConfig() {
        Path file = FMLPaths.CONFIGDIR.get().resolve(CONFIG_FILE);
        try {
            if (Files.notExists(file)) {
                Files.createDirectories(file.getParent());
                Files.writeString(file, JSON.toJson(Config.DEFAULTS) + "\n", StandardCharsets.UTF_8);
                config = Config.DEFAULTS;
                return;
            }
            Config parsed = JSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), Config.class);
            config = parsed == null ? Config.DEFAULTS : parsed.sanitized();
        } catch (IOException | RuntimeException error) {
            Cs2FairPlay.LOGGER.warn("Could not load {}; using defaults", file, error);
            config = Config.DEFAULTS;
        }
    }

    private static void saveConfig(Config updated) {
        config = updated.sanitized();
        Path file = FMLPaths.CONFIGDIR.get().resolve(CONFIG_FILE);
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, JSON.toJson(config) + "\n", StandardCharsets.UTF_8);
        } catch (IOException error) {
            Cs2FairPlay.LOGGER.warn("Could not save {}", file, error);
        }
    }

    static LiteralArgumentBuilder<CommandSourceStack> command() {
        return Commands.literal("lagcomp")
                .then(Commands.literal("status").executes(c -> status(c.getSource())))
                .then(Commands.literal("on").executes(c -> toggle(c.getSource(), true)))
                .then(Commands.literal("off").executes(c -> toggle(c.getSource(), false)));
    }

    private static int status(CommandSourceStack source) {
        Config cfg = config;
        source.sendSuccess(() -> Component.literal(String.format(Locale.ROOT,
                "TaCZ 服务端延迟补偿 · %s · 仅正式赛=%s · 最大回滚=%dms · 最大距离=%.0fm · MSPT保护=%.0fms · 已缓存玩家=%d",
                cfg.enabled() ? "开启" : "关闭", cfg.formal_only(), cfg.max_rewind_ms(),
                cfg.max_range(), cfg.max_tick_mspt_ms(), HISTORY.size())), false);
        return cfg.enabled() ? 1 : 0;
    }

    private static int toggle(CommandSourceStack source, boolean enabled) {
        Config cur = config;
        saveConfig(new Config(enabled, cur.formal_only(), cur.max_rewind_ms(),
                cur.max_range(), cur.max_tick_mspt_ms(), cur.block_when_smoke_occluded()));
        if (!enabled) {
            HISTORY.clear();
            LAST_EVALUATED.clear();
        }
        return status(source);
    }

    static void recordTick(MinecraftServer server) {
        Config cfg = config;
        if (server == null || !cfg.enabled()) {
            if (!HISTORY.isEmpty()) HISTORY.clear();
            LAST_EVALUATED.clear();
            return;
        }
        boolean matchEligible = cfg.formal_only() ? MatchFairPlay.formal(server) : MatchFairPlay.active(server);
        if (!matchEligible || !BombMatchTracker.reviewCombat(server)) {
            if (!HISTORY.isEmpty()) HISTORY.clear();
            LAST_EVALUATED.clear();
            lastRound = -1;
            return;
        }
        int round = MatchFairPlay.state(server, "#round", "cs2_round");
        if (round != lastRound) {
            HISTORY.clear();
            LAST_EVALUATED.clear();
            lastRound = round;
        }
        int gameTick = server.getTickCount();
        LAST_EVALUATED.clear();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!MatchFairPlay.participant(player) || !player.isAlive() || player.isSpectator()
                    || MatchFairPlay.score(server, player, "cs2_alive") != 1) {
                HISTORY.remove(player.getUUID());
                continue;
            }
            HISTORY.computeIfAbsent(player.getUUID(), ignored -> new RingBuffer())
                    .push(new Snapshot(
                            gameTick,
                            player.level().dimension(),
                            player.position(),
                            player.getBoundingBox(),
                            player.getEyeHeight(),
                            player.isCrouching(),
                            player.isInvisible()));
        }
    }

    static void forget(ServerPlayer player) {
        if (player == null) return;
        HISTORY.remove(player.getUUID());
    }

    static void clear() {
        HISTORY.clear();
        LAST_EVALUATED.clear();
        BULLET_DECISIONS.clear();
        lastRound = -1;
    }

    /**
     * Expands TaCZ bullet broadphase AABB slightly when lag compensation is active for a match shooter
     * so targets who moved within the rewind window are still considered by EntityUtil.
     */
    public static double broadphaseInflate(Projectile bullet, double original) {
        Config cfg = config;
        if (!cfg.enabled() || bullet == null || bullet.level().isClientSide()
                || !(bullet.getOwner() instanceof ServerPlayer shooter)) {
            return original;
        }
        MinecraftServer server = shooter.getServer();
        if (server == null || shooter.connection == null) return original;
        boolean matchEligible = cfg.formal_only() ? MatchFairPlay.formal(server) : MatchFairPlay.active(server);
        if (!matchEligible || !BombMatchTracker.reviewCombat(server) || !MatchFairPlay.participant(shooter)) {
            return original;
        }
        int rtt = shooter.connection.latency();
        if (rtt <= 0 || rtt * 0.5 > cfg.max_rewind_ms()) return original;
        return Math.max(original, 0.35);
    }

    /**
     * Computes a non-mutating historical AABB for TaCZ hit detection, or returns null to fall back
     * to TaCZ's default current-tick hitbox.
     */
    public static boolean usesMatchHitbox(ServerPlayer shooter) {
        var server = shooter.getServer();
        var cfg = config;
        return cfg.enabled() && server != null && MatchFairPlay.participant(shooter)
                && (cfg.formal_only() ? MatchFairPlay.formal(server) : MatchFairPlay.active(server))
                && BombMatchTracker.reviewCombat(server);
    }

    public static AABB matchBoundingBox(ServerPlayer target, ServerPlayer shooter, Vec3 start, Vec3 end) {
        LAST_EVALUATED.remove(new PairKey(shooter.getUUID(), target.getUUID()));
        AABB current = target.getBoundingBox();
        if (current.clip(start, end).isPresent()) return current;
        AABB rewind = compensatedBoundingBox(target, shooter, start, end);
        return rewind == null ? current : rewind;
    }

    private static AABB compensatedBoundingBox(ServerPlayer target, ServerPlayer shooter, Vec3 start, Vec3 end) {
        Config cfg = config;
        if (!cfg.enabled() || target == null || shooter == null || target == shooter) return null;
        MinecraftServer server = shooter.getServer();
        if (server == null || shooter.connection == null || target.level() != shooter.level()) return null;
        boolean matchEligible = cfg.formal_only() ? MatchFairPlay.formal(server) : MatchFairPlay.active(server);
        if (!matchEligible || !BombMatchTracker.reviewCombat(server)) return null;
        if (!MatchFairPlay.participant(shooter) || !MatchFairPlay.participant(target)
                || !target.isAlive() || target.isSpectator() || !shooter.isAlive() || shooter.isSpectator()) {
            return null;
        }

        int currentTick = server.getTickCount();
        int rtt = shooter.connection.latency();
        PairKey key = new PairKey(shooter.getUUID(), target.getUUID());

        // Anti-abuse & consistency gates: never rewind invisible, visibility-filtered, out-of-range, or tick-spiked targets.
        if (target.isInvisible() || InputAuditServer.blockVisibility(shooter, target)) {
            LAST_EVALUATED.put(key, new RewindDecision(currentTick, currentTick, 0, rtt, "blocked_invisible_or_filtered"));
            return null;
        }
        if (shooter.distanceToSqr(target) > cfg.max_range() * cfg.max_range()) {
            LAST_EVALUATED.put(key, new RewindDecision(currentTick, currentTick, 0, rtt, "blocked_out_of_range"));
            return null;
        }
        if (cfg.block_when_smoke_occluded()
                && SmokeOcclusion.occluded(shooter.serverLevel(), shooter.getEyePosition(), target.getEyePosition())) {
            LAST_EVALUATED.put(key, new RewindDecision(currentTick, currentTick, 0, rtt, "blocked_smoke"));
            return null;
        }
        double avgMspt = server.getAverageTickTimeNanos() / 1_000_000.0;
        if (avgMspt >= cfg.max_tick_mspt_ms()) {
            LAST_EVALUATED.put(key, new RewindDecision(currentTick, currentTick, 0, rtt, "suspended_high_mspt"));
            return null;
        }
        if (rtt <= 0) {
            return null;
        }
        double halfRttMs = rtt * 0.5;
        if (halfRttMs > cfg.max_rewind_ms()) {
            LAST_EVALUATED.put(key, new RewindDecision(currentTick, currentTick, 0, rtt, "capped_fallback"));
            return null;
        }
        int rewindTicks = Math.max(0, (int) Math.floor(halfRttMs / 50.0));
        if (rewindTicks <= 0) {
            return null;
        }
        RingBuffer buffer = HISTORY.get(target.getUUID());
        if (buffer == null) {
            LAST_EVALUATED.put(key, new RewindDecision(currentTick, currentTick, 0, rtt, "no_history"));
            return null;
        }
        Snapshot snapshot = buffer.lookup(currentTick - rewindTicks, currentTick, target.level().dimension());
        if (snapshot == null || snapshot.invisible()) {
            LAST_EVALUATED.put(key, new RewindDecision(currentTick, currentTick, 0, rtt, "history_unavailable"));
            return null;
        }
        double displacement = snapshot.pos().distanceToSqr(target.position());
        if (displacement > MAX_REWIND_DISPLACEMENT_SQR || snapshot.crouching() != target.isCrouching()) {
            LAST_EVALUATED.put(key, new RewindDecision(currentTick, currentTick, 0, rtt, "blocked_displacement"));
            return null;
        }
        AABB box = snapshot.box();
        var hit = box.clip(start, end).orElse(null);
        if (hit == null) return null;
        var eye = shooter.getEyePosition();
        if (OccludedTracking.solidWallBetween(shooter, start, hit)
                || OccludedTracking.solidWallBetween(shooter, eye, target.getEyePosition())
                    && OccludedTracking.solidWallBetween(shooter, eye, target.getBoundingBox().getCenter())
                || cfg.block_when_smoke_occluded() && SmokeOcclusion.occluded(shooter.serverLevel(), start, hit)) {
            LAST_EVALUATED.put(key, new RewindDecision(currentTick, currentTick, 0, rtt, "blocked_rewind_occlusion"));
            return null;
        }
        LAST_EVALUATED.put(key, new RewindDecision(
                currentTick, snapshot.gameTick(), currentTick - snapshot.gameTick(), rtt, "rewound"));
        Cs2FairPlay.debug("[lagcomp] rewind={} ticks displacement={} blocks",
                currentTick - snapshot.gameTick(), Math.sqrt(displacement));
        return box;
    }

    /** Records which rewind decision produced a confirmed TaCZ bullet entity intersection. */
    public static void onBulletHitEntity(Projectile bullet, Entity entity) {
        if (bullet == null || bullet.level().isClientSide()
                || !(bullet.getOwner() instanceof ServerPlayer shooter)
                || !(entity instanceof ServerPlayer target)) {
            return;
        }
        RewindDecision decision = LAST_EVALUATED.get(new PairKey(shooter.getUUID(), target.getUUID()));
        if (decision == null) return;
        if (BULLET_DECISIONS.size() >= MAX_BULLET_DECISIONS) {
            var it = BULLET_DECISIONS.keySet().iterator();
            if (it.hasNext()) {
                it.next();
                it.remove();
            }
        }
        BULLET_DECISIONS.put(bullet.getId(), decision);
    }

    static RewindDecision consumeForBullet(int bulletEntityId) {
        return BULLET_DECISIONS.remove(bulletEntityId);
    }
}
