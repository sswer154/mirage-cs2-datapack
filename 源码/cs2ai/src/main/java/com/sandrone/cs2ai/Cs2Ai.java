package com.sandrone.cs2ai;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.bus.api.IEventBus;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.event.common.GunFireEvent;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.FireMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.HashSet;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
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
import net.minecraft.world.entity.LivingEntity;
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
    private final Map<UUID, Set<ServerPlayer>> botViewers = new HashMap<>();
    private final Set<UUID> fallback = new HashSet<>();

    public Cs2Ai(IEventBus modBus, ModContainer container) {
        container.registerConfig(ModConfig.Type.COMMON, BotConfig.SPEC);
        modBus.addListener((net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent event) -> BotWire.register(event));
        var bus = NeoForge.EVENT_BUS;
        bus.addListener(this::registerCommands);
        bus.addListener(this::tick);
        bus.addListener(this::stop);
        bus.addListener(this::trackProjectile);
        bus.addListener(EventPriority.LOWEST, this::damage);
        bus.addListener(EventPriority.LOWEST, this::gunshot);
        bus.addListener(this::explosion);
        bus.addListener((PlayerEvent.StartTracking event) -> {
            if (!(event.getEntity() instanceof ServerPlayer viewer) || !(event.getTarget() instanceof TrainingBot bot)) return;
            if (viewer.connection != null && NetworkRegistry.hasChannel(viewer.connection, BotWire.TYPE.id())) {
                botViewers.computeIfAbsent(bot.getUUID(), id -> new HashSet<>()).add(viewer);
                PacketDistributor.sendToPlayer(viewer, new BotWire(bot.getUUID(), 1));
            } else if (fallback.add(viewer.getUUID())) {
                com.mojang.logging.LogUtils.getLogger().info("[cs2ai] {} viewer(s) using vanilla bot appearance", fallback.size());
            }
        });
        bus.addListener((PlayerEvent.StopTracking event) -> {
            if (!(event.getEntity() instanceof ServerPlayer viewer) || !(event.getTarget() instanceof TrainingBot bot)) return;
            var viewers = botViewers.get(bot.getUUID());
            if (viewers != null && viewers.remove(viewer)
                    && viewer.connection != null && NetworkRegistry.hasChannel(viewer.connection, BotWire.TYPE.id())) {
                PacketDistributor.sendToPlayer(viewer, new BotWire(bot.getUUID(), 0));
            }
        });
        bus.addListener((com.sandrone.cs2grenade.FlashDetonatedEvent event) -> {
            for (var bot : bots) {
                if (bot.level() == event.level()) bot.brain.flash(event.position(), event.range(), event.holdSeconds());
            }
        });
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
                .then(Commands.literal("match_spawn").requires(source -> source.getEntity() == null)
                        .then(Commands.argument("slot", IntegerArgumentType.integer(0, 15))
                                .executes(ctx -> spawn(ctx.getSource(), ctx.getSource().getPosition(), BotProfile.NORMAL,
                                        IntegerArgumentType.getInteger(ctx, "slot")))))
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
        return spawn(source, pos, profile, -1);
    }

    private int spawn(CommandSourceStack source, Vec3 pos, BotProfile profile, int matchSlot) {
        if (profile == null) return fail(source, "难度可选 easy、normal、hard。");
        if (matchSlot < 0 ? !trainingActive(source.getServer()) : !deathmatchActive(source.getServer())) {
            return fail(source, "当前比赛无法召唤 Bot。");
        }
        if (source.getServer().getWorldData().getDifficulty() == net.minecraft.world.Difficulty.PEACEFUL) {
            return fail(source, "和平难度无法生成训练 Bot。");
        }
        if (matchSlot < 0 && bots.size() >= MAX_BOTS || bots.size() >= 16) {
            return fail(source, "Bot 已达上限。");
        }
        ServerLevel level = source.getLevel();
        BlockPos floor = BlockPos.containing(pos).below();
        if (!level.hasChunkAt(floor) || !level.getWorldBorder().isWithinBounds(floor)
                || !level.getBlockState(floor).isFaceSturdy(level, floor, Direction.UP)) {
            return fail(source, "请选择已加载、脚下有地面的出生点。");
        }

        var tuning = BotConfig.tuning(profile);
        var weapon = ResourceLocation.tryParse(tuning.weapon().get());
        int category = matchSlot < 0 ? 0 : score(level.getServer(), ScoreHolder.forNameOnly("#state"), "cs2_dm_weapon");
        if (category > 0) weapon = ResourceLocation.parse(switch (category) {
            case 1 -> "tacz:m4a1";
            case 2 -> "tacz:ump45";
            case 3 -> "tacz:awm";
            case 4 -> "tacz:m870";
            case 5 -> "tacz:m249";
            default -> "tacz:glock_17";
        });
        if (weapon == null) weapon = TEST_GUN;
        var gunData = TimelessAPI.getCommonGunIndex(weapon).orElse(null);
        if (gunData == null && category == 0) {
            weapon = TEST_GUN;
            gunData = TimelessAPI.getCommonGunIndex(weapon).orElse(null);
        }
        if (gunData == null || gunData.getGunData().getFireModeSet().isEmpty()) {
            return fail(source, "Bot 武器未加载或没有可用射击模式。");
        }
        var modes = gunData.getGunData().getFireModeSet();
        var fireMode = modes.contains(FireMode.SEMI) ? FireMode.SEMI : modes.iterator().next();
        int magazine = gunData.getGunData().getAmmoAmount();
        var stack = GunItemBuilder.create().setId(weapon).setFireMode(fireMode)
                .setAmmoCount(magazine).setAmmoInBarrel(true).build(level.registryAccess());
        if (stack.isEmpty()) return fail(source, "无法创建训练枪械。");
        var bot = new TrainingBot(level, profile, stack, magazine, pos, source.getRotation().y);
        int armorRule = matchSlot < 0 ? 0 : score(level.getServer(), ScoreHolder.forNameOnly("#state"), "cs2_dm_armor");
        int armor = armorRule == 0 ? tuning.armor().get() : armorRule - 1;
        if (armor > 0) {
            armor(bot, EquipmentSlot.HEAD, new ItemStack(Items.NETHERITE_HELMET));
            armor(bot, EquipmentSlot.CHEST, new ItemStack(Items.NETHERITE_CHESTPLATE));
        }
        if (armor == 2) {
            armor(bot, EquipmentSlot.LEGS, new ItemStack(Items.NETHERITE_LEGGINGS));
            armor(bot, EquipmentSlot.FEET, new ItemStack(Items.NETHERITE_BOOTS));
        }
        if (!level.noCollision(bot) || !level.addFreshEntity(bot)) {
            return fail(source, "该位置被占用或无法生成训练 Bot。");
        }
        bots.add(bot);
        bot.draw();
        source.sendSuccess(() -> Component.literal("已生成训练 Bot #" + bot.getId() + " · " + profile.name()), false);
        return matchSlot < 0 ? 1 : bot.getId();
    }

    static void audit(ServerLevel level, int bot, String action) {
        var server = level.getServer();
        var commands = server.getCommands();
        if (!deathmatchActive(server) || commands.getDispatcher().findNode(List.of("cs2dm", "bot_event")) == null) return;
        commands.performPrefixedCommand(server.createCommandSourceStack().withLevel(level).withSuppressedOutput(),
                "cs2dm bot_event " + bot + " " + action);
    }

    private static void armor(TrainingBot bot, EquipmentSlot slot, ItemStack armor) {
        bot.setItemSlot(slot, armor);
        bot.setDropChance(slot, 0);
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
        if (!trainingActive(server) && !deathmatchActive(server)) {
            clear();
            return;
        }
        bots.removeIf(bot -> {
            if (bot.isAlive()) return false;
            botViewers.remove(bot.getUUID());
            return true;
        });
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
        } else if (event.getShooter() instanceof TrainingBot bot) {
            for (var viewer : botViewers.getOrDefault(bot.getUUID(), Set.of())) {
                if (viewer.connection != null && NetworkRegistry.hasChannel(viewer.connection, BotWire.TYPE.id())) {
                    PacketDistributor.sendToPlayer(viewer, new BotWire(bot.getUUID(), 2));
                }
            }
        }
    }

    private void explosion(ExplosionEvent.Detonate event) {
        if (event.getLevel() instanceof ServerLevel level) queueNoise(level, event.getExplosion().center(), 40);
    }

    private void queueNoise(ServerLevel level, Vec3 origin, double range) {
        if (bots.isEmpty() || noises.size() >= 32) return;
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
        var attacker = source.getEntity() instanceof TrainingBot bot ? bot
                : source.getDirectEntity() instanceof Projectile projectile && projectile.getOwner() instanceof TrainingBot bot ? bot : null;
        if (fromBot) {
            boolean accepted = event.getEntity() instanceof ServerPlayer player && attacker != null && validTarget(attacker, player, level)
                    || event.getEntity() instanceof TrainingBot bot && attacker != null && !attacker.isAlliedTo(bot) && attacker != bot;
            if (!accepted) {
                event.setCanceled(true);
                return;
            }
        }
        if (event.getEntity() instanceof TrainingBot bot) {
            if ((!trainingActive(level.getServer()) && !deathmatchActive(level.getServer()))
                    || source.getEntity() instanceof ServerPlayer player && !validTarget(bot, player, level)) {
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
        botViewers.clear();
        fallback.clear();
        stepSample = 0;
    }

    static boolean validTarget(TrainingBot bot, LivingEntity target, ServerLevel level) {
        if (target instanceof ServerPlayer player) return validTarget(player, level) && !bot.isAlliedTo(player);
        return target instanceof TrainingBot && target.isAlive() && target != bot && target.level() == level
                && deathmatchActive(level.getServer()) && !bot.isAlliedTo(target);
    }

    static boolean validTarget(ServerPlayer player, ServerLevel level) {
        return player.level() == level && player.isAlive() && !player.isRemoved()
                && player.gameMode.getGameModeForPlayer() != GameType.SPECTATOR
                && player.gameMode.getGameModeForPlayer() != GameType.CREATIVE
                && (deathmatchActive(level.getServer()) ? score(level.getServer(), player, "cs2_dm") == 1
                        : trainingActive(level.getServer()) && score(level.getServer(), player, "cs2_inmatch") == 1);
    }

    private static boolean deathmatchActive(MinecraftServer server) {
        return score(server, ScoreHolder.forNameOnly("#state"), "cs2_state") == 8;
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
