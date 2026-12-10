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
    private static final int CONFIG_VERSION = 2;
    private static final int DEATHMATCH_PHASE = 8;
    private static final String CONFIG_FILE = "cs2fairplay-lag-compensation.json";
    private static final Path CONFIG_PATH = Cs2ConfigLayout.prepare(CONFIG_FILE);
    // CS2-like: rewind to the fire tick, including client interpolation and bullet flight.
    private static final double CLIENT_INTERP_TICKS = 4.0; // ~200ms entity interpolation + partial tick
    private static final double MAX_SPEED_PER_TICK = 0.45; // Speed II sprint + margin
    private static final double HITBOX_MARGIN = 0.35;
    private static final int BUFFER_CAPACITY = 20; // 1s headroom (20 server ticks)
    // CS2-style sv_maxunlag: cap the whole rewind, not just the network share.
    // 5 ticks = 250ms at 20 TPS; enough for the 4-tick client interpolation + 1 flight tick.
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
        static final Config DEFAULTS = new Config(true, false, 100, 96.0, 50.0, false, CONFIG_VERSION);

        Config sanitized() {
            int maxRewind = Math.max(0, Math.min(100, max_rewind_ms));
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
                "TaCZ 服务端延迟补偿 · %s · 仅正式赛=%s · 最大回滚=%dms · 最大距离=%.0fm · MSPT保护=%.0fms · 已缓存实体=%d",
                cfg.enabled() ? "开启" : "关闭", cfg.formal_only(), cfg.max_rewind_ms(),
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

    private static boolean isManagedTarget(Entity entity) {
        return entity instanceof ServerPlayer || isPracticeTarget(entity)
                || TRAINING_BOT.equals(entity.getClass().getName());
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
        if (bullet == null || bullet.level().isClientSide() || !(bullet.getOwner() instanceof ServerPlayer shooter)
                || shooter.connection == null || !canFight(shooter, combatScope(shooter.getServer(), cfg))) return original;
        int rtt = shooter.connection.latency();
        if (rtt < 0) return original;
        return Math.max(original, MAX_SPEED_PER_TICK * (CLIENT_INTERP_TICKS + 2) + HITBOX_MARGIN);
    }

    public static boolean managesHitbox(Entity target, ServerPlayer shooter) {
        return config.enabled() && !shooter.level().isClientSide()
                && isManagedTarget(target);
    }

    private static final AABB NO_HIT = new AABB(0, -1024, 0, 0, -1024, 0);

    public static AABB matchBoundingBox(Entity target, ServerPlayer shooter, Vec3 start, Vec3 end, Projectile bullet, AABB fixedBox) {
        PairKey key = new PairKey(shooter.getUUID(), target.getUUID());
        LAST_EVALUATED.remove(key);
        // Use the raw entity box for every managed target. TaCZ's fixedBox expands/shifts by velocity.
        AABB current = target.getBoundingBox();
        boolean currentHit = current.clip(start, end).isPresent();
        // Rewind first: the current server box leads the client-rendered model by the interpolation.
        // Using it first makes shots register on a target the shooter cannot see yet.
        AABB rewind = compensatedBoundingBox(target, shooter, start, end, bullet);
        if (rewind != null) return rewind;
        RewindDecision decision = LAST_EVALUATED.get(key);
        if (decision != null && "rewound_miss".equals(decision.status())) return NO_HIT;
        return current;
    }

    private static AABB compensatedBoundingBox(Entity target, ServerPlayer shooter, Vec3 start, Vec3 end, Projectile bullet) {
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
        int flightTicks = bullet == null ? 0 : Math.max(0, bullet.tickCount);
        // Include the bullet's age so the rewind lands on the fire-time view the shooter actually saw.
        double rewindTicks = Math.min(MAX_TOTAL_REWIND_TICKS, networkTicks + CLIENT_INTERP_TICKS + flightTicks);
        if (rewindTicks <= 0) {
            return null;
        }
        Integer ackTick = RENDER_ACK.get(shooter.getUUID());
        int targetTick;
        if (ackTick != null && ackTick <= currentTick && currentTick - ackTick <= 40) {
            // ack is the client's current render time at impact; go back over the bullet flight,
            // then the client interpolation, so the hitbox matches the fire-time model.
            targetTick = ackTick - flightTicks - (int) CLIENT_INTERP_TICKS;
            targetTick = Math.max(currentTick - (int) MAX_TOTAL_REWIND_TICKS, targetTick);
        } else {
            targetTick = currentTick - Math.max(1, (int) Math.round(rewindTicks));
        }
        if (targetTick >= currentTick) return null;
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
        if (Math.abs(motion.x) + Math.abs(motion.z) > 1.0e-4
                && snapshot.pos().subtract(target.position()).dot(motion) > 0.0) {
            LAST_EVALUATED.put(key, new RewindDecision(currentTick, currentTick, 0, rtt, "blocked_rewind_ahead_of_motion"));
            return null;
        }
        // Allow the displacement implied by the actual rewind window, but never an arbitrary large value.
        double actualRewind = currentTick - targetTick;
        double allowed = MAX_SPEED_PER_TICK * actualRewind + HITBOX_MARGIN;
        if (displacement > allowed * allowed || snapshot.crouching() != target.isCrouching()
                || !(target instanceof ServerPlayer) && snapshot.box().equals(target.getBoundingBox())) {
            LAST_EVALUATED.put(key, new RewindDecision(currentTick, currentTick, 0, rtt, "blocked_displacement"));
            return null;
        }
        // Keep TaCZ's fixed hitbox shape (practice targets differ from the raw entity AABB), only move it to the historical position.
        Vec3 rewindOffset = snapshot.pos().subtract(target.position());
        AABB box = target.getBoundingBox().move(rewindOffset);
        var hit = box.clip(start, end).orElse(null);
        if (hit == null) {
            LAST_EVALUATED.put(key, new RewindDecision(currentTick, snapshot.gameTick(),
                    (int) Math.round(actualRewind), rtt, "rewound_miss"));
            return null;
        }
        var eye = shooter.getEyePosition();
        if (blockedByCover(shooter, start, hit)
                || blockedByCover(shooter, eye, hit)
                || blockedByCover(shooter, eye, hit.subtract(rewindOffset))
                || cfg.block_when_smoke_occluded() && SmokeOcclusion.occluded(shooter.serverLevel(), start, hit)) {
            LAST_EVALUATED.put(key, new RewindDecision(currentTick, currentTick, 0, rtt, "blocked_rewind_occlusion"));
            return null;
        }
        LAST_EVALUATED.put(key, new RewindDecision(
                currentTick, snapshot.gameTick(), (int) Math.round(actualRewind), rtt, "rewound"));
        return box;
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
