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
import com.tacz.guns.api.item.attachment.AttachmentType;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.FireMode;
import com.tacz.guns.resource.pojo.data.gun.Bolt;
import com.tacz.guns.util.AttachmentDataUtils;
import net.neoforged.fml.LogicalSide;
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
    private final Map<UUID, BotSteps> previousSteps = new HashMap<>();
    private final BotHearing noises = new BotHearing();
    private final java.util.Set<LivingEntity> endedLives =
            java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
    private static Cs2Ai instance;
    private com.sandrone.cs2grenade.GrenadeImpactEvent impact;
    private int impactTick;
    private final BotWork work = new BotWork();
    private final BotWork previewWork = new BotWork();
    private final BotDebug debug = new BotDebug();
    private int nextBot;
    private final Map<UUID, Set<ServerPlayer>> botViewers = new HashMap<>();
    private final Set<UUID> fallback = new HashSet<>();

    private void broadcastSkin(TrainingBot bot) {
        var payload = new BotSkinWire(bot.getUUID(), bot.skinPng, bot.slimSkin);
        var viewers = botViewers.get(bot.getUUID());
        if (viewers == null || viewers.isEmpty()) return;
        viewers.removeIf(viewer -> viewer.isRemoved() || viewer.hasDisconnected() || viewer.connection == null);
        if (viewers.isEmpty()) {
            botViewers.remove(bot.getUUID());
            return;
        }
        for (var viewer : viewers) {
            if (viewer.connection.isAcceptingMessages() && NetworkRegistry.hasChannel(viewer.connection, BotSkinWire.TYPE.id())) {
                PacketDistributor.sendToPlayer(viewer, payload);
            }
        }
    }

    static void broadcastAppearance(TrainingBot bot) {
        if (instance == null || bot.raid == null) return;
        var viewers = instance.botViewers.get(bot.getUUID());
        if (viewers == null || viewers.isEmpty()) return;
        viewers.removeIf(viewer -> viewer.isRemoved() || viewer.hasDisconnected() || viewer.connection == null);
        if (viewers.isEmpty()) {
            instance.botViewers.remove(bot.getUUID());
            return;
        }
        var payload = BotAppearanceWire.forBot(bot);
        for (var viewer : viewers) {
            if (viewer.connection.isAcceptingMessages()
                    && NetworkRegistry.hasChannel(viewer.connection, BotAppearanceWire.TYPE.id())) {
                PacketDistributor.sendToPlayer(viewer, payload);
            }
        }
    }

    public Cs2Ai(IEventBus modBus, ModContainer container) {
        instance = this;
        CorpseLoot.register();
        RaidLoop.register();
        container.registerConfig(ModConfig.Type.COMMON, BotConfig.SPEC,
                Cs2ConfigLayout.relativePath("cs2ai-common.toml"));
        var authoring = new BotAuthoring((source, pos, setup) -> {
            int id = spawn(source, pos, setup.profile(), -1, setup);
            return source.getLevel().getEntity(id) instanceof TrainingBot bot ? bot : null;
        }, this::broadcastSkin, (source, pos, setup) -> {
            int id = spawn(source, pos, setup.profile(), -3, setup);
            return id > 0 && source.getLevel().getEntity(id) instanceof TrainingBot bot ? bot : null;
        }, previewWork);
        authoring.register();
        new ExpeditionRun((source, pos, setup) -> {
            int id = spawn(source, pos, setup.profile(), -2, setup);
            return id > 0 && source.getLevel().getEntity(id) instanceof TrainingBot bot ? bot : null;
        }).register();
        var interactions = new InteractionAuthoring();
        interactions.register();
        var regionEditor = new RegionEditor();
        regionEditor.register();
        var expeditionEditor = new ExpeditionEditor(authoring);
        expeditionEditor.register();
        modBus.addListener((net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent event) -> {
            LobbyPickerWire.register(event, (payload, context) -> {}, (payload, context) ->
                    context.enqueueWork(() -> {
                        if (context.player() instanceof ServerPlayer player) LobbyPickerWire.select(player, payload);
                    }));
            BotWire.register(event);
            BotVoiceWire.register(event, (payload, context) -> {});
            RaidDoorWire.register(event, (payload, context) -> {});
            RaidVisionWire.register(event, (payload, context) -> {});
            RaidAtmosphereWire.register(event, (payload, context) -> {});
            RaidSceneWire.register(event, (payload, context) -> {});
            RaidVoteWire.register(event, (payload, context) -> {});
            BotSkinWire.register(event, (payload, context) -> {});
            BotAppearanceWire.register(event, (payload, context) -> {});
            ExpeditionEditorWire.register(event, (payload, context) -> {}, (payload, context) ->
                    context.enqueueWork(() -> {
                        if (context.player() instanceof ServerPlayer player) expeditionEditor.edit(player, payload);
                    }));
            InteractionWire.register(event, (payload, context) -> {}, (payload, context) ->
                    context.enqueueWork(() -> {
                        if (context.player() instanceof ServerPlayer player) interactions.edit(player, payload);
                    }));
            BotEditorWire.register(event, (payload, context) -> {}, (payload, context) -> {
                context.enqueueWork(() -> {
                    if (context.player() instanceof ServerPlayer player) authoring.edit(player, payload);
                });
            });
            RegionEditorWire.register(event, (payload, context) -> {}, (payload, context) -> {
                context.enqueueWork(() -> {
                    if (context.player() instanceof ServerPlayer player) regionEditor.save(player, payload);
                });
            }, (payload, context) -> context.enqueueWork(() -> {
                if (context.player() instanceof ServerPlayer player) regionEditor.preview(player, payload.map());
            }));
            BotDebugWire.register(event, (payload, context) -> {});
        });
        var bus = NeoForge.EVENT_BUS;
        TerminalCommands.register(bus);
        BotVoice.register(bus);
        bus.addListener(this::registerCommands);
        bus.addListener(this::tick);
        bus.addListener(this::stop);
        bus.addListener(EventPriority.LOWEST, this::trackProjectile);
        bus.addListener(EventPriority.LOWEST, this::damage);
        RaidDamage.register(bus);
        bus.addListener(EventPriority.LOWEST, this::hurt);
        bus.addListener(EventPriority.LOWEST, this::targetDeath);
        bus.addListener((net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent event) -> {
            if (event.getLevel() instanceof ServerLevel && event.getEntity() instanceof ServerPlayer player) {
                endedLives.add(player);
            }
        });
        bus.addListener(EventPriority.LOWEST, this::gunshot);
        bus.addListener(EventPriority.LOWEST, this::door);
        bus.addListener(EventPriority.LOWEST, this::raidPlayerDoor);
        bus.addListener(this::explosion);
        bus.addListener((com.sandrone.cs2grenade.GrenadeImpactEvent event) -> {
            impact = event;
            impactTick = event.level.getServer().getTickCount();
        });
        bus.addListener((PlayerEvent.StartTracking event) -> {
            if (!(event.getEntity() instanceof ServerPlayer viewer) || !(event.getTarget() instanceof TrainingBot bot)) return;
            if (viewer.connection != null && NetworkRegistry.hasChannel(viewer.connection, BotWire.TYPE.id())) {
                botViewers.computeIfAbsent(bot.getUUID(), id -> new HashSet<>()).add(viewer);
                PacketDistributor.sendToPlayer(viewer, new BotWire(bot.getUUID(), 1));
                if (bot.skinPng.length > 0 && NetworkRegistry.hasChannel(viewer.connection, BotSkinWire.TYPE.id())) {
                    PacketDistributor.sendToPlayer(viewer, new BotSkinWire(bot.getUUID(), bot.skinPng, bot.slimSkin));
                }
                if (bot.raid != null && NetworkRegistry.hasChannel(viewer.connection, BotAppearanceWire.TYPE.id())) {
                    PacketDistributor.sendToPlayer(viewer, BotAppearanceWire.forBot(bot));
                }
            } else if (fallback.add(viewer.getUUID()) && BotConfig.debugLogging()) {
                com.mojang.logging.LogUtils.getLogger().info("[cs2ai] {} viewer(s) using vanilla bot appearance", fallback.size());
            }
        });
        bus.addListener((PlayerEvent.StopTracking event) -> {
            if (!(event.getEntity() instanceof ServerPlayer viewer) || !(event.getTarget() instanceof TrainingBot bot)) return;
            var viewers = botViewers.get(bot.getUUID());
            if (viewers == null || !viewers.remove(viewer)) return;
            if (viewers.isEmpty()) botViewers.remove(bot.getUUID());
            if (!viewer.hasDisconnected() && viewer.connection != null && viewer.connection.isAcceptingMessages()
                    && NetworkRegistry.hasChannel(viewer.connection, BotWire.TYPE.id())) {
                PacketDistributor.sendToPlayer(viewer, new BotWire(bot.getUUID(), 0));
            }
        });
        bus.addListener((PlayerEvent.PlayerLoggedOutEvent event) -> {
            if (!(event.getEntity() instanceof ServerPlayer player)) return;
            fallback.remove(player.getUUID());
            botViewers.values().removeIf(viewers -> {
                viewers.remove(player);
                return viewers.isEmpty();
            });
        });
        bus.addListener((com.sandrone.cs2grenade.FlashDetonatedEvent event) -> {
            for (var bot : bots) {
                if (bot.level() == event.level() && event.raid() == (bot.raid != null)) bot.brain.flash(event.position(), event.range(), event.holdSeconds());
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
                                        IntegerArgumentType.getInteger(ctx, "slot")))
                                .then(Commands.argument("difficulty", IntegerArgumentType.integer(1, 4))
                                        .executes(ctx -> spawn(ctx.getSource(), ctx.getSource().getPosition(),
                                                BotProfile.values()[IntegerArgumentType.getInteger(ctx, "difficulty") - 1],
                                                IntegerArgumentType.getInteger(ctx, "slot"))))))
                .then(Commands.literal("match_route").requires(source -> source.getEntity() == null)
                        .then(Commands.argument("bot", IntegerArgumentType.integer(1))
                                .then(Commands.argument("point", Vec3Argument.vec3())
                                        .executes(ctx -> {
                                            var source = ctx.getSource();
                                            if (!(source.getLevel().getEntity(IntegerArgumentType.getInteger(ctx, "bot"))
                                                    instanceof TrainingBot bot) || !deathmatchActive(source.getServer())) return 0;
                                            return bot.brain.addRoutePoint(Vec3Argument.getVec3(ctx, "point")) ? 1 : 0;
                                        }))))
                .then(Commands.literal("patrol").then(Commands.argument("pos", Vec3Argument.vec3())
                        .executes(ctx -> addPoint(ctx.getSource(), Vec3Argument.getVec3(ctx, "pos"), false))))
                .then(Commands.literal("cover").then(Commands.argument("pos", Vec3Argument.vec3())
                        .executes(ctx -> addPoint(ctx.getSource(), Vec3Argument.getVec3(ctx, "pos"), true))))
                .then(Commands.literal("match_point").requires(source -> source.getEntity() == null)
                        .then(Commands.argument("bot", IntegerArgumentType.integer(1))
                                .then(Commands.argument("kind", StringArgumentType.word())
                                        .then(Commands.argument("pos", Vec3Argument.vec3()).executes(ctx -> {
                                            var source = ctx.getSource();
                                            if (!(source.getLevel().getEntity(IntegerArgumentType.getInteger(ctx, "bot"))
                                                    instanceof TrainingBot bot) || !deathmatchActive(source.getServer())) return 0;
                                            return bot.brain.addMapPoint(StringArgumentType.getString(ctx, "kind"),
                                                    Vec3Argument.getVec3(ctx, "pos")) ? 1 : 0;
                                        })))))
                .then(Commands.literal("trial_seed")
                        .then(Commands.argument("bot", IntegerArgumentType.integer(1))
                                .then(Commands.argument("seed", com.mojang.brigadier.arguments.LongArgumentType.longArg())
                                        .executes(ctx -> {
                                            var source = ctx.getSource();
                                            var entity = source.getLevel().getEntity(IntegerArgumentType.getInteger(ctx, "bot"));
                                            if (!(entity instanceof TrainingBot bot)
                                                    || !(bot.getTags().contains("cs2_editor_bot") || trainingActive(source.getServer()))) {
                                                return fail(source, "固定种子只适用于编辑器试跑或爆破训练 Bot。");
                                            }
                                            long seed = com.mojang.brigadier.arguments.LongArgumentType.getLong(ctx, "seed");
                                            previousSteps.remove(bot.getUUID());
                                            bot.brain.setTrialSeed(seed, source.getServer().getTickCount());
                                            source.sendSuccess(() -> Component.literal("Bot #" + bot.getId() + " 决策种子 " + seed), false);
                                            return 1;
                                        }))))
                .then(Commands.literal("squad").then(Commands.argument("bot", IntegerArgumentType.integer(1))
                        .then(Commands.literal("hold").executes(ctx -> squadOrder(ctx.getSource(),
                                IntegerArgumentType.getInteger(ctx, "bot"), BotBrain.SquadOrder.HOLD)))
                        .then(Commands.literal("retreat").executes(ctx -> squadOrder(ctx.getSource(),
                                IntegerArgumentType.getInteger(ctx, "bot"), BotBrain.SquadOrder.RETREAT)))
                        .then(Commands.literal("resume").executes(ctx -> squadOrder(ctx.getSource(),
                                IntegerArgumentType.getInteger(ctx, "bot"), BotBrain.SquadOrder.RESUME)))))
                .then(Commands.literal("status").executes(ctx -> status(ctx.getSource())))
                .then(Commands.literal("overlay")
                        .then(Commands.literal("on").executes(ctx -> debug.overlay(ctx.getSource().getPlayerOrException(), true)))
                        .then(Commands.literal("off").executes(ctx -> debug.overlay(ctx.getSource().getPlayerOrException(), false))))
                .then(Commands.literal("record")
                        .then(Commands.literal("start").then(Commands.argument("scenario", StringArgumentType.word())
                                .executes(ctx -> debug.start(ctx.getSource(), StringArgumentType.getString(ctx, "scenario"), bots))))
                        .then(Commands.literal("stop").executes(ctx -> {
                            debug.close();
                            ctx.getSource().sendSuccess(() -> Component.literal("Bot 决策记录已停止。"), false);
                            return 1;
                        })))
                .then(Commands.literal("perf")
                        .executes(ctx -> perf(ctx.getSource()))
                        .then(Commands.literal("on").executes(ctx -> {
                            work.start();
                            noises.resetMetrics();
                            return perf(ctx.getSource());
                        }))
                        .then(Commands.literal("off").executes(ctx -> {
                            work.stop();
                            return perf(ctx.getSource());
                        })))
                .then(Commands.literal("boss")
                        .then(Commands.literal("spawn")
                                .then(Commands.argument("kind", StringArgumentType.word())
                                        .suggests((ctx, builder) -> {
                                            builder.suggest("killa");
                                            builder.suggest("tagilla");
                                            builder.suggest("duo");
                                            builder.suggest("reshala");
                                            builder.suggest("sanitar");
                                            builder.suggest("gluhar");
                                            builder.suggest("random");
                                            return builder.buildFuture();
                                        })
                                        .then(Commands.argument("pos", Vec3Argument.vec3())
                                                .executes(ctx -> spawnBossCmd(ctx.getSource(),
                                                        StringArgumentType.getString(ctx, "kind"),
                                                        Vec3Argument.getVec3(ctx, "pos"),
                                                        "terminal_boss_trial"))
                                                .then(Commands.argument("zone", StringArgumentType.word())
                                                        .executes(ctx -> spawnBossCmd(ctx.getSource(),
                                                                StringArgumentType.getString(ctx, "kind"),
                                                                Vec3Argument.getVec3(ctx, "pos"),
                                                                StringArgumentType.getString(ctx, "zone")))))))
                        .then(Commands.literal("clear")
                                .executes(ctx -> clearBossTrial(ctx.getSource(), null))
                                .then(Commands.argument("zone", StringArgumentType.word())
                                        .executes(ctx -> clearBossTrial(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "zone"))))))
                .then(Commands.literal("clear").executes(ctx -> {
                    if (bots.stream().anyMatch(bot -> bot.raidMatch != null && bot.isAlive())) {
                        return fail(ctx.getSource(), "破冰船对局进行中，请先使用 /cs2raid stop。");
                    }
                    clear();
                    ctx.getSource().sendSuccess(() -> Component.literal("训练 Bot 和弹丸已清除。"), false);
                    return 1;
                })));
    }

    private int squadOrder(CommandSourceStack source, int id, BotBrain.SquadOrder order) {
        if (!(source.getLevel().getEntity(id) instanceof TrainingBot leader) || leader.expeditionGroup.isEmpty()
                || !ExpeditionRun.inPhase(source.getServer())) {
            return fail(source, "请选择当前 PvE 遭遇组里的 Bot。");
        }
        int now = source.getServer().getTickCount();
        int count = 0;
        for (var bot : bots) {
            if (bot.isAlive() && bot.level() == leader.level() && leader.expeditionGroup.equals(bot.expeditionGroup)) {
                bot.brain.setSquadOrder(order, now);
                count++;
            }
        }
        int affected = count;
        source.sendSuccess(() -> Component.literal("已向遭遇组下达指令 " + order + " · " + affected + " 名 Bot"), false);
        return count;
    }

    private int spawnBossCmd(CommandSourceStack source, String kind, Vec3 pos, String zone) {
        if (!RaidCombat.validZone(zone)) return fail(source, "战区名称无效。");
        if (source.getServer().getWorldData().getDifficulty() == net.minecraft.world.Difficulty.PEACEFUL) {
            return fail(source, "和平难度无法生成 Boss。");
        }
        return switch (kind.toLowerCase(java.util.Locale.ROOT)) {
            case "killa" -> {
                var killa = spawnTerminalBoss(source, BotRole.BOSS_KILLA, pos, zone);
                if (killa == null) yield 0;
                source.sendSuccess(() -> Component.literal("已生成 Killa #" + killa.getId() + " · 战区 " + zone), false);
                yield 1;
            }
            case "tagilla" -> {
                var tagilla = spawnTerminalBoss(source, BotRole.BOSS_TAGILLA, pos, zone);
                if (tagilla == null) yield 0;
                source.sendSuccess(() -> Component.literal("已生成 Tagilla #" + tagilla.getId() + " · 战区 " + zone), false);
                yield 1;
            }
            case "duo" -> {
                var killa = spawnTerminalBoss(source, BotRole.BOSS_KILLA, pos, zone);
                if (killa == null) yield 0;
                var tagilla = spawnTerminalBoss(source, BotRole.BOSS_TAGILLA, pos.add(2, 0, 0), zone);
                if (tagilla == null) {
                    killa.discard();
                    yield 0;
                }
                killa.raid.linkBrother(tagilla.getUUID());
                tagilla.raid.linkBrother(killa.getUUID());
                source.sendSuccess(() -> Component.literal("已生成 Killa #" + killa.getId() + " 与 Tagilla #" + tagilla.getId() + " · 战区 " + zone), false);
                yield 2;
            }
            case "reshala" -> spawnBossSquad(source, BotRole.BOSS_RESHALA, List.of(
                    BotRole.GUARD_RESHALA, BotRole.GUARD_RESHALA, BotRole.GUARD_RESHALA, BotRole.GUARD_RESHALA),
                    TerminalBossSquad.Kind.RESHALA, pos, zone, "Reshala");
            case "sanitar" -> spawnBossSquad(source, BotRole.BOSS_SANITAR, List.of(
                    BotRole.GUARD_SANITAR, BotRole.GUARD_SANITAR),
                    TerminalBossSquad.Kind.SANITAR, pos, zone, "Sanitar");
            case "gluhar" -> spawnBossSquad(source, BotRole.BOSS_GLUHAR, List.of(
                    BotRole.GUARD_GLUHAR_ASSAULT, BotRole.GUARD_GLUHAR_ASSAULT,
                    BotRole.GUARD_GLUHAR_SCOUT, BotRole.GUARD_GLUHAR_SCOUT,
                    BotRole.GUARD_GLUHAR_SECURITY, BotRole.GUARD_GLUHAR_SECURITY),
                    TerminalBossSquad.Kind.GLUHAR, pos, zone, "Glukhar");
            case "random" -> {
                var picked = TerminalBossSquad.rollZ08(source.getLevel().random::nextInt);
                yield spawnBossCmd(source, picked.name().toLowerCase(java.util.Locale.ROOT), pos, zone);
            }
            default -> fail(source, "类型可选 killa、tagilla、duo、reshala、sanitar、gluhar 或 random。");
        };
    }

    private int spawnBossSquad(CommandSourceStack source, BotRole bossRole, List<BotRole> guardRoles,
                               TerminalBossSquad.Kind kind, Vec3 pos, String zone, String label) {
        var boss = spawnTerminalBoss(source, bossRole, pos, zone);
        if (boss == null) return 0;
        var squad = new TerminalBossSquad(kind, boss.getUUID(), boss.position(), guardRoles.size());
        boss.raid.attachSquad(squad);
        int spawnedGuards = 0;
        for (int i = 0; i < guardRoles.size(); i++) {
            double angle = (2.0 * Math.PI * i) / guardRoles.size();
            Vec3 offset = pos.add(Math.cos(angle) * 2.4, 0, Math.sin(angle) * 2.4);
            var guard = spawnTerminalBoss(source, guardRoles.get(i), offset, zone);
            if (guard == null) guard = spawnTerminalBoss(source, guardRoles.get(i), pos, zone);
            if (guard == null) continue;
            guard.raid.attachSquad(squad);
            spawnedGuards++;
        }
        squad.setAliveGuards(spawnedGuards);
        int count = spawnedGuards;
        source.sendSuccess(() -> Component.literal("已生成 " + label + " 小队（1 + " + count + "） · 战区 " + zone), false);
        return 1 + spawnedGuards;
    }

    private TrainingBot spawnTerminalBoss(CommandSourceStack source, BotRole role, Vec3 pos, String zone) {
        var spec = RaidWeapons.resolve(role, source.getLevel().random);
        if (spec == null) {
            fail(source, "未找到可用 Boss 武器：" + role.name());
            return null;
        }
        var setup = new BotAuthoring.Setup(role.name(), BotProfile.BOSS, role.health, 0, spec.gun());
        var bounds = new net.minecraft.world.phys.AABB(
                pos.x - 48, pos.y - 16, pos.z - 48,
                pos.x + 48, pos.y + 16, pos.z + 48);
        var dummyZone = new RaidZones.Zone(zone, 1, bounds, List.of(), List.of());
        int id = spawn(source, pos, BotProfile.BOSS, -2, setup, dummyZone, spec.attachments());
        if (id <= 0) return null;
        TrainingBot bot = null;
        for (var candidate : bots) if (candidate.getId() == id) { bot = candidate; break; }
        if (bot == null) return null;
        var cfg = new net.minecraft.nbt.CompoundTag();
        cfg.putString("zoneId", zone);
        cfg.putString("botRole", role.name());
        cfg.putBoolean("standaloneBoss", true);
        bot.brain.setExpeditionBounds(bounds);
        bot.raid = new RaidCombat(bot, cfg);
        bot.removeTag(ExpeditionRun.BOT);
        bot.hideRaidName();
        bot.addTag("cs2_boss_trial");
        bot.addTag(RaidCombat.PREFIX + zone);
        bot.addTag("cs2_role." + role.name());
        bot.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH).setBaseValue(role.health);
        bot.setHealth(bot.getMaxHealth());
        CorpseLoot.equipDefaults(bot, role);
        for (var slot : RaidArmor.SLOTS) {
            var piece = RaidZones.spawnArmor(role, slot, source.getLevel().registryAccess());
            if (!piece.isEmpty()) armor(bot, slot, piece);
        }
        RaidWeapons.equipMeleeIfNeeded(bot, role);
        broadcastAppearance(bot);
        return bot;
    }

    private int clearBossTrial(CommandSourceStack source, String zone) {
        int removed = 0;
        var iter = bots.iterator();
        while (iter.hasNext()) {
            var bot = iter.next();
            if (!bot.getTags().contains("cs2_boss_trial")) continue;
            if (zone != null && (bot.raid == null || !zone.equals(bot.raid.zoneId))) continue;
            bot.discard();
            botViewers.remove(bot.getUUID());
            iter.remove();
            removed++;
        }
        int count = removed;
        source.sendSuccess(() -> Component.literal("已清除 " + count + " 名试打 Boss。"), false);
        return count;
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
        return spawn(source, pos, profile, matchSlot, null);
    }

    static TrainingBot spawnRaid(CommandSourceStack source, Vec3 pos, BotAuthoring.Setup setup, RaidZones.Zone zone) {
        return spawnRaid(source, pos, setup, zone, Map.of());
    }

    static TrainingBot spawnRaid(CommandSourceStack source, Vec3 pos, BotAuthoring.Setup setup, RaidZones.Zone zone,
                                 Map<AttachmentType, ResourceLocation> attachments) {
        return spawnRaid(source, pos, setup, zone, attachments, RaidFaction.LEGACY);
    }

    static TrainingBot spawnRaid(CommandSourceStack source, Vec3 pos, BotAuthoring.Setup setup, RaidZones.Zone zone,
                                 Map<AttachmentType, ResourceLocation> attachments, RaidFaction faction) {
        int id = instance.spawn(source, pos, setup.profile(), -2, setup, zone, attachments, faction == RaidFaction.CIVILIAN);
        // A freshly loaded chunk may not yet be tracked by ServerLevel.getEntity.
        if (id > 0) for (var bot : instance.bots) if (bot.getId() == id) return bot;
        throw new IllegalStateException("破冰船生成失败 " + zone.id() + " " + setup.name() + " " + pos);
    }

    private int spawn(CommandSourceStack source, Vec3 pos, BotProfile profile, int matchSlot, BotAuthoring.Setup preview) {
        return spawn(source, pos, profile, matchSlot, preview, null, Map.of());
    }

    private int spawn(CommandSourceStack source, Vec3 pos, BotProfile profile, int matchSlot,
                      BotAuthoring.Setup preview, RaidZones.Zone raidZone) {
        return spawn(source, pos, profile, matchSlot, preview, raidZone, Map.of());
    }

    private int spawn(CommandSourceStack source, Vec3 pos, BotProfile profile, int matchSlot,
                      BotAuthoring.Setup preview, RaidZones.Zone raidZone,
                      Map<AttachmentType, ResourceLocation> defaultAttachments) {
        return spawn(source, pos, profile, matchSlot, preview, raidZone, defaultAttachments, false);
    }

    private int spawn(CommandSourceStack source, Vec3 pos, BotProfile profile, int matchSlot,
                      BotAuthoring.Setup preview, RaidZones.Zone raidZone,
                      Map<AttachmentType, ResourceLocation> defaultAttachments, boolean unarmed) {
        if (profile == null) return fail(source, "难度可选 easy、normal、hard。");
        if (preview == null && (matchSlot < 0 ? !trainingActive(source.getServer()) : !deathmatchActive(source.getServer()))) {
            return fail(source, "当前比赛无法召唤 Bot。");
        }
        if (source.getServer().getWorldData().getDifficulty() == net.minecraft.world.Difficulty.PEACEFUL) {
            return fail(source, "和平难度无法生成训练 Bot。");
        }
        if (preview == null && (matchSlot < 0 && bots.size() >= MAX_BOTS || bots.size() >= 16)) {
            return fail(source, "Bot 已达上限。");
        }
        ServerLevel level = source.getLevel();
        BlockPos floor = BlockPos.containing(pos).below();
        if (!level.hasChunkAt(floor) || !level.getWorldBorder().isWithinBounds(floor)
                || !BotNavigation.hasFooting(level, pos)) {
            return fail(source, "请选择已加载、脚下有地面的出生点。");
        }

        var tuning = BotConfig.tuning(profile);
        var weapon = preview != null && preview.weapon() != null ? preview.weapon() : ResourceLocation.tryParse(tuning.weapon().get());
        int category = matchSlot < 0 ? 0 : score(level.getServer(), ScoreHolder.forNameOnly("#state"), "cs2_dm_weapon");
        DeathmatchLoadouts.Selection dmSelection = null;
        if (matchSlot >= 0) {
            dmSelection = DeathmatchLoadouts.select(level.getServer(), level.registryAccess(), category,
                    new java.util.Random(level.random.nextLong()));
        }
        if (dmSelection == null && category > 0) weapon = ResourceLocation.parse(switch (category) {
            case 1 -> "tacz:m4a1";
            case 2 -> "tacz:ump45";
            case 3 -> "tacz:m4a1";
            case 4 -> "tacz:m870";
            case 5 -> "tacz:m249";
            default -> "tacz:glock_17";
        });
        // Neither a missing shop entry nor a configured training rifle may reintroduce a sniper.
        if (weapon == null || (matchSlot >= 0 && dmSelection == null
                && !DeathmatchLoadouts.isGunLoaded(weapon.toString()))) weapon = TEST_GUN;
        ItemStack storedGun = ItemStack.EMPTY;
        net.minecraft.nbt.CompoundTag equipment = null;
        if (!unarmed && preview != null && !preview.loadouts().isEmpty()) {
            var names = preview.loadouts().getAllKeys().stream().sorted().toList();
            String selected = preview.equipment().isEmpty() ? names.get(level.random.nextInt(names.size())) : preview.equipment();
            equipment = BotLoadout.slots(preview.loadouts().getCompound(selected));
            storedGun = BotLoadout.read(level.registryAccess(), equipment, BotLoadout.PRIMARY);
            if (BotAuthoring.validEquipment(level.registryAccess(), storedGun)) {
                weapon = com.tacz.guns.api.item.IGun.getIGunOrNull(storedGun).getGunId(storedGun);
            } else {
                storedGun = ItemStack.EMPTY;
                if (equipment.contains(BotLoadout.PRIMARY)) {
                    source.sendFailure(Component.literal("装备预设「" + selected + "」的主武器或配件已缺失，改用默认装备。"));
                }
            }
        }
        ItemStack stack;
        int magazine;
        Bolt bolt;
        int emptyReloadTicks;
        int tacticalReloadTicks;
        double weaponSight;
        if (unarmed) {
            // addFreshEntity may immediately send pairing equipment. Clearing a
            // temporary gun later doesn't create an empty -> empty delta.
            stack = ItemStack.EMPTY;
            magazine = emptyReloadTicks = tacticalReloadTicks = 0;
            bolt = Bolt.OPEN_BOLT;
            weaponSight = 1;
        } else if (dmSelection != null) {
            stack = dmSelection.primaryStack();
            magazine = dmSelection.magazineSize();
            bolt = dmSelection.bolt();
            emptyReloadTicks = dmSelection.emptyReloadTicks();
            tacticalReloadTicks = dmSelection.tacticalReloadTicks();
            weaponSight = dmSelection.weaponSight();
        } else {
            var gunData = TimelessAPI.getCommonGunIndex(weapon).orElse(null);
            if (gunData == null && category == 0) {
                weapon = TEST_GUN;
                gunData = TimelessAPI.getCommonGunIndex(weapon).orElse(null);
            }
            if (gunData == null || gunData.getGunData().getFireModeSet().isEmpty()) {
                return fail(source, "Bot 武器未加载或没有可用射击模式。");
            }
            var modes = gunData.getGunData().getFireModeSet();
            var fireMode = modes.contains(FireMode.AUTO) ? FireMode.AUTO
                    : modes.contains(FireMode.SEMI) ? FireMode.SEMI : modes.iterator().next();
            var data = gunData.getGunData();
            magazine = data.getAmmoAmount();
            bolt = data.getBolt();
            boolean chambered = bolt != Bolt.OPEN_BOLT;
            var cooldown = data.getReloadData() == null ? null : data.getReloadData().getCooldown();
            emptyReloadTicks = cooldown == null ? 44 : Math.clamp(Math.round(cooldown.getEmptyTime() * 20), 15, 160);
            tacticalReloadTicks = cooldown == null ? 36 : Math.clamp(Math.round(cooldown.getTacticalTime() * 20), 15, 160);
            var builder = GunItemBuilder.create().setId(weapon).setFireMode(fireMode)
                    .setAmmoCount(Math.max(0, magazine - (chambered ? 1 : 0))).setAmmoInBarrel(chambered);
            if (storedGun.isEmpty() && defaultAttachments != null && !defaultAttachments.isEmpty()) {
                for (var entry : defaultAttachments.entrySet()) {
                    var attachmentId = entry.getValue();
                    if (TimelessAPI.getCommonAttachmentIndex(attachmentId).isPresent()) {
                        builder.putAttachment(entry.getKey(), attachmentId);
                    }
                }
            }
            stack = builder.build(level.registryAccess());
            if (!storedGun.isEmpty()) {
                stack = storedGun.copyWithCount(1);
            }
            if (!stack.isEmpty()) {
                int extended = AttachmentDataUtils.getAmmoCountWithAttachment(stack, data);
                if (extended > 0 && extended != magazine) magazine = extended;
                var gun = com.tacz.guns.api.item.IGun.getIGunOrNull(stack);
                if (gun != null) {
                    if (!storedGun.isEmpty()) {
                        gun.setCurrentAmmoCount(stack, Math.clamp(gun.getCurrentAmmoCount(stack), 0, magazine));
                    } else if (magazine != data.getAmmoAmount()) {
                        gun.setCurrentAmmoCount(stack, Math.max(0, magazine - (chambered ? 1 : 0)));
                        gun.setBulletInBarrel(stack, chambered);
                    }
                }
            }
            weaponSight = category == 6 || weapon.equals(TEST_GUN) ? .9 : 1;
        }
        if (!unarmed && stack.isEmpty()) return fail(source, "无法创建训练枪械。");
        var bot = new TrainingBot(level, profile, stack, magazine, bolt, emptyReloadTicks, tacticalReloadTicks, pos,
                source.getRotation().y, weaponSight, this::shareContact, matchSlot == -3 ? previewWork : work, debug);
        if (dmSelection != null) {
            bot.brain.setWeaponStyle(dmSelection.style());
            if (!dmSelection.secondaryStack().isEmpty()) bot.secondary(dmSelection.secondaryStack());
        }
        if (preview == null || matchSlot == -2 || matchSlot == -3) {
            var spawn = raidZone != null && raidZone.id().equals("BotZoneKorr_t2")
                    ? BotNavigation.bendSpawn(bot, pos, raidZone.bounds())
                    : BotNavigation.spawnPosition(bot, pos, raidZone == null ? null : raidZone.bounds());
            if (spawn == null) {
                // The server's match_spawn command returns -1 for temporary occupancy, 0 for failure.
                if (matchSlot >= 0 && BotNavigation.hasSpawnGround(bot, pos)) return -1;
                return fail(source, "出生点附近没有可站立且无人占用的位置。");
            }
            if (!spawn.equals(pos)) {
                bot.moveTo(spawn.x, spawn.y, spawn.z, source.getRotation().y, 0);
                bot.brain.reanchor(spawn, level.getServer().getTickCount());
            }
        }
        if (equipment != null) {
            var secondary = BotLoadout.read(level.registryAccess(), equipment, BotLoadout.SECONDARY);
            if (BotAuthoring.validEquipment(level.registryAccess(), secondary)) bot.secondary(secondary);
            else if (equipment.contains(BotLoadout.SECONDARY)) {
                source.sendFailure(Component.literal("副武器或其配件已缺失，跳过该槽位。"));
            }
            int capacity = preview.effectiveCapacity();
            var backpack = BotLoadout.backpack(level.registryAccess(), equipment, capacity);
            long occupied = BotLoadout.BACKPACK.subList(0, capacity).stream().filter(equipment::contains).count();
            if (backpack.size() < occupied) source.sendFailure(Component.literal("部分背包物品已缺失，跳过对应槽位。"));
            bot.utilities(backpack, capacity);
        }
        int armorRule = matchSlot < 0 ? 0 : score(level.getServer(), ScoreHolder.forNameOnly("#state"), "cs2_dm_armor");
        int armor = armorRule == 0 ? tuning.armor().get() : armorRule - 1;
        var difficultyData = level.getServer().getCommandStorage().get(BotAuthoring.STORAGE);
        String difficultyId = preview == null ? matchSlot >= 0 ? difficultyData.getString("lobby_difficulty") : "" : preview.difficultyId();
        var numbers = difficultyData.getCompound("difficulties").getCompound(difficultyId);
        bot.brain.customDifficulty(numbers);
        if (preview != null || matchSlot >= 0) {
            double health = preview != null ? preview.health()
                    : BotDifficulty.HEALTH.get(numbers, BotAuthoring.Setup.DEFAULT_HEALTH);
            var maxHealth = bot.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH);
            if (maxHealth != null) maxHealth.setBaseValue(health);
            bot.setHealth(bot.getMaxHealth());
        }
        if (preview != null) {
            var skin = difficultyData.getCompound("skins").getCompound(preview.skin());
            bot.skinPng = BotSkins.read(level.getServer(), skin);
            bot.slimSkin = skin.getBoolean("slim");
            bot.setCustomName(Component.literal(preview.name()));
            if (matchSlot == -2) bot.addTag(ExpeditionRun.BOT);
            else {
                bot.addTag("cs2_editor_bot");
                bot.configureEditorPreview();
            }
        }
        if (preview != null || !numbers.isEmpty()) {
            var armorAttribute = bot.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.ARMOR);
            if (armorAttribute != null) armorAttribute.setBaseValue(preview == null ? BotDifficulty.ARMOR.get(numbers, BotAuthoring.Setup.legacyArmor(armor)) : preview.armor());
        } else if (armor > 0) {
            armor(bot, EquipmentSlot.HEAD, new ItemStack(Items.NETHERITE_HELMET));
            armor(bot, EquipmentSlot.CHEST, new ItemStack(Items.NETHERITE_CHESTPLATE));
        }
        if (preview == null && numbers.isEmpty() && armor == 2) {
            armor(bot, EquipmentSlot.LEGS, new ItemStack(Items.NETHERITE_LEGGINGS));
            armor(bot, EquipmentSlot.FEET, new ItemStack(Items.NETHERITE_BOOTS));
        }
        if (profile == BotProfile.BOSS && preview == null && armorRule == 0 && armor == 2 && numbers.isEmpty()) {
            var toughness = bot.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.ARMOR_TOUGHNESS);
            if (toughness != null) toughness.setBaseValue(4);
        }
        // Hide the live label before the very first tracking packet, even for vanilla clients.
        if (raidZone != null) bot.hideRaidName();
        if (!level.noCollision(bot) || !level.addFreshEntity(bot)) {
            return fail(source, "该位置被占用或无法生成训练 Bot。");
        }
        if (preview != null && matchSlot != -2) {
            bot.keepEditorChunk();
            return bot.getId();
        }
        bot.mode = matchSlot >= 0 ? TrainingBot.Mode.DEATHMATCH
                : matchSlot == -2 ? TrainingBot.Mode.EXPEDITION : TrainingBot.Mode.TRAINING;
        if (bot.mode == TrainingBot.Mode.DEATHMATCH) bot.keepPvpChunk();
        bots.add(bot);
        if (!unarmed) bot.draw();
        bot.brain.recordSetup(level.getServer().getTickCount());
        source.sendSuccess(() -> Component.literal("已生成训练 Bot #" + bot.getId() + " · " + profile.name()), false);
        return matchSlot == -1 ? 1 : bot.getId();
    }

    static void audit(ServerLevel level, int bot, String action) {
        var server = level.getServer();
        var commands = server.getCommands();
        if (!deathmatchActive(server) || commands.getDispatcher().findNode(List.of("cs2dm", "bot_event")) == null) return;
        commands.performPrefixedCommand(server.createCommandSourceStack().withLevel(level).withSuppressedOutput(),
                "cs2dm bot_event " + bot + " " + action);
    }

    private int perf(CommandSourceStack source) {
        source.sendSuccess(() -> Component.literal(work.status(source.getServer().getTickTimesNanos()) + noises.status()), false);
        return 1;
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
        if (bots.isEmpty()) {
            source.sendSuccess(() -> Component.literal("当前没有训练 Bot。"), false);
            return 0;
        }
        int now = source.getServer().getTickCount();
        source.sendSuccess(() -> Component.literal("活跃 Bot 弹体 " + projectiles.size() + "/" + MAX_PROJECTILES), false);
        for (TrainingBot bot : bots) {
            boolean ticking = bot.level() instanceof ServerLevel level && level.isPositionEntityTicking(bot.blockPosition());
            String shot = bot.lastServerShotTick < 0 ? "暂无" : (now - bot.lastServerShotTick) + " tick 前";
            source.sendSuccess(() -> Component.literal("#" + bot.getId() + " " + (bot.raid == null ? bot.brain.status() : bot.raid.status())
                    + " · 区块 " + (ticking ? "活动" : "未 tick") + " · 服务端上次开火 " + shot), false);
        }
        return bots.size();
    }

    private static int fail(CommandSourceStack source, String message) {
        source.sendFailure(Component.literal(message));
        return 0;
    }

    private void targetDeath(net.neoforged.neoforge.event.entity.living.LivingDeathEvent event) {
        var target = event.getEntity();
        if (target instanceof ServerPlayer || target instanceof TrainingBot) endedLives.add(target);
        if (target instanceof TrainingBot victim && victim.mode != TrainingBot.Mode.TRAINING && bots.contains(victim)) {
            boolean pve = victim.mode == TrainingBot.Mode.EXPEDITION;
            int range = (pve ? BotConfig.PVE_RANGE : BotConfig.PVP_RANGE).get();
            int ttl = (pve ? BotConfig.PVE_TTL : BotConfig.PVP_TTL).get();
            for (var ally : bots) if (range > 0 && ally != victim && ally.isAlive()
                    && BotCoordination.allies(victim, ally) && ally.distanceToSqr(victim) <= range * range)
                ally.brain.danger.lost(victim.position(), victim.getServer().getTickCount(), ttl);
        }
        if (!(target instanceof TrainingBot dead) || dead.mode != TrainingBot.Mode.DEATHMATCH
                || !(dead.level() instanceof ServerLevel level) || !deathmatchActive(level.getServer())) {
            if (target.level() instanceof ServerLevel dLevel && deathmatchActive(dLevel.getServer())
                    && target instanceof ServerPlayer dp && score(dLevel.getServer(), dp, "cs2_dm") == 1) {
                DeathmatchHotspots.recordKill(dLevel, dp.position(), dLevel.getServer().getTickCount());
            }
            return;
        }
        DeathmatchHotspots.recordKill(level, dead.position(), level.getServer().getTickCount());
        for (TrainingBot bot : bots) {
            if (bot != dead && bot.mode == TrainingBot.Mode.DEATHMATCH && bot.level() == level
                    && bot.isAlive() && bot.distanceToSqr(dead) <= 32 * 32) {
                bot.brain.hearBotDeath(dead.position(), level.getServer().getTickCount());
            }
        }
    }

    private boolean deathmatchWasActive;

    private void tick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        boolean dmNow = deathmatchActive(server);
        if (deathmatchWasActive && !dmNow) DeathmatchHotspots.clearAll();
        deathmatchWasActive = dmNow;
        debug.tick(server, bots);
        int now = server.getTickCount();
        if (!endedLives.isEmpty()) {
            noises.forget(endedLives);
            for (var target : endedLives) {
                previousSteps.remove(target.getUUID());
                for (var bot : bots) {
                    if (bot.raid != null) bot.raid.forget(target);
                    else bot.brain.forgetTarget(target, now);
                }
            }
            endedLives.clear();
        }
        if (impactTick != now) impact = null;
        if (bots.isEmpty() && projectiles.isEmpty()) {
            noises.clear();
            previousSteps.clear();
            return;
        }
        bots.removeIf(bot -> {
            // Remove dead bots from AI immediately. Vanilla owns their death animation and removal.
            if (!bot.isAlive()) {
                if (bot.raid != null && bot.confirmedDeath()) bot.raid.reportLoss(bots, now);
                bot.releaseResources();
                botViewers.remove(bot.getUUID());
                return true;
            }
            if (switch (bot.mode) {
                case TRAINING -> trainingActive(server);
                case DEATHMATCH -> deathmatchActive(server);
                case EXPEDITION -> bot.raidMatch != null || bot.raid != null && bot.raid.standaloneBoss || ExpeditionRun.inPhase(server);
            }) return false;
            bot.discard();
            botViewers.remove(bot.getUUID());
            return true;
        });
        projectiles.removeIf(projectile -> {
            if (projectile.isRemoved() || !(projectile.level() instanceof ServerLevel level)
                    || level.getEntity(projectile.getId()) != projectile) return true;
            if (projectile.getOwner() instanceof TrainingBot bot && !bot.isRemoved()) return false;
            projectile.discard();
            return true;
        });
        if (bots.isEmpty()) {
            noises.clear();
            previousSteps.clear();
            return;
        }
        long startedWork = work.startTick();
        boolean pvpPaused = deathmatchPaused(server);
        Map<net.minecraft.world.scores.Team, List<TrainingBot>> pvpTeams = new HashMap<>();
        for (var unit : bots) {
            if (unit.mode == TrainingBot.Mode.DEATHMATCH) {
                unit.keepPvpChunk();
                var team = unit.getTeam();
                if (team != null) pvpTeams.computeIfAbsent(team, ignored -> new ArrayList<>()).add(unit);
            }
        }
        for (var unit : bots) {
            var team = unit.mode == TrainingBot.Mode.DEATHMATCH ? unit.getTeam() : null;
            unit.brain.setTeamPeers(team == null ? List.of() : pvpTeams.getOrDefault(team, List.of()));
        }
        sampleSteps(server, now);
        noises.dispatch(now, bots, work);
        BotCoordination.dispatch(bots, now);
        for (var unit : bots) {
            if (unit.mode == TrainingBot.Mode.TRAINING || unit.raid != null) continue;
            for (var peer : bots) if (peer != unit && peer.raid == null && peer.level() == unit.level()
                    && !BotCoordination.allies(unit, peer) && unit.distanceToSqr(peer) <= 12 * 12) {
                unit.brain.wakeNear(now);
                break;
            }
        }
        int first = Math.floorMod(nextBot++, bots.size());
        boolean expeditionPaused = ExpeditionRun.paused(server);
        for (int i = 0; i < bots.size(); i++) {
            TrainingBot bot = bots.get((first + i) % bots.size());
            if (bot.raidMatch != null ? bot.raidMatch.paused()
                    : expeditionPaused && bot.getTags().contains(ExpeditionRun.BOT)) continue;
            if (bot.mode == TrainingBot.Mode.DEATHMATCH && (pvpPaused || bot.isNoAi())) {
                if (!bot.getNavigation().isDone()) bot.getNavigation().stop();
                continue;
            }
            if (bot.level() instanceof ServerLevel level && level.isPositionEntityTicking(bot.blockPosition())) {
                if (bot.raid != null) bot.raid.tick(now, bots);
                else bot.brain.tick(now);
            } else {
                if (bot.raid != null) bot.raid.suspend();
                bot.brain.reportInactiveChunk(now);
            }
        }
        work.finishTick(startedWork);
    }

    static boolean audiblePlayer(ServerPlayer player, ServerLevel level) {
        return validTarget(player, level) || ExpeditionRun.inPhase(level.getServer()) && ExpeditionRun.participating(player)
                || player.level() == level && RaidZones.standing(player)
                || hasStandaloneBoss(level) && player.level() == level && player.isAlive()
                && !player.isCreative() && !player.isSpectator() && !player.getTags().contains("cs2_icebreaker");
    }

    private static boolean hasStandaloneBoss(ServerLevel level) {
        if (instance == null) return false;
        for (var bot : instance.bots) {
            if (bot.level() == level && bot.isAlive() && bot.raid != null && bot.raid.standaloneBoss) return true;
        }
        return false;
    }

    private void sampleSteps(MinecraftServer server, int now) {
        previousSteps.values().removeIf(step -> step.entity.isRemoved() || !step.entity.isAlive()
                || step.entity.level() != step.level);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            sampleStep(player, player.serverLevel(), now);
        }
        for (TrainingBot bot : bots) {
            if (bot.level() instanceof ServerLevel level && level.isPositionEntityTicking(bot.blockPosition()))
                sampleStep(bot, level, now);
            else previousSteps.remove(bot.getUUID());
        }
    }

    private void sampleStep(LivingEntity source, ServerLevel level, int now) {
        if (!BotSteps.eligible(source)) {
            previousSteps.remove(source.getUUID());
            return;
        }
        BotSteps step = previousSteps.get(source.getUUID());
        if (step == null || step.entity != source || step.level != level) {
            step = new BotSteps(source);
            previousSteps.put(source.getUUID(), step);
        }
        step.sample(now, action -> queueNoise(level, source.position().add(0, .12, 0), action.range(), source, action.kind()));
    }

    private void gunshot(GunFireEvent event) {
        if (event.getLogicalSide() != LogicalSide.SERVER || event.isCanceled()) return;
        var shooter = event.getShooter();
        if (!(shooter.level() instanceof ServerLevel level)) return;
        if (shooter instanceof ServerPlayer player) RaidLoop.fired(player, level.getServer().getTickCount());
        if (deathmatchActive(level.getServer()) && (shooter instanceof TrainingBot dmBot && dmBot.mode == TrainingBot.Mode.DEATHMATCH
                || shooter instanceof ServerPlayer dmPlayer && score(level.getServer(), dmPlayer, "cs2_dm") == 1)) {
            DeathmatchHotspots.recordShot(level, shooter.position(), level.getServer().getTickCount());
        }
        if (shooter instanceof TrainingBot unit && unit.raid != null && !unit.raid.canFire(level.getServer().getTickCount())) {
            event.setCanceled(true);
            return;
        }
        if (shooter instanceof TrainingBot && projectileCapacityReached()) {
            event.setCanceled(true);
            work.blockShot();
            return;
        }
        if (shooter instanceof TrainingBot bot) {
            bot.lastServerShotTick = level.getServer().getTickCount();
            work.shot();
            audit(level, bot.getId(), "shot");
            var viewers = botViewers.get(bot.getUUID());
            if (viewers != null && !viewers.isEmpty()) {
                viewers.removeIf(viewer -> viewer.isRemoved() || viewer.hasDisconnected() || viewer.connection == null);
                if (viewers.isEmpty()) {
                    botViewers.remove(bot.getUUID());
                } else {
                    for (var viewer : viewers) {
                        if (viewer.connection.isAcceptingMessages() && NetworkRegistry.hasChannel(viewer.connection, BotWire.TYPE.id())) {
                            PacketDistributor.sendToPlayer(viewer, new BotWire(bot.getUUID(), 2));
                        }
                    }
                }
            }
        }
    }

    public static void weaponSound(LivingEntity source, int radius, String sound) {
        if (instance == null || !(source.level() instanceof ServerLevel level)
                || !level.getServer().isSameThread() || instance.bots.isEmpty()
                || !(source instanceof TrainingBot || source instanceof ServerPlayer player && audiblePlayer(player, level))) return;
        NoiseKind kind = switch (sound) {
            case "shoot", "shoot_3p" -> NoiseKind.SHOT;
            case "silence", "silence_3p" -> NoiseKind.QUIET_SHOT;
            case "reload_tactical", "reload_empty" -> NoiseKind.RELOAD;
            default -> null;
        };
        if (kind != null) instance.queueNoise(level, Vec3.atLowerCornerOf(source.blockPosition()), radius, source, kind);
    }

    // GrenadeAudio has no thrower parameter. Scope attribution to this synchronous blast only.
    private static final ThreadLocal<LivingEntity> RAID_THROWER = new ThreadLocal<>();

    public static void withRaidThrower(LivingEntity thrower, Runnable play) {
        var previous = RAID_THROWER.get();
        RAID_THROWER.set(thrower);
        try {
            play.run();
        } finally {
            if (previous == null) RAID_THROWER.remove();
            else RAID_THROWER.set(previous);
        }
    }

    public static void grenadeSound(ServerLevel level, Vec3 origin, float radius, String event) {
        if (instance == null || !level.getServer().isSameThread() || instance.bots.isEmpty()) return;
        LivingEntity source = event == null ? RAID_THROWER.get() : null;
        if (event != null) {
            if (event.startsWith("grenade.collide_") || event.startsWith("grenade.impact_")) {
                var impact = instance.impact;
                if (impact != null && impact.level == level && instance.impactTick == level.getServer().getTickCount()
                        && impact.position.equals(origin)) source = impact.thrower;
                instance.impact = null;
            } else if (event.startsWith("grenade.")) {
                // Draw, pin and fuse originate at the holder's feet.
                for (var player : level.players()) if (player.position().equals(origin)) { source = player; break; }
            }
        }
        instance.queueNoise(level, origin, radius, source, event == null ? NoiseKind.EXPLOSION : NoiseKind.GRENADE_IMPACT);
    }

    private void door(net.neoforged.neoforge.event.PlayLevelSoundEvent.AtPosition event) {
        if (!(event.getLevel() instanceof ServerLevel level) || event.isCanceled() || event.getSound() == null
                || event.getNewVolume() <= 0) return;
        if (bots.isEmpty()) return;
        var sound = event.getSound().value();
        String path = sound.getLocation().getPath();
        if (path.endsWith("_door.open") || path.endsWith("_door.close")) {
            queueNoise(level, event.getPosition(), sound.getRange(event.getNewVolume()), null, NoiseKind.DOOR);
        }
    }

    // Position-only level sounds lack the actor. Keep them for ordinary bots, and attribute
    // raid door interactions to the player only, never to a nearby guest or an automatic door.
    private void raidPlayerDoor(net.neoforged.neoforge.event.VanillaGameEvent event) {
        if (event.isCanceled() || bots.isEmpty() || !(event.getCause() instanceof ServerPlayer player)) return;
        var kind = event.getVanillaEvent();
        if (!kind.is(net.minecraft.world.level.gameevent.GameEvent.BLOCK_OPEN)
                && !kind.is(net.minecraft.world.level.gameevent.GameEvent.BLOCK_CLOSE)) return;
        var pos = BlockPos.containing(event.getEventPosition());
        if (player.level().getBlockState(pos).getBlock() instanceof net.minecraft.world.level.block.DoorBlock)
            raidDoor(player, pos);
    }

    static void raidDoor(ServerPlayer player, BlockPos position) {
        if (instance == null || instance.bots.isEmpty()) return;
        instance.raidNoise(player.serverLevel(), Vec3.atCenterOf(position), 16, player, NoiseKind.DOOR);
    }

    private void raidNoise(ServerLevel level, Vec3 point, double range, LivingEntity source, NoiseKind kind) {
        if (!(source instanceof ServerPlayer) || !level.getServer().isSameThread() || bots.isEmpty()) return;
        noises.offer(level, point, range, source, kind, level.getServer().getTickCount(),
                bots.stream().filter(bot -> bot.raid != null).toList());
    }

    private void explosion(ExplosionEvent.Detonate event) {
        // Vanilla ClientboundExplodePacket is sent within 64 blocks.
        if (event.getLevel() instanceof ServerLevel level) {
            var blast = event.getExplosion();
            queueNoise(level, blast.center(), 64, null, NoiseKind.VANILLA_EXPLOSION);
            raidNoise(level, blast.center(), 64, blast.getIndirectSourceEntity(), NoiseKind.VANILLA_EXPLOSION);
        }
    }

    private void queueNoise(ServerLevel level, Vec3 origin, double range, LivingEntity source, NoiseKind kind) {
        if (!level.getServer().isSameThread() || bots.isEmpty()) return;
        noises.offer(level, origin, range, source, kind, level.getServer().getTickCount(), bots);
    }

    private void trackProjectile(EntityJoinLevelEvent event) {
        if (event.isCanceled() || !(event.getEntity() instanceof Projectile projectile)
                || !(projectile.getOwner() instanceof TrainingBot owner)) return;
        if (owner.raid != null && projectile instanceof com.tacz.guns.entity.EntityKineticBullet) {
            int tick = owner.getServer().getTickCount();
            if (!owner.raid.canFire(tick)) {
                event.setCanceled(true);
                return;
            }
            owner.raid.launch(projectile, tick);
        }
        if (owner.raidMatch != null) {
            projectile.addTag(RaidZones.SHOT);
            if (owner.raidMatch.terminal) projectile.addTag(TerminalCampaign.PLAYING);
        }
        if (projectileCapacityReached()) {
            event.setCanceled(true);
            work.cancelProjectile();
        } else projectiles.add(projectile);
    }

    private boolean projectileCapacityReached() {
        if (projectiles.size() < MAX_PROJECTILES) return false;
        projectiles.removeIf(Entity::isRemoved);
        return projectiles.size() >= MAX_PROJECTILES;
    }

    private void damage(LivingIncomingDamageEvent event) {
        if (!(event.getEntity().level() instanceof ServerLevel level)) return;
        var source = event.getSource();
        var attacker = botAttacker(source);
        boolean trackedProjectile = source.getDirectEntity() instanceof Projectile bullet && projectiles.contains(bullet);
        if (attacker != null || trackedProjectile) {
            if (attacker == null || !validTarget(attacker, event.getEntity(), level)
                    && !friendlyDeathmatchDamage(attacker, event.getEntity(), level)) {
                event.setCanceled(true);
                return;
            }
        }
        if (event.getEntity() instanceof TrainingBot bot) {
            if (bot.raidMatch != null) {
                if (!RaidHitEligibility.icebreakerDamage(bot, source)) event.setCanceled(true);
                return;
            }
            if (bot.raid != null && bot.raid.standaloneBoss) {
                if (source.getEntity() instanceof ServerPlayer player && !validTarget(bot, player, level)) {
                    event.setCanceled(true);
                }
                return;
            }
            if (bot.getTags().contains(ExpeditionRun.BOT) && ExpeditionRun.paused(level.getServer())) {
                event.setCanceled(true);
                return;
            }
            if ((!trainingActive(level.getServer()) && !deathmatchActive(level.getServer())
                    && !ExpeditionRun.inPhase(level.getServer()))
                    || source.getEntity() instanceof ServerPlayer player && !validTarget(bot, player, level)
                    && !friendlyDeathmatchDamage(bot, player, level)) {
                event.setCanceled(true);
            }
        }
    }

    private static boolean friendlyDeathmatchDamage(TrainingBot bot, LivingEntity target, ServerLevel level) {
        var team = bot.getTeam();
        return deathmatchActive(level.getServer()) && bot.mode == TrainingBot.Mode.DEATHMATCH
                && team != null && team.isAllowFriendlyFire() && target != bot && target.getTeam() == team
                && (target instanceof ServerPlayer player && validTarget(player, level)
                || target instanceof TrainingBot ally && ally.mode == TrainingBot.Mode.DEATHMATCH && ally.isAlive());
    }

    private void hurt(net.neoforged.neoforge.event.entity.living.LivingDamageEvent.Post event) {
        if (event.getNewDamage() > 0 && event.getSource().getDirectEntity() instanceof Projectile) {
            var shooter = botAttacker(event.getSource());
            if (shooter != null) {
                work.hit(event.getNewDamage());
                shooter.brain.aimState.confirmed(event.getEntity());
            }
        }
        if (event.getNewDamage() > 0 && event.getEntity().level() instanceof ServerLevel hitLevel
                && deathmatchActive(hitLevel.getServer())
                && (event.getEntity() instanceof TrainingBot dmHit && dmHit.mode == TrainingBot.Mode.DEATHMATCH
                || event.getEntity() instanceof ServerPlayer dmPlayer && score(hitLevel.getServer(), dmPlayer, "cs2_dm") == 1)) {
            DeathmatchHotspots.recordHit(hitLevel, event.getEntity().position(), hitLevel.getServer().getTickCount());
        }
        if (event.getNewDamage() <= 0 || !(event.getEntity() instanceof TrainingBot bot)
                || !(bot.level() instanceof ServerLevel level)) return;
        var source = event.getSource();
        var attacker = source.getEntity();
        if (attacker == null) attacker = source.getDirectEntity();
        if (attacker instanceof Projectile projectile) attacker = projectile.getOwner();
        if (bot.raidMatch != null && attacker instanceof ServerPlayer player) {
            if (RaidHitEligibility.accepts(bot, player))
                bot.raid.attackedBy(player, source, level.getServer().getTickCount());
            return;
        }
        if (bot.raid != null && bot.raid.standaloneBoss && attacker instanceof ServerPlayer player) {
            if (validTarget(bot, player, level))
                bot.raid.attackedBy(player, source, level.getServer().getTickCount());
            return;
        }
        if (!(attacker instanceof LivingEntity enemy) || !validTarget(bot, enemy, level)) return;
        if (bot.raid != null) {
            bot.raid.alert(enemy, enemy.position());
            return;
        }
        var offset = enemy.position().subtract(bot.position());
        double distance = offset.horizontalDistance();
        var direction = new Vec3(offset.x, 0, offset.z).normalize();
        var signal = bot.position().add(direction.scale(Math.clamp(distance, 2, 8)));
        bot.brain.hit(level.getServer().getTickCount(), signal, enemy);
    }

    private void shareContact(TrainingBot sender, BotBrain.Contact contact) {
        var position = contact.position();
        var team = sender.getTeam();
        if (!(sender.level() instanceof ServerLevel level)) return;
        if (!sender.expeditionGroup.isEmpty()) {
            var group = bots.stream().filter(ally -> ally != sender && ally.raid == null && ally.isAlive() && ally.level() == level
                            && ally.expeditionGroup.equals(sender.expeditionGroup) && ally.brain.withinExpeditionBounds(position)
                            && ally.distanceToSqr(sender) <= ally.brain.sightRangeSquared())
                    .sorted(java.util.Comparator.comparingDouble((TrainingBot ally) -> ally.distanceToSqr(position))
                            .thenComparingInt(TrainingBot::getId)).toList();
            int now = level.getServer().getTickCount();
            boolean assigned = false;
            for (var ally : group) {
                boolean advances = !assigned && ally.brain.squadRole() == BotBrain.SquadRole.ASSAULT;
                ally.brain.receiveContact(contact, now, advances);
                assigned |= advances;
            }
            return;
        }
        if (team == null) return;
        int now = level.getServer().getTickCount();
        var eligible = bots.stream()
                .filter(ally -> ally != sender && ally.raid == null && ally.isAlive() && ally.level() == level && ally.getTeam() == team
                        && ally.distanceToSqr(sender) <= ally.brain.sightRangeSquared())
                .sorted(java.util.Comparator.comparingDouble((TrainingBot ally) -> ally.distanceToSqr(position))
                        .thenComparingInt(TrainingBot::getId))
                .toList();
        boolean teamDm = sender.mode == TrainingBot.Mode.DEATHMATCH;
        for (int i = 0; i < eligible.size(); i++) {
            var ally = eligible.get(i);
            var duty = teamDm ? BotCoordination.duty(i, eligible.size()) : BotCoordination.Duty.ENTRY;
            ally.brain.receiveContact(contact, now, duty == BotCoordination.Duty.ENTRY,
                    duty == BotCoordination.Duty.FLANK, sender.position(), duty);
        }
    }

    private static TrainingBot botAttacker(net.minecraft.world.damagesource.DamageSource source) {
        if (source.getEntity() instanceof TrainingBot bot) return bot;
        if (source.getDirectEntity() instanceof TrainingBot bot) return bot;
        if (source.getDirectEntity() instanceof Projectile projectile && projectile.getOwner() instanceof TrainingBot bot) return bot;
        return null;
    }

    private void stop(ServerStoppingEvent event) {
        debug.close();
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
        endedLives.clear();
        fallback.clear();
        impact = null;
    }

    static boolean validTarget(TrainingBot bot, LivingEntity target, ServerLevel level) {
        if (bot.raid != null) return bot.raid.accepts(target);
        if (bot.getTags().contains(ExpeditionRun.BOT)) {
            return ExpeditionRun.inPhase(level.getServer()) && target instanceof ServerPlayer player && player.level() == level
                    && ExpeditionRun.participating(player) && bot.brain.withinExpeditionBounds(player.position());
        }
        if (target instanceof ServerPlayer player) return validTarget(player, level) && !bot.isAlliedTo(player);
        return target instanceof TrainingBot && !target.getTags().contains("cs2_editor_bot") && target.isAlive() && target != bot && target.level() == level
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

    private static boolean deathmatchPaused(MinecraftServer server) {
        return score(server, ScoreHolder.forNameOnly("#paused"), "cs2_counts") == 1;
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

    enum NoiseKind {
        SHOT, QUIET_SHOT, STEP, STEP_ACTION, EXPLOSION, VANILLA_EXPLOSION, DOOR, RELOAD, GRENADE_IMPACT;
        boolean footstep() { return this == STEP || this == STEP_ACTION; }
    }

}
