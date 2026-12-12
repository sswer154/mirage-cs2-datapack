package com.sandrone.cs2fairplay;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParser;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Server-side lag compensation for TaCZ bullet hit detection (#628).
 * Maintains a bounded ring buffer of recent participant positions/hitboxes per server tick,
 * rewinds target hitbox during TaCZ ray-box checks by half shooter RTT up to a strict cap,
 * never mutates live entity state or damage, respects visibility filtering & anti-abuse checks,
 * and exposes exact rewind metadata to ShootTimeline for post-match auditability.
 */
public final class LagCompensation {
    private static final ResourceLocation PRACTICE_TARGET = ResourceLocation.fromNamespaceAndPath("tacz", "target_minecart");
    private static final int CONFIG_VERSION = 3;
    private static final int DEATHMATCH_PHASE = 8;
    private static final String CONFIG_FILE = "cs2fairplay-lag-compensation.json";
    private static final Path CONFIG_PATH = Cs2ConfigLayout.prepare(CONFIG_FILE);
    private static final double MAX_HISTORY_OFFSET = 2.50;
    private static final int ENTITY_RENDER_DELAY_TICKS = 1;
    // Vanilla minecarts interpolate over five client ticks and are updated every three ticks.
    private static final int MINECART_RENDER_DELAY_TICKS = 4;
    private static final double MAX_MINECART_HISTORY_OFFSET = 3.50;
    private static final AABB NO_HIT = new AABB(0, -1024, 0, 0, -1024, 0);
    private static final double MAX_SPEED_PER_TICK = 0.45; // Speed II sprint + margin
    private static final double HITBOX_MARGIN = 0.35;
    private static final int BUFFER_CAPACITY = 20; // 1s headroom (20 server ticks)
    // CS2-style sv_maxunlag: cap the whole rewind, not just the network share.
    private static final double MAX_TOTAL_REWIND_TICKS = 10.0;
    private static final double MAX_TELEPORT_STEP_SQR = 16.0; // >4 blocks/tick invalidates continuity
    private static final int MAX_BULLET_DECISIONS = 256;
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().create();

    record Config(
            boolean enabled,
            boolean formal_only,
            int max_rewind_ms,
            double max_range,
            double max_tick_mspt_ms,
            boolean block_when_smoke_occluded,
            int version) {
        static final Config DEFAULTS = new Config(true, false, 200, 96.0, 50.0, false, CONFIG_VERSION);

        Config sanitized() {
            int maxRewind = Math.max(0, Math.min(250, max_rewind_ms));
            if (version < CONFIG_VERSION && maxRewind == 100) maxRewind = 200;
            double range = (Double.isFinite(max_range) && max_range >= 8.0 && max_range <= 256.0) ? max_range : 96.0;
            double mspt = (Double.isFinite(max_tick_mspt_ms) && max_tick_mspt_ms >= 20.0 && max_tick_mspt_ms <= 200.0)
                    ? max_tick_mspt_ms : 50.0;
            return new Config(enabled, version >= CONFIG_VERSION && formal_only, maxRewind, range, mspt,
                    block_when_smoke_occluded, CONFIG_VERSION);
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

        Snapshot lookup(double targetTick, int currentTick, ResourceKey<Level> dimension) {
            if (count == 0 || head < 0) return null;
            Snapshot lower = null;
            Snapshot upper = null;
            for (int step = 0; step < count; step++) {
                int idx = Math.floorMod(head - step, BUFFER_CAPACITY);
                Snapshot cur = slots[idx];
                if (cur == null || !cur.dimension().equals(dimension)) return null;
                if (cur.gameTick() == Math.floor(targetTick) && Math.abs(cur.gameTick() - targetTick) < 1.0e-6) return cur;
                if (cur.gameTick() <= targetTick && (lower == null || cur.gameTick() > lower.gameTick())) lower = cur;
                if (cur.gameTick() >= targetTick && (upper == null || cur.gameTick() < upper.gameTick())) upper = cur;
            }
            if (lower == null || upper == null || upper.gameTick() - lower.gameTick() > 1 || upper.gameTick() == lower.gameTick()) {
                return lookup((int)Math.round(targetTick), currentTick, dimension);
            }
            double f = (targetTick - lower.gameTick()) / (double)(upper.gameTick() - lower.gameTick());
            AABB box = new AABB(
                    Mth.lerp(f, lower.box().minX, upper.box().minX),
                    Mth.lerp(f, lower.box().minY, upper.box().minY),
                    Mth.lerp(f, lower.box().minZ, upper.box().minZ),
                    Mth.lerp(f, lower.box().maxX, upper.box().maxX),
                    Mth.lerp(f, lower.box().maxY, upper.box().maxY),
                    Mth.lerp(f, lower.box().maxZ, upper.box().maxZ));
            return new Snapshot((int)Math.round(targetTick), lower.dimension(),
                    lower.pos().lerp(upper.pos(), f), box,
                    (float)Mth.lerp(f, lower.eyeHeight(), upper.eyeHeight()),
                    f < 0.5 ? lower.crouching() : upper.crouching(),
                    lower.invisible() || upper.invisible());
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
    private static final ThreadLocal<Entity> ACTIVE_REWIND_TARGET = new ThreadLocal<>();
    private static final ThreadLocal<Vec3> ACTIVE_REWIND_ORIGIN = new ThreadLocal<>();
    private static final Map<UUID, RingBuffer> HISTORY = new HashMap<>();
    private static final Map<UUID, Integer> RENDER_ACK = new HashMap<>();
    private static final Map<PairKey, RewindDecision> LAST_EVALUATED = new HashMap<>();
    private static final Map<Integer, RewindDecision> BULLET_DECISIONS = new LinkedHashMap<>();
    private static CombatScope lastScope = CombatScope.NONE;
    private static int lastRound = -1;
    private static final Set<Entity> TARGETS = new HashSet<>();

    private enum CombatScope { NONE, LOBBY, BOMB, DEATHMATCH }

    private LagCompensation() {}

    static void loadConfig() {
        Path file = CONFIG_PATH;
        try {
            if (Files.notExists(file)) {
                Files.createDirectories(file.getParent());
                Files.writeString(file, JSON.toJson(Config.DEFAULTS) + "\n", StandardCharsets.UTF_8);
                config = Config.DEFAULTS;
                return;
            }
            var json = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
            var fields = JSON.toJsonTree(Config.DEFAULTS).getAsJsonObject();
            json.entrySet().forEach(entry -> fields.add(entry.getKey(), entry.getValue()));
            if (!json.has("version")) fields.addProperty("version", 1);
            Config parsed = JSON.fromJson(fields, Config.class);
            if (parsed.version() < CONFIG_VERSION) saveConfig(parsed);
            else config = parsed.sanitized();
        } catch (IOException | RuntimeException error) {
            Cs2FairPlay.LOGGER.warn("Could not load {}; using defaults", file, error);
            config = Config.DEFAULTS;
        }
    }

    private static void saveConfig(Config updated) {
        config = updated.sanitized();
        Path file = CONFIG_PATH;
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
                .then(Commands.literal("off").executes(c -> toggle(c.getSource(), false)))
                .then(Commands.literal("scope")
                        .then(Commands.literal("combat").executes(c -> setScope(c.getSource(), false)))
                        .then(Commands.literal("formal").executes(c -> setScope(c.getSource(), true))));
    }

    private static int status(CommandSourceStack source) {
        Config cfg = config;
        source.sendSuccess(() -> Component.literal(String.format(Locale.ROOT,
                "TaCZ 延迟补偿 · %s · 仅正式赛=%s · 最大回滚=%dms · 最大距离=%.0fm · MSPT保护=%.0fms · 已缓存实体=%d",
                cfg.enabled() ? "开启（客户端上报+服务端校验）" : "关闭（使用当前服务端原生判定箱）",
                cfg.formal_only(), cfg.max_rewind_ms(),
                cfg.max_range(), cfg.max_tick_mspt_ms(), HISTORY.size())), false);
        return cfg.enabled() ? 1 : 0;
    }

    private static int toggle(CommandSourceStack source, boolean enabled) {
        Config cur = config;
        saveConfig(new Config(enabled, cur.formal_only(), cur.max_rewind_ms(),
                cur.max_range(), cur.max_tick_mspt_ms(), cur.block_when_smoke_occluded(), CONFIG_VERSION));
        if (!enabled) {
            HISTORY.clear();
            LAST_EVALUATED.clear();
        }
        HitClaim.broadcast(source.getServer(), enabled);
        return status(source);
    }

    private static int setScope(CommandSourceStack source, boolean formalOnly) {
        var cur = config;
        saveConfig(new Config(cur.enabled(), formalOnly, cur.max_rewind_ms(), cur.max_range(),
                cur.max_tick_mspt_ms(), cur.block_when_smoke_occluded(), CONFIG_VERSION));
        HISTORY.clear();
        LAST_EVALUATED.clear();
        return status(source);
    }

    private static CombatScope combatScope(MinecraftServer server, Config cfg) {
        if (!cfg.enabled() || server == null) return CombatScope.NONE;
        if (BombMatchTracker.reviewCombat(server) && (!cfg.formal_only() || MatchFairPlay.formal(server))) {
            return CombatScope.BOMB;
        }
        if (cfg.formal_only() || MatchFairPlay.state(server, "#paused", "cs2_counts") == 1) return CombatScope.NONE;
        return switch (MatchFairPlay.state(server, "#state", "cs2_state")) {
            case 0 -> CombatScope.LOBBY;
            case DEATHMATCH_PHASE -> Deathmatch.paused(server) ? CombatScope.NONE : CombatScope.DEATHMATCH;
            default -> CombatScope.NONE;
        };
    }

    private static boolean canFight(ServerPlayer player, CombatScope scope) {
        if (!player.isAlive() || player.isSpectator()) return false;
        return switch (scope) {
            case NONE -> false;
            case LOBBY -> player.getTeam() == null || !"cs2_cast".equals(player.getTeam().getName());
            case BOMB -> MatchFairPlay.participant(player)
                    && MatchFairPlay.score(player.getServer(), player, "cs2_alive") == 1;
            case DEATHMATCH -> Deathmatch.canFight(player);
        };
    }

    static void targetJoined(Entity entity) {
        if (!entity.level().isClientSide() && isManagedTarget(entity)) TARGETS.add(entity);
    }

    private static final String TRAINING_BOT = "com.sandrone.cs2ai.TrainingBot";

    public static boolean enabled() {
        return config.enabled();
    }

    public static boolean isManagedTarget(Entity entity) {
        return entity instanceof ServerPlayer || isPracticeTarget(entity)
                || TRAINING_BOT.equals(entity.getClass().getName());
    }

    public static AABB uncompensatedBoundingBox(Entity target) {
        AABB box = target.getBoundingBox();
        if (target instanceof net.minecraft.world.entity.player.Player && !target.isCrouching()) {
            return box.expandTowards(0, 0.0625, 0);
        }
        return box;
    }

    public static Vec3 activeRewindOrigin(Entity target) {
        return ACTIVE_REWIND_TARGET.get() == target ? ACTIVE_REWIND_ORIGIN.get() : null;
    }

    public static void clearActiveOrigin() {
        ACTIVE_REWIND_TARGET.remove();
        ACTIVE_REWIND_ORIGIN.remove();
    }

    static void targetLeft(Entity entity) {
        if (!entity.level().isClientSide() && TARGETS.remove(entity)) HISTORY.remove(entity.getUUID());
    }

    public static boolean isPracticeTarget(Entity entity) {
        return PRACTICE_TARGET.equals(BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()));
    }

    private static int gameTime(MinecraftServer server) {
        return (int) server.overworld().getGameTime();
    }

    static void acceptAck(ServerPlayer player, int tick) {
        if (player == null || tick <= 0) return;
        int now = gameTime(player.getServer());
        // Client game time can run a few ticks ahead of the server's time packet.
        if (tick <= now + 10 && now - tick <= 100) RENDER_ACK.put(player.getUUID(), Math.min(tick, now));
    }

    static void recordTick(MinecraftServer server) {
        var scope = combatScope(server, config);
        int round = scope == CombatScope.BOMB ? MatchFairPlay.state(server, "#round", "cs2_round") : -1;
        if (scope != lastScope || round != lastRound) {
            HISTORY.clear();
            lastRound = round;
            lastScope = scope;
        }
        LAST_EVALUATED.clear();
        if (scope == CombatScope.NONE) return;
        int tick = gameTime(server);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (canFight(player, scope)) push(player, tick);
            else HISTORY.remove(player.getUUID());
        }
        TARGETS.removeIf(Entity::isRemoved);
        for (Entity target : TARGETS) {
            if (target.isAlive() && target.getServer() == server) push(target, tick);
        }
    }

    private static void push(Entity target, int tick) {
        HISTORY.computeIfAbsent(target.getUUID(), ignored -> new RingBuffer())
                .push(new Snapshot(tick, target.level().dimension(), target.position(), target.getBoundingBox(),
                        target.getEyeHeight(), target.isCrouching(), target.isInvisible()));
    }

    static void forget(ServerPlayer player) {
        if (player == null) return;
        HISTORY.remove(player.getUUID());
    }

    static void clear() {
        HISTORY.clear();
        RENDER_ACK.clear();
        LAST_EVALUATED.clear();
        BULLET_DECISIONS.clear();
        TARGETS.clear();
        lastScope = CombatScope.NONE;
        lastRound = -1;
    }

    /**
     * Expands TaCZ bullet broadphase AABB slightly when lag compensation is active for a match shooter
     * so targets who moved within the rewind window are still considered by EntityUtil.
     */
    public static double broadphaseInflate(Projectile bullet, double original) {
        Config cfg = config;
        if (!cfg.enabled() || bullet == null || bullet.level().isClientSide()
                || !(bullet.getOwner() instanceof ServerPlayer shooter)
                || shooter.connection == null || !canFight(shooter, combatScope(shooter.getServer(), cfg))) return original;
        int rtt = shooter.connection.latency();
        if (rtt < 0) return original;
        if (bullet instanceof HitClaim.Carrier c && c.cs2fairplay$claim().verified()) return Math.max(original, 5.0);
        return Math.max(original, 3.0);
    }

    public static boolean managesHitbox(Entity target, ServerPlayer shooter) {
        return !shooter.level().isClientSide() && isManagedTarget(target);
    }

    public static AABB matchBoundingBox(Entity target, ServerPlayer shooter, Vec3 start, Vec3 end) {
        return matchBoundingBox(target, shooter, start, end, 0);
    }

    public static AABB matchBoundingBox(Entity target, ServerPlayer shooter, Vec3 start, Vec3 end, int pausedTicks) {
        clearActiveOrigin();
        if (!config.enabled()) {
            return uncompensatedBoundingBox(target);
        }
        PairKey key = new PairKey(shooter.getUUID(), target.getUUID());
        LAST_EVALUATED.remove(key);
        // Select the target box before testing the ray so its leading and trailing edges pair up.
        AABB history = compensatedBoundingBox(target, shooter, start, end, pausedTicks);
        var current = uncompensatedBoundingBox(target);
        if (isPracticeTarget(target)) {
            var decision = LAST_EVALUATED.get(key);
            Cs2FairPlay.debug("[lagcomp] target={} status={} rtt={} rewind={} offset={}", target.getId(),
                    decision == null ? "current" : decision.status(), decision == null ? -1 : decision.rttMillis(),
                    decision == null ? 0 : decision.rewindTicks(),
                    history == null || history == NO_HIT ? Vec3.ZERO : history.getCenter().subtract(current.getCenter()));
        }
        return history == null ? current : history;
    }

    static int rewindTicks(int networkTicks, boolean minecart) {
        // Estimate the target's displayed pose at this segment's time, not at the muzzle's fire time.
        int interpolation = minecart ? MINECART_RENDER_DELAY_TICKS : ENTITY_RENDER_DELAY_TICKS;
        return (int) Math.min(MAX_TOTAL_REWIND_TICKS, (long) networkTicks + interpolation);
    }

    static Vec3 limitHistoryOffset(Vec3 offset, boolean minecart) {
        double limit = minecart ? MAX_MINECART_HISTORY_OFFSET : MAX_HISTORY_OFFSET;
        double length = offset.length();
        return length <= limit ? offset : offset.scale(limit / length);
    }

    private static AABB compensatedBoundingBox(Entity target, ServerPlayer shooter, Vec3 start, Vec3 end, int pausedTicks) {
        Config cfg = config;
        MinecraftServer server = shooter.getServer();
        var scope = combatScope(server, cfg);
        if (target == shooter || shooter.connection == null || target.level() != shooter.level()
                || !target.isAlive() || !canFight(shooter, scope)
                || !isManagedTarget(target)
                || target instanceof ServerPlayer player && !canFight(player, scope)) return null;

        int currentTick = gameTime(server);
        int rtt = shooter.connection.latency();
        PairKey key = new PairKey(shooter.getUUID(), target.getUUID());

        // Anti-abuse & consistency gates: never rewind invisible, visibility-filtered, out-of-range, or tick-spiked targets.
        if (target.isInvisible() || target instanceof ServerPlayer player && InputAuditServer.blockVisibility(shooter, player)) {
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
        double halfRttMs = Math.max(0, rtt * 0.5);
        int networkTicks = Math.max(0, (int) Math.round(Math.min(halfRttMs, cfg.max_rewind_ms()) / 50.0));
        boolean minecart = isPracticeTarget(target);
        int rewindTicks = Math.min(BUFFER_CAPACITY - 1, rewindTicks(networkTicks, minecart) + Math.max(0, pausedTicks));
        int targetTick = currentTick - rewindTicks;
        RingBuffer buffer = HISTORY.get(target.getUUID());
        if (buffer == null) {
            LAST_EVALUATED.put(key, new RewindDecision(currentTick, currentTick, 0, rtt, "no_history"));
            return null;
        }
        Snapshot snapshot = buffer.lookup(targetTick, currentTick, target.level().dimension());
        if (snapshot == null || snapshot.invisible()) {
            LAST_EVALUATED.put(key, new RewindDecision(currentTick, currentTick, 0, rtt, "history_unavailable"));
            return null;
        }
        double displacement = snapshot.pos().distanceToSqr(target.position());
        // A history snapshot must be behind, not ahead of, the target's current motion.
        Vec3 motion = target.getDeltaMovement();
        if (!minecart && Math.abs(motion.x) + Math.abs(motion.z) > 1.0e-4
                && snapshot.pos().subtract(target.position()).multiply(1, 0, 1).dot(motion) > 0.0) {
            LAST_EVALUATED.put(key, new RewindDecision(currentTick, currentTick, 0, rtt, "blocked_rewind_ahead_of_motion"));
            return null;
        }
        // Allow the displacement implied by the actual rewind window, but never an arbitrary large value.
        double actualRewind = currentTick - snapshot.gameTick();
        double allowed = MAX_SPEED_PER_TICK * actualRewind + HITBOX_MARGIN;
        if (displacement > allowed * allowed
                || !(target instanceof ServerPlayer) && snapshot.box().equals(target.getBoundingBox())) {
            LAST_EVALUATED.put(key, new RewindDecision(currentTick, currentTick, 0, rtt, "blocked_displacement"));
            return null;
        }
        Vec3 rewindOffset = limitHistoryOffset(snapshot.pos().subtract(target.position()), minecart);
        AABB box = snapshot.box().move(rewindOffset.subtract(snapshot.pos().subtract(target.position())));
        if (target instanceof net.minecraft.world.entity.player.Player && !snapshot.crouching()) {
            box = box.expandTowards(0, 0.0625, 0);
        }
        var hit = box.clip(start, end).orElse(null);
        if (hit == null) {
            LAST_EVALUATED.put(key, new RewindDecision(currentTick, snapshot.gameTick(),
                    (int) Math.round(actualRewind), rtt, "rewound_miss"));
            return box;
        }
        var eye = shooter.getEyePosition();
        if (blockedByCover(shooter, start, hit)
                || blockedByCover(shooter, eye, hit)
                || cfg.block_when_smoke_occluded() && SmokeOcclusion.occluded(shooter.serverLevel(), start, hit)) {
            LAST_EVALUATED.put(key, new RewindDecision(currentTick, currentTick, 0, rtt, "blocked_rewind_occlusion"));
            return NO_HIT;
        }
        ACTIVE_REWIND_TARGET.set(target);
        ACTIVE_REWIND_ORIGIN.set(target.position().add(rewindOffset));
        LAST_EVALUATED.put(key, new RewindDecision(
                currentTick, snapshot.gameTick(), (int) Math.round(actualRewind), rtt, "rewound"));
        return box;
    }

    static boolean supportsClaims(ServerPlayer shooter) {
        return config.enabled() && config.max_rewind_ms() > 0 && shooter.connection != null
                && canFight(shooter, combatScope(shooter.getServer(), config))
                && shooter.getServer().getAverageTickTimeNanos() / 1_000_000.0 < config.max_tick_mspt_ms();
    }

    static int waitBudget(ServerPlayer shooter) {
        int maxTicks = Math.max(2, (config.max_rewind_ms() + 49) / 50 + 2);
        return Math.min(maxTicks, 2 + (Math.max(0, shooter.connection.latency()) + 49) / 50);
    }

    static boolean candidate(Entity target, ServerPlayer shooter) {
        return target != shooter && target.isAlive() && target.isPickable() && !target.isSpectator()
                && isManagedTarget(target) && !target.isInvisible() && target.level() == shooter.level()
                && shooter.distanceToSqr(target) <= config.max_range() * config.max_range();
    }

    // Reconstruct the displayed box only along a continuous, server-observed movement interval.
    static AABB verifyClaim(ServerPlayer shooter, Entity target, HitClaim claim, Vec3 start, Vec3 end, int pausedTicks) {
        if (claim.target() != target.getId() || !supportsClaims(shooter) || !candidate(target, shooter)
                || target instanceof ServerPlayer player && (!canFight(player, combatScope(shooter.getServer(), config))
                || InputAuditServer.blockVisibility(shooter, player))) return null;
        int now = gameTime(shooter.getServer());
        boolean minecart = isPracticeTarget(target);
        int maxNetworkTicks = (config.max_rewind_ms() + 49) / 50;
        int interpTicks = minecart ? MINECART_RENDER_DELAY_TICKS + 2 : 3;
        int window = Math.min(BUFFER_CAPACITY - 1, maxNetworkTicks + Math.max(0, pausedTicks) + interpTicks);
        double feetTol = minecart ? 0.35 : 0.28;
        double feetTolSqr = feetTol * feetTol;
        double maxSnapShift = minecart ? 0.25 : 0.18;

        var history = HISTORY.get(target.getUUID());
        Vec3 newerPos = target.position();
        AABB newerBox = target.getBoundingBox();
        boolean newerCrouch = target.isCrouching();

        for (int age = 0; age <= window; age++) {
            Vec3 olderPos = newerPos;
            AABB olderBox = newerBox;
            boolean olderCrouch = newerCrouch;
            if (age > 0) {
                Snapshot sample = history == null ? null : history.lookup(now - age, now, target.level().dimension());
                if (sample == null || Math.abs(sample.gameTick() - (now - age)) > 1 || sample.invisible()
                        || sample.pos().distanceToSqr(newerPos) > MAX_TELEPORT_STEP_SQR) break;
                olderPos = sample.pos();
                olderBox = sample.box();
                olderCrouch = sample.crouching();
            }
            Vec3 delta = olderPos.subtract(newerPos);
            double fraction = delta.lengthSqr() < 1e-8 ? 0.0
                    : Mth.clamp(claim.feet().subtract(newerPos).dot(delta) / delta.lengthSqr(), 0.0, 1.0);
            Vec3 pose = newerPos.lerp(olderPos, fraction);
            AABB interpBox = new AABB(
                    Mth.lerp(fraction, newerBox.minX, olderBox.minX),
                    Mth.lerp(fraction, newerBox.minY, olderBox.minY),
                    Mth.lerp(fraction, newerBox.minZ, olderBox.minZ),
                    Mth.lerp(fraction, newerBox.maxX, olderBox.maxX),
                    Mth.lerp(fraction, newerBox.maxY, olderBox.maxY),
                    Mth.lerp(fraction, newerBox.maxZ, olderBox.maxZ));
            boolean crouching = fraction < 0.5 ? newerCrouch : olderCrouch;
            newerPos = olderPos;
            newerBox = olderBox;
            newerCrouch = olderCrouch;

            if (pose.distanceToSqr(claim.feet()) > feetTolSqr) continue;
            double maxDisp = MAX_SPEED_PER_TICK * (age + 1) + HITBOX_MARGIN + feetTol;
            if (pose.distanceToSqr(target.position()) > maxDisp * maxDisp) continue;

            // Allow a bounded micro-alignment toward the client's interpolated feet position.
            Vec3 snap = claim.feet().subtract(pose);
            double snapLen = snap.length();
            if (snapLen > maxSnapShift) snap = snap.scale(maxSnapShift / snapLen);
            AABB box = interpBox.move(snap);
            if (target instanceof net.minecraft.world.entity.player.Player && !crouching) {
                box = box.expandTowards(0, 0.0625, 0);
            }
            Vec3 hit = box.clip(start, end).orElse(null);
            if (hit == null || hit.distanceToSqr(claim.point()) > 0.45 * 0.45) continue;

            Vec3 eye = shooter.getEyePosition();
            if (blockedByCover(shooter, start, hit) || blockedByCover(shooter, eye, hit)
                    || config.block_when_smoke_occluded() && (SmokeOcclusion.occluded(shooter.serverLevel(), start, hit)
                    || SmokeOcclusion.occluded(shooter.serverLevel(), eye, hit))) return null;
            LAST_EVALUATED.put(new PairKey(shooter.getUUID(), target.getUUID()),
                    new RewindDecision(now, now - age, age, shooter.connection.latency(), "client_verified"));
            return box;
        }
        return null;
    }

    private static boolean blockedByCover(ServerPlayer shooter, Vec3 from, Vec3 to) {
        var obstruction = shooter.level().clip(new ClipContext(from, to, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, shooter));
        return obstruction.getType() == HitResult.Type.BLOCK
                && obstruction.getLocation().distanceToSqr(from) + .01 < to.distanceToSqr(from);
    }

    /** Records which rewind decision produced a confirmed TaCZ bullet entity intersection. */
    public static void onBulletHitEntity(Projectile bullet, Entity entity) {
        if (bullet == null || bullet.level().isClientSide()
                || !(bullet.getOwner() instanceof ServerPlayer shooter)
                || !isManagedTarget(entity)) {
            return;
        }
        RewindDecision decision = LAST_EVALUATED.get(new PairKey(shooter.getUUID(), entity.getUUID()));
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
