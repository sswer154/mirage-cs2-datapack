package com.sandrone.cs2grenade;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.BossEvent;
import net.minecraft.world.scores.ScoreHolder;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * C4 拆除读条：右键开始，读条期间的重复点击不影响进度。
 * 时长沿用数据包 cs2_cfg 的 defuse / kit_time / kit，带钳子时缩短。
 */
public final class C4Defuse {
    private static final Map<UUID, Channel> CHANNELS = new HashMap<>();

    private static final class Channel {
        final ServerPlayer player;
        final Vec3 start;
        final int startSlot;
        final int totalTicks;
        final net.minecraft.server.level.ServerBossEvent bar;
        int ticks;

        Channel(ServerPlayer player, int totalTicks) {
            this.player = player;
            this.start = player.position();
            this.startSlot = player.getInventory().selected;
            this.totalTicks = Math.max(10, totalTicks);
            this.bar = new net.minecraft.server.level.ServerBossEvent(
                    Component.literal("拆除 C4"),
                    BossEvent.BossBarColor.BLUE,
                    BossEvent.BossBarOverlay.PROGRESS);
            this.bar.setProgress(0.0f);
            this.bar.addPlayer(player);
        }
    }

    private C4Defuse() {
    }

    public static boolean isChanneling(ServerPlayer player) {
        return CHANNELS.containsKey(player.getUUID());
    }

    static void start(ServerPlayer player) {
        if (CHANNELS.containsKey(player.getUUID())) {
            return;
        }
        // 蹲下才能开始，减少误触
        if (!player.isShiftKeyDown()) {
            Cs2Grenade.debug("拆除未开始：没蹲下");
            return;
        }
        if (!canStart(player)) {
            Cs2Grenade.debug("拆除未开始：state={} team={} alive={} near={}",
                    fake("#state", "cs2_state", player), score(player, "cs2_team"),
                    score(player, "cs2_alive"), nearBomb(player, 3.5));
            return;
        }
        int total = cfg(player, "defuse") * 20;
        if (score(player, "cs2_kit") == 1) {
            total -= Math.max(0, cfg(player, "kit_time")) * 20;
        }
        if (total <= 0) {
            total = 20;
        }
        CHANNELS.put(player.getUUID(), new Channel(player, total));
        GrenadeManager.playDefuseSound((ServerLevel) player.level(), player.position());
        Cs2Grenade.debug("开始拆除 C4：{} tick", total);
    }

    public static void cancel(ServerPlayer player) {
        Channel ch = CHANNELS.remove(player.getUUID());
        if (ch != null) {
            ch.bar.removePlayer(player);
        }
    }

    public static void tick(ServerPlayer player) {
        Channel ch = CHANNELS.get(player.getUUID());
        if (ch == null) {
            return;
        }
        boolean sameSlot = player.getInventory().selected == ch.startSlot;
        boolean sneaking = player.isShiftKeyDown();
        boolean alive = player.isAlive();
        boolean can = canStart(player);
        boolean moved = player.position().distanceToSqr(ch.start) > 0.12 * 0.12;
        boolean look = lookingAtBomb(player);
        if (!(alive && can && !moved && look && sameSlot && sneaking)) {
            Cs2Grenade.debug("拆除中断 alive={} can={} moved={} look={} sameSlot={} sneak={}",
                    alive, can, moved, look, sameSlot, sneaking);
            cancel(player);
            return;
        }
        ch.ticks++;
        ch.bar.setProgress(Math.min(1.0f, (float) ch.ticks / (float) ch.totalTicks));
        if (ch.ticks >= ch.totalTicks) {
            CHANNELS.remove(player.getUUID());
            ch.bar.removePlayer(player);
            player.getServer().getCommands().performPrefixedCommand(
                    player.getServer().createCommandSourceStack().withSuppressedOutput(),
                    "execute as " + player.getScoreboardName() + " run function cs2:bomb/defused");
            Cs2Grenade.debug("拆除读条完成");
        }
    }

    static void clearFinished(Scoreboard board) {
        // Another CT may already have advanced their bar earlier in this server tick.
        if (!CHANNELS.isEmpty() && !canDefuse(board)) clearAll();
    }

    public static void clearAll() {
        for (Channel ch : CHANNELS.values()) {
            ch.bar.removePlayer(ch.player);
        }
        CHANNELS.clear();
    }

    public static boolean canStartFor(ServerPlayer player) {
        return canStart(player);
    }

    private static boolean canStart(ServerPlayer player) {
        if (score(player, "cs2_team") != 2 || score(player, "cs2_alive") != 1) {
            return false;
        }
        return canDefuse(player.getScoreboard()) && nearBomb(player, 3.5);
    }

    static boolean canDefuse(Scoreboard board) {
        return read(board, "#state", "cs2_state") == 4 && C4Objective.isPlanted(board)
                && read(board, "#bomb_timer", "cs2_bomb_timer") > 0
                && read(board, "#boom_armed", "cs2_counts") <= 0;
    }

