package com.sandrone.cs2ai;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.event.common.GunFireEvent;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.FireMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.Vec3Argument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.ScoreHolder;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

@Mod(value = "cs2ai", dist = Dist.DEDICATED_SERVER)
public final class Cs2Ai {
    private static final ResourceLocation TEST_GUN = ResourceLocation.fromNamespaceAndPath("tacz", "glock_17");
    private static final int MAX_BOTS = 2;
    private static final int MAX_PROJECTILES = 128;
    private final List<TrainingBot> bots = new ArrayList<>();
    private final List<Projectile> projectiles = new ArrayList<>();
    private final Map<UUID, Vec3> previousSteps = new HashMap<>();
    private final List<Noise> noises = new ArrayList<>();
    private int stepSample;

    public Cs2Ai() {
        var bus = NeoForge.EVENT_BUS;
        bus.addListener(this::registerCommands);
        bus.addListener(this::tick);
        bus.addListener(this::stop);
        bus.addListener(this::trackProjectile);
        bus.addListener(EventPriority.LOWEST, this::damage);
        bus.addListener(EventPriority.LOWEST, this::gunshot);
        bus.addListener(this::explosion);
    }

    private void registerCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("cs2ai").requires(source -> source.hasPermission(2))
                .then(Commands.literal("spawn").then(Commands.argument("pos", Vec3Argument.vec3())
                        .executes(ctx -> spawn(ctx.getSource(), Vec3Argument.getVec3(ctx, "pos"), BotProfile.NORMAL))
                        .then(Commands.argument("difficulty", StringArgumentType.word())
                                .suggests((ctx, builder) -> {
                                    builder.suggest("easy");
                                    builder.suggest("normal");
                                    builder.suggest("hard");
                                    return builder.buildFuture();
                                })
                                .executes(ctx -> spawn(ctx.getSource(), Vec3Argument.getVec3(ctx, "pos"),
                                        parseProfile(StringArgumentType.getString(ctx, "difficulty")))))))
                .then(Commands.literal("patrol").then(Commands.argument("pos", Vec3Argument.vec3())
                        .executes(ctx -> addPoint(ctx.getSource(), Vec3Argument.getVec3(ctx, "pos"), false))))
                .then(Commands.literal("cover").then(Commands.argument("pos", Vec3Argument.vec3())
                        .executes(ctx -> addPoint(ctx.getSource(), Vec3Argument.getVec3(ctx, "pos"), true))))
                .then(Commands.literal("status").executes(ctx -> status(ctx.getSource())))
                .then(Commands.literal("clear").executes(ctx -> {
                    clear();
                    ctx.getSource().sendSuccess(() -> Component.literal("训练 Bot 和弹丸已清除。"), false);
                    return 1;
                })));
    }

    private static BotProfile parseProfile(String value) {
        return switch (value) {
            case "easy" -> BotProfile.EASY;
            case "normal" -> BotProfile.NORMAL;
            case "hard" -> BotProfile.HARD;
            default -> null;
        };
    }

    private int spawn(CommandSourceStack source, Vec3 pos, BotProfile profile) {
        if (profile == null) return fail(source, "难度可选 easy、normal、hard。");
        if (!trainingActive(source.getServer())) return fail(source, "只能在爆破训练进行时召唤 Bot。");
        if (source.getServer().getWorldData().getDifficulty() == net.minecraft.world.Difficulty.PEACEFUL) {
            return fail(source, "和平难度无法生成训练 Bot。");
        }
        if (bots.size() >= MAX_BOTS) return fail(source, "测试 Bot 已达到 2 个的上限。");
        ServerLevel level = source.getLevel();
        BlockPos floor = BlockPos.containing(pos).below();
        if (!level.hasChunkAt(floor) || !level.getWorldBorder().isWithinBounds(floor)
                || !level.getBlockState(floor).isFaceSturdy(level, floor, Direction.UP)) {
            return fail(source, "请选择已加载、脚下有地面的出生点。");
        }

        var gunData = TimelessAPI.getCommonGunIndex(TEST_GUN).orElse(null);
        if (gunData == null || !gunData.getGunData().getFireModeSet().contains(FireMode.SEMI)) {
            return fail(source, "测试枪 tacz:glock_17 未加载或没有半自动模式。");
        }
        int magazine = gunData.getGunData().getAmmoAmount();
        var stack = GunItemBuilder.create().setId(TEST_GUN).setFireMode(FireMode.SEMI)
                .setAmmoCount(magazine).setAmmoInBarrel(true).build(level.registryAccess());
        if (stack.isEmpty()) return fail(source, "无法创建训练枪械。");
        var bot = new TrainingBot(level, profile, stack, magazine, pos, source.getRotation().y);
        if (!level.noCollision(bot) || !level.addFreshEntity(bot)) {
            return fail(source, "该位置被占用或无法生成训练 Bot。");
        }
        bots.add(bot);
        bot.draw();
        source.sendSuccess(() -> Component.literal("已生成训练 Bot #" + bot.getId() + " · " + profile.name()), false);
        return 1;
    }

    private int addPoint(CommandSourceStack source, Vec3 point, boolean cover) {
        TrainingBot closest = null;
        double best = 48 * 48;
        for (TrainingBot bot : bots) {
            if (bot.level() != source.getLevel() || !bot.isAlive()) continue;
            double distance = bot.distanceToSqr(source.getPosition());
            if (distance >= best) continue;
            closest = bot;
            best = distance;
        }
        if (closest == null || !closest.brain.addPoint(point, cover)) {
            return fail(source, "附近没有 Bot，或点位不可用、重复、达到上限。");
        }
        source.sendSuccess(() -> Component.literal(cover ? "已添加掩体点。" : "已添加巡逻点。"), false);
        return 1;
    }

    private int status(CommandSourceStack source) {
        if (bots.isEmpty()) source.sendSuccess(() -> Component.literal("当前没有训练 Bot。"), false);
        for (TrainingBot bot : bots) {
            source.sendSuccess(() -> Component.literal("#" + bot.getId() + " " + bot.brain.status()), false);
        }
        return bots.size();
    }

    private static int fail(CommandSourceStack source, String message) {
        source.sendFailure(Component.literal(message));
        return 0;
    }

    private void tick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        if (bots.isEmpty() && projectiles.isEmpty()) return;
        if (!trainingActive(server)) {
            clear();
            return;
        }
        bots.removeIf(bot -> !bot.isAlive());
        projectiles.removeIf(Entity::isRemoved);
        if (bots.isEmpty()) {
            noises.clear();
            previousSteps.clear();
            return;
        }
        int now = server.getTickCount();
        sampleSteps(server, now);
        noises.removeIf(noise -> {
            if (now < noise.readyTick()) return false;
            for (TrainingBot bot : bots) {
                if (bot.level() == noise.level()) bot.brain.hear(noise.origin(), noise.range(), now);
            }
            return true;
        });
        for (TrainingBot bot : bots) {
            if (bot.level() instanceof ServerLevel level && level.isPositionEntityTicking(bot.blockPosition())) {
                bot.brain.tick(now);
            }
        }
    }

    private void sampleSteps(MinecraftServer server, int now) {
        if (now < stepSample) return;
        stepSample = now + 5;
        Map<UUID, Vec3> current = new HashMap<>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!validTarget(player, player.serverLevel())) continue;
            Vec3 pos = player.position();
            current.put(player.getUUID(), pos);
            Vec3 previous = previousSteps.get(player.getUUID());
            if (previous == null || !player.onGround() || player.isCrouching()) continue;
            double movement = pos.subtract(previous).horizontalDistanceSqr();
            if (movement < 0.09 || movement > 9 || Math.abs(pos.y - previous.y) > 1.5) continue;
            queueNoise(player.serverLevel(), pos.add(0, 0.8, 0), player.isSprinting() ? 13 : 8);
        }
        previousSteps.clear();
        previousSteps.putAll(current);
    }

    private void gunshot(GunFireEvent event) {
        if (event.getShooter() instanceof ServerPlayer player && validTarget(player, player.serverLevel())) {
            queueNoise(player.serverLevel(), player.getEyePosition(), 31);
        }
    }

    private void explosion(ExplosionEvent.Detonate event) {
        if (event.getLevel() instanceof ServerLevel level) queueNoise(level, event.getExplosion().center(), 40);
    }

    private void queueNoise(ServerLevel level, Vec3 origin, double range) {
        if (bots.isEmpty() || noises.size() >= 32 || !trainingActive(level.getServer())) return;
        noises.add(new Noise(level, origin, range, level.getServer().getTickCount() + 3));
    }

    private void trackProjectile(EntityJoinLevelEvent event) {
        if (!(event.getEntity() instanceof Projectile projectile) || !(projectile.getOwner() instanceof TrainingBot)) return;
        projectiles.removeIf(Entity::isRemoved);
        if (projectiles.size() >= MAX_PROJECTILES) event.setCanceled(true);
        else projectiles.add(projectile);
    }

    private void damage(LivingIncomingDamageEvent event) {
        if (!(event.getEntity().level() instanceof ServerLevel level)) return;
        var source = event.getSource();
        boolean fromBot = source.getEntity() instanceof TrainingBot
                || source.getDirectEntity() instanceof Projectile bullet && projectiles.contains(bullet);
        if (fromBot && (!(event.getEntity() instanceof ServerPlayer player) || !validTarget(player, level))) {
            event.setCanceled(true);
            return;
        }
        if (event.getEntity() instanceof TrainingBot bot) {
            if (!trainingActive(level.getServer())
                    || source.getEntity() instanceof ServerPlayer player && !validTarget(player, level)) {
                event.setCanceled(true);
            } else {
                bot.brain.hit(level.getServer().getTickCount());
            }
        }
    }

    private void stop(ServerStoppingEvent event) {
        clear();
    }

    private void clear() {
        for (Projectile projectile : projectiles) projectile.discard();
        for (TrainingBot bot : bots) bot.discard();
        projectiles.clear();
        bots.clear();
        previousSteps.clear();
        noises.clear();
        stepSample = 0;
    }

    static boolean validTarget(ServerPlayer player, ServerLevel level) {
        return player.level() == level && player.isAlive() && !player.isRemoved()
                && player.gameMode.getGameModeForPlayer() != GameType.SPECTATOR
                && player.gameMode.getGameModeForPlayer() != GameType.CREATIVE
                && trainingActive(level.getServer())
                && score(level.getServer(), player, "cs2_inmatch") == 1;
    }

    private static boolean trainingActive(MinecraftServer server) {
        int solo = score(server, ScoreHolder.forNameOnly("#solo"), "cs2_counts");
        int phase = score(server, ScoreHolder.forNameOnly("#state"), "cs2_state");
        return solo >= 1 && solo <= 2 && phase >= 2 && phase <= 4;
    }

    private static int score(MinecraftServer server, ScoreHolder holder, String objectiveName) {
        var board = server.getScoreboard();
        var objective = board.getObjective(objectiveName);
        if (objective == null) return 0;
        var score = board.getPlayerScoreInfo(holder, objective);
        return score == null ? 0 : score.value();
    }

    private record Noise(ServerLevel level, Vec3 origin, double range, int readyTick) {}
}