    // Datapack tick precedes ServerTickEvent.Post. A -1 latch leaves exactly
    // the final tick available for an existing channel, then expires once.
    static boolean pendingExpiry(Scoreboard board) {
        return read(board, "#boom_armed", "cs2_counts") == -1
                && read(board, "#bomb_timer", "cs2_bomb_timer") == 1 && canDefuse(board);
    }

    private static int read(Scoreboard board, String name, String objective) {
        var key = board.getObjective(objective);
        var score = key == null ? null : board.getPlayerScoreInfo(ScoreHolder.forNameOnly(name), key);
        return score == null ? 0 : score.value();
    }

    /** 右键方块/空气时穿透草丛等非固体植物直接对准拆弹。 */
    static boolean tryStartByAim(ServerPlayer player) {
        if (!player.isShiftKeyDown()) {
            return false;
        }
        if (CHANNELS.containsKey(player.getUUID())) {
            return lookingAtBomb(player);
        }
        if (!canStart(player) || !lookingAtBomb(player)) {
            return false;
        }
        start(player);
        return CHANNELS.containsKey(player.getUUID());
    }

    /** 校验安包落点是否会被固体碰撞体包裹或遮挡，草丛等无碰撞植物视为可交互。 */
    static boolean isInteractablePlantPosition(ServerPlayer player) {
        if (!(player.level() instanceof ServerLevel level)) {
            return false;
        }
        Vec3 base = player.position();
        Vec3 bombCenter = base.add(0.0, 0.35, 0.0);
        BlockPos pos = BlockPos.containing(bombCenter);
        VoxelShape shape = level.getBlockState(pos).getCollisionShape(level, pos, CollisionContext.of(player));
        if (!shape.isEmpty()) {
            Vec3 local = bombCenter.subtract(pos.getX(), pos.getY(), pos.getZ());
            for (AABB aabb : shape.toAabbs()) {
                if (aabb.inflate(0.05).contains(local)) {
                    return false;
                }
            }
        }
        return hasColliderLineOfSight(level, player, player.getEyePosition(), bombCenter);
    }

    /** 读条与瞄准判定：穿透草丛/花/蕨/薄雪等非固体植物，但仍受实心方块遮挡。 */
    private static boolean lookingAtBomb(ServerPlayer player) {
        ServerLevel level = (ServerLevel) player.level();
        Vec3 eye = player.getEyePosition();
        Vec3 look = player.getViewVector(1.0f);
        Vec3 rayEnd = eye.add(look.scale(4.2));
        AABB box = player.getBoundingBox().inflate(3.5);
        for (Entity e : level.getEntitiesOfClass(Entity.class, box,
                ent -> ent.getTags().contains("cs2_bomb"))) {
            Vec3 target = e.position().add(0.0, 0.35, 0.0);
            Vec3 delta = target.subtract(eye);
            double distSqr = delta.lengthSqr();
            if (distSqr > 4.2 * 4.2) {
                continue;
            }
            AABB interactBox = new AABB(
                    e.getX() - 0.55, e.getY() - 0.1, e.getZ() - 0.55,
                    e.getX() + 0.55, e.getY() + 1.35, e.getZ() + 0.55);
            boolean aimed = interactBox.contains(eye);
            if (!aimed) {
                Optional<Vec3> hit = interactBox.clip(eye, rayEnd);
                aimed = hit.isPresent() || (distSqr > 1.0E-6 && look.dot(delta.normalize()) > 0.9);
            }
            if (aimed && hasColliderLineOfSight(level, player, eye, target)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasColliderLineOfSight(ServerLevel level, ServerPlayer player, Vec3 start, Vec3 end) {
        if (start.distanceToSqr(end) < 1.0E-6) {
            return true;
        }
        BlockHitResult hit = level.clip(new ClipContext(
                start, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        return hit.getType() == HitResult.Type.MISS
                || hit.getLocation().distanceToSqr(end) <= 0.25 * 0.25;
    }

    private static boolean nearBomb(ServerPlayer player, double range) {
        ServerLevel level = (ServerLevel) player.level();
        AABB box = player.getBoundingBox().inflate(range);
        for (Entity e : level.getEntitiesOfClass(Entity.class, box,
                ent -> ent.getTags().contains("cs2_bomb"))) {
            return true;
        }
        return false;
    }

    private static int score(ServerPlayer player, String objective) {
        var sb = player.getServer().getScoreboard();
        var obj = sb.getObjective(objective);
        if (obj == null) {
            return 0;
        }
        return sb.getOrCreatePlayerScore(net.minecraft.world.scores.ScoreHolder.forNameOnly(player.getScoreboardName()), obj).get();
    }

    private static int fake(String name, String objective, ServerPlayer player) {
        var sb = player.getServer().getScoreboard();
        var obj = sb.getObjective(objective);
        if (obj == null) {
            return 0;
        }
        return sb.getOrCreatePlayerScore(net.minecraft.world.scores.ScoreHolder.forNameOnly(name), obj).get();
    }

    private static int cfg(ServerPlayer player, String name) {
        return fake(name, "cs2_cfg", player);
    }
}
