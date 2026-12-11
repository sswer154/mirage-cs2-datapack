package com.sandrone.cs2fairplay;

import com.sandrone.cs2fairplay.Deathmatch.Spawn;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.Supplier;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.ScoreHolder;
import net.minecraft.world.scores.criteria.ObjectiveCriteria;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.item.ItemTossEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingDropsEvent;
import net.neoforged.neoforge.event.entity.living.LivingExperienceDropEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

final class ChallengeMode {
    private static final int PHASE = 9;
    private static final int MAX_PLAYERS = 4;
    private static final int LAST_WAVE = 10;
    private static final int BREAK_TICKS = 15 * 20;
    private static final int INITIAL_CREDITS = 1200;
    private static final String SESSION_TAG = "Cs2ChallengeSession";
    private static final ResourceLocation MAP = ResourceLocation.fromNamespaceAndPath("cs2", "map");
    private static final ResourceLocation POINTS = ResourceLocation.fromNamespaceAndPath("cs2", "challenge_points");
    private static final ResourceLocation EQUIP = ResourceLocation.fromNamespaceAndPath("cs2", "challenge/equip");
    private static final ScoreHolder STATE = ScoreHolder.forNameOnly("#state");
    private static final ScoreHolder SHOP = ScoreHolder.forNameOnly("#shop");
    private static final Map<MinecraftServer, ChallengeMode> GAMES = new WeakHashMap<>();
    private static final DeferredRegister<AttachmentType<?>> ATTACHMENTS =
            DeferredRegister.create(NeoForgeRegistries.Keys.ATTACHMENT_TYPES, Cs2FairPlay.MOD_ID);
    private static final Supplier<AttachmentType<CompoundTag>> RETURN_STATE =
            ATTACHMENTS.register("challenge_return", () -> AttachmentType.builder(() -> new CompoundTag())
                    .serialize(CompoundTag.CODEC).copyOnDeath().build());

    private final Set<UUID> queue = new LinkedHashSet<>();
    private final Map<UUID, PlayerRun> players = new LinkedHashMap<>();
    private final Map<UUID, Zombie> enemies = new LinkedHashMap<>();
    private final Map<UUID, Set<UUID>> contributors = new LinkedHashMap<>();
    private final Set<UUID> chargeHits = new HashSet<>();
    private List<Spawn> playerPoints = List.of();
    private List<Spawn> enemyPoints = List.of();
    private UUID session;
    private static final ResourceLocation EXPEDITION_STATUS = ResourceLocation.fromNamespaceAndPath("cs2ai", "expedition_status");
    private boolean expedition;
    private int wave;
    private int nextWave;
    private int nextSpawn;
    private int enemyCount;
    private int spawned;
    private int teamSize;
    private Zombie boss;
    private Vec3 bossStrike;
    private int bossStrikeTick;
    private int bossReadyTick;
    private int bossVulnerableUntil;
    private Vec3 chargeDirection;
    private int chargeUntil;
    private boolean nextAttackCharges;

    static void register(IEventBus modBus) {
        ATTACHMENTS.register(modBus);
        var bus = NeoForge.EVENT_BUS;
        bus.addListener(ChallengeMode::registerCommands);
        bus.addListener(EventPriority.HIGHEST, ChallengeMode::protectArena);
        bus.addListener(EventPriority.LOWEST, ChallengeMode::death);
        bus.addListener(ChallengeMode::recordDamage);
        bus.addListener(ChallengeMode::drops);
        bus.addListener((LivingExperienceDropEvent event) -> {
            if (event.getEntity().getPersistentData().hasUUID(SESSION_TAG)) event.setDroppedExperience(0);
        });
        bus.addListener(ChallengeMode::onEntityJoin);
        bus.addListener(ChallengeMode::onToss);
        bus.addListener((PlayerEvent.PlayerRespawnEvent event) -> {
            if (event.getEntity() instanceof ServerPlayer player) game(player.getServer()).respawn(player);
        });
        bus.addListener((PlayerEvent.PlayerLoggedInEvent event) -> {
            if (event.getEntity() instanceof ServerPlayer player) {
                var game = game(player.getServer());
                var entry = game.players.get(player.getUUID());
                if (entry == null) restore(player);
                else if (player.isAlive() && !entry.alive) game.respawn(player);
            }
        });
        bus.addListener(ChallengeMode::tick);
        bus.addListener((ServerStoppingEvent event) -> {
            var game = GAMES.remove(event.getServer());
            if (game != null && game.session != null) game.end(event.getServer(), "挑战已停止。", false);
        });
    }

    private static ChallengeMode game(MinecraftServer server) {
        return GAMES.computeIfAbsent(server, ignored -> new ChallengeMode());
    }

    private static void registerCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("cs2challenge")
                .then(Commands.literal("join").executes(ctx -> {
                    var player = ctx.getSource().getPlayerOrException();
                    return game(ctx.getSource().getServer()).join(player);
                }))
                .then(Commands.literal("leave").executes(ctx -> {
                    var player = ctx.getSource().getPlayerOrException();
                    return game(ctx.getSource().getServer()).leave(player);
                }))
                .then(Commands.literal("shop").executes(ctx -> {
                    var player = ctx.getSource().getPlayerOrException();
                    var run = game(player.getServer());
                    if (!run.canShop(player)) return error(ctx.getSource(), "补给商店在波间休整时开放。");
                    runCommand(player, "cs2shop open cs2:challenge/main");
                    return 1;
                }))
                .then(Commands.literal("start").requires(src -> src.hasPermission(2))
                        .executes(ctx -> game(ctx.getSource().getServer()).start(ctx.getSource())))
                .then(Commands.literal("stop").requires(src -> src.hasPermission(2)).executes(ctx -> {
                    var run = game(ctx.getSource().getServer());
                    if (run.session == null) return error(ctx.getSource(), "没有进行中的挑战。");
                    run.end(ctx.getSource().getServer(), "挑战已停止。", false);
                    return 1;
                }))
                .then(Commands.literal("point").requires(src -> src.hasPermission(2))
                        .then(Commands.literal("player").executes(ctx -> point(ctx.getSource(), "player", false))
                                .then(Commands.literal("remove").executes(ctx -> point(ctx.getSource(), "player", true))))
                        .then(Commands.literal("enemy").executes(ctx -> point(ctx.getSource(), "enemy", false))
                                .then(Commands.literal("remove").executes(ctx -> point(ctx.getSource(), "enemy", true))))
                        .then(Commands.literal("list").executes(ctx -> listPoints(ctx.getSource()))))
                .then(Commands.literal("supply").requires(src -> src.hasPermission(2))
                        .then(Commands.literal("ammo").executes(ctx -> buySupply(ctx.getSource().getPlayerOrException(), false)))
                        .then(Commands.literal("armor").executes(ctx -> buySupply(ctx.getSource().getPlayerOrException(), true)))));
    }

    private int join(ServerPlayer player) {
        if (session != null || !idle(player.getServer())) {
            return error(player.createCommandSourceStack(), "请等当前对局结束后加入挑战。");
        }
        if (!player.isAlive() || player.isSpectator() || player.getTeam() != null || player.hasData(RETURN_STATE)) {
            return error(player.createCommandSourceStack(), "请先退出当前队伍或观战。");
        }
        if (!MatchInventory.recoverUnassigned(player)) return 0;
        if (!queue.contains(player.getUUID()) && queue.size() >= MAX_PLAYERS) {
            queue.removeIf(id -> player.getServer().getPlayerList().getPlayer(id) == null);
            if (queue.size() >= MAX_PLAYERS) return error(player.createCommandSourceStack(), "挑战队列已满。");
        }
        queue.add(player.getUUID());
        player.sendSystemMessage(Component.literal("已加入挑战队列 · " + queue.size() + "/4"));
        return 1;
    }

    private int leave(ServerPlayer player) {
        if (queue.remove(player.getUUID())) return 1;
        if (players.remove(player.getUUID()) == null) return 0;
        restore(player);
        return 1;
    }

    private int start(CommandSourceStack source) {
        var server = source.getServer();
        if (!LobbyModeGate.ready(source, "pve")) return 0;
        if (session != null || !idle(server)) return error(source, "请先结束当前对局。");
        if (server.getScoreboard().getObjective("cs2_state") == null || server.getFunctions().get(EQUIP).isEmpty()
                || server.getCommands().getDispatcher().findNode(List.of("cs2shop", "challenge")) == null) {
            return error(source, "请先加载支持挑战模式的数据包和商店模组。");
        }
        var starts = readPoints(server, "player");
        var waves = readPoints(server, "enemy");
        var map = server.getCommandStorage().get(MAP);
        boolean authored = map.getString("submode").equals("expedition");
        if (starts.isEmpty() || !authored && waves.isEmpty()) return error(source, "当前地图缺少玩家点或刷怪点。");
        var arena = starts.getFirst().level();
        if (starts.stream().anyMatch(p -> p.level() != arena) || waves.stream().anyMatch(p -> p.level() != arena)) {
            return error(source, "当前地图的挑战点位需要在同一个维度。");
        }
        var ready = queue.stream().map(server.getPlayerList()::getPlayer)
                .filter(player -> player != null && eligible(player) && LobbyModeGate.queued(player)).toList();
        if (ready.isEmpty()) return error(source, "没有在线玩家加入挑战队列。");
        if (authored) {
            var key = map.getString("active");
            if (!key.matches("[a-z0-9_-]{1,32}")) return error(source, "没有有效的探索地图。");
            try {
                int readyToPlay = server.getCommands().getDispatcher().execute("cs2expedition prepare " + key,
                        server.createCommandSourceStack().withSuppressedOutput());
                if (readyToPlay != 1) {
                    String reason = server.getCommandStorage().get(EXPEDITION_STATUS).getString("reason");
                    return error(source, reason.isBlank() ? "探索地图尚未准备就绪。" : "探索地图配置有误 · " + reason);
                }
            } catch (com.mojang.brigadier.exceptions.CommandSyntaxException missing) {
                return error(source, "请安装支持探索的 CS2 AI 服务端模组。");
            }
        }
        expedition = authored;
        playerPoints = starts;
        enemyPoints = waves;
        session = UUID.randomUUID();
        teamSize = ready.size();
        queue.clear();
        wave = 0;
        spawned = 0;
        enemyCount = 0;
        nextWave = expedition ? -1 : server.getTickCount() + BREAK_TICKS;
        setScore(server, STATE, "cs2_state", PHASE);
        LobbyModeGate.consume(source);
        setScore(server, SHOP, "cs2_pve", expedition ? 0 : 1);
        for (var player : ready) enter(player);
        announce(server, expedition ? "探索开始 · 调查地图并找到撤离区。" : "挑战开始 · 15 秒后进入第 1 波 · /cs2challenge shop");
        return 1;
    }

    private void enter(ServerPlayer player) {
        MatchInventory.save(player);
        CompoundTag previous = Spawn.capture(player);
        previous.putInt("mode", player.gameMode.getGameModeForPlayer().getId());
        previous.putFloat("health", player.getHealth());
        previous.putInt("food", player.getFoodData().getFoodLevel());
        player.setData(RETURN_STATE, previous);
        players.put(player.getUUID(), new PlayerRun(player.getScoreboardName()));
        setScore(player.getServer(), player, "cs2_pve", 1);
        setScore(player.getServer(), player, "cs2_pve_credit", INITIAL_CREDITS);
        player.getInventory().clearContent();
        runCommand(player, "function cs2:challenge/equip");
        activate(player);
    }

    private void respawn(ServerPlayer player) {
        var run = players.get(player.getUUID());
        if (run == null) {
            restore(player);
        } else if (run.alive || nextWave >= 0) {
            activate(player);
        } else {
            player.setGameMode(GameType.SPECTATOR);
            playerPoints.getFirst().teleport(player);
        }
    }

    private void activate(ServerPlayer player) {
        players.get(player.getUUID()).alive = true;
        player.setGameMode(GameType.ADVENTURE);
        player.setHealth(player.getMaxHealth());
        player.getFoodData().setFoodLevel(20);
        playerPoints.get(player.getRandom().nextInt(playerPoints.size())).teleport(player);
        runCommand(player, "scoreboard players enable @s cs2_shop");
    }

    private static boolean eligible(ServerPlayer player) {
        return player.isAlive() && !player.isSpectator() && player.getTeam() == null
                && !MatchInventory.hasSaved(player) && !player.hasData(RETURN_STATE);
    }

    private static void restore(ServerPlayer player) {
        if (!player.hasData(RETURN_STATE)) return;
        setScore(player.getServer(), player, "cs2_pve", 0);
        setScore(player.getServer(), player, "cs2_pve_credit", 0);
        if (!player.isAlive() || MatchInventory.restore(player) != 1) return;
        var previous = player.getData(RETURN_STATE);
        player.removeData(RETURN_STATE);
        player.setGameMode(GameType.byId(previous.getInt("mode")));
        player.setHealth(previous.getFloat("health"));
        player.getFoodData().setFoodLevel(previous.getInt("food"));
        var point = Spawn.read(player.getServer(), previous);
        if (point != null) point.teleport(player);
    }

    private static void tick(ServerTickEvent.Post event) {
        var server = event.getServer();
        var run = game(server);
        if (run.session == null) {
            if (score(server, STATE, "cs2_state") == PHASE) {
                setScore(server, STATE, "cs2_state", 0);
                setScore(server, SHOP, "cs2_pve", 0);
            }
            return;
        }
        run.tickSession(server);
    }

    private void tickSession(MinecraftServer server) {
        int now = server.getTickCount();
        var online = online(server);
        var alive = online.stream().filter(player -> players.get(player.getUUID()).alive && player.isAlive()).toList();
        if (online.isEmpty() || alive.isEmpty() && nextWave < 0) {
            end(server, "挑战失败 · 全队阵亡或离场。", true);
            return;
        }
        if (expedition) {
            String result = server.getCommandStorage().get(EXPEDITION_STATUS).getString("result");
            if ("success".equals(result)) end(server, "探索完成 · 全员成功撤离。", true);
            else if ("failed".equals(result)) end(server, "探索中止 · 小队未能生成，请检查地图点位。", false);
            return;
        }
        if (nextWave >= 0) {
            if (now >= nextWave) beginWave(server, online, now);
        } else {
            enemies.values().removeIf(enemy -> !enemy.isAlive() || enemy.isRemoved());
            contributors.keySet().retainAll(enemies.keySet());
            if (spawned < enemyCount && enemies.size() < simultaneousLimit(teamSize) && now >= nextSpawn) {
                nextSpawn = now + 12;
                if (!spawnEnemy(now)) {
                    end(server, "刷怪失败，挑战已停止。请检查刷怪点。", false);
                    return;
                }
                spawned++;
            }
            if (now % 10 == 0) {
                for (var enemy : enemies.values()) {
                    if (enemy == boss && (bossStrike != null || chargeUntil != 0)) continue;
                    var target = alive.stream().filter(player -> player.level() == enemy.level())
                            .min(java.util.Comparator.comparingDouble(enemy::distanceToSqr)).orElse(null);
                    enemy.setTarget(target);
                }
            }
            tickBoss(now);
            if (spawned == enemyCount && enemies.isEmpty()) {
                if (wave == LAST_WAVE) end(server, "挑战通关 · 已击败最终首领。", true);
                else rest(server, online, now);
                return;
            }
        }
        if (now % 20 == 0) {
            String status = nextWave >= 0 ? "休整 " + Math.max(0, (nextWave - now + 19) / 20) + " 秒"
                    : "剩余敌人 " + (enemyCount - spawned + enemies.size());
            for (var player : online) player.displayClientMessage(Component.literal(
                    "挑战 · 第 " + Math.max(1, wave) + "/" + LAST_WAVE + " 波 · " + status), true);
        }
    }

    private void beginWave(MinecraftServer server, List<ServerPlayer> online, int now) {
        wave++;
        enemyCount = enemiesFor(wave, teamSize);
        spawned = 0;
        nextSpawn = now;
        nextWave = -1;
        setScore(server, SHOP, "cs2_pve", 0);
        for (var player : online) {
            player.closeContainer();
            if (player.isAlive() && !players.get(player.getUUID()).alive) activate(player);
        }
        announce(server, "第 " + wave + " 波开始。");
    }

    private void rest(MinecraftServer server, List<ServerPlayer> online, int now) {
        nextWave = now + BREAK_TICKS;
        setScore(server, SHOP, "cs2_pve", 1);
        int reward = 450 + wave * 70;
        for (var entry : players.values()) {
            var holder = ScoreHolder.forNameOnly(entry.name);
            setScore(server, holder, "cs2_pve_credit", score(server, holder, "cs2_pve_credit") + reward);
        }
        for (var player : online) {
            if (player.isAlive() && !players.get(player.getUUID()).alive) activate(player);
        }
        announce(server, "第 " + wave + " 波已清除 · 全员 +" + reward + " 补给积分 · /cs2challenge shop");
    }

    private boolean spawnEnemy(int now) {
        var point = enemyPoints.get((spawned + wave - 1) % enemyPoints.size());
        boolean champion = spawned == 0 && (wave == 5 || wave == LAST_WAVE);
        boolean heavy = !champion && wave >= 3 && spawned % 5 == 2;
        boolean quick = !champion && !heavy && wave >= 2 && spawned % 4 == 1;
        Zombie spawn = champion || heavy ? EntityType.HUSK.create(point.level()) : EntityType.ZOMBIE.create(point.level());
        if (spawn == null) return false;
        double hp = champion ? (wave == LAST_WAVE ? 140 + 45 * teamSize : 42 + 12 * teamSize)
                : heavy ? 34 + wave : quick ? 14 + wave : 18 + wave;
        spawn.moveTo(point.position().x, point.position().y, point.position().z, point.yaw(), point.pitch());
        spawn.getAttribute(Attributes.MAX_HEALTH).setBaseValue(hp);
        spawn.getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(champion ? 7 : heavy ? 5 : 3);
        spawn.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(quick ? 0.33 : heavy ? 0.19 : 0.24);
        spawn.setHealth((float) hp);
        spawn.setPersistenceRequired();
        spawn.getPersistentData().putUUID(SESSION_TAG, session);
        spawn.setItemSlot(EquipmentSlot.HEAD, new ItemStack(heavy ? Items.IRON_HELMET : Items.CHAINMAIL_HELMET));
        if (heavy) spawn.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
        if (champion) {
            spawn.setCustomName(Component.literal(wave == LAST_WAVE ? "封锁区守卫" : "精英重装感染体"));
            spawn.setCustomNameVisible(true);
        }
        if (!point.level().addFreshEntity(spawn)) return false;
        enemies.put(spawn.getUUID(), spawn);
        if (champion && wave == LAST_WAVE) {
            boss = spawn;
            bossReadyTick = now + 80;
        }
        return true;
    }

    private void tickBoss(int now) {
        if (boss == null || !boss.isAlive()) {
            bossStrike = null;
            chargeUntil = 0;
            return;
        }
        var level = (net.minecraft.server.level.ServerLevel) boss.level();
        if (chargeUntil != 0) {
            if (now >= chargeUntil || boss.horizontalCollision) {
                boss.setDeltaMovement(0, boss.getDeltaMovement().y, 0);
                finishBossAttack(now);
            } else {
                boss.setDeltaMovement(chargeDirection.x * 0.65, boss.getDeltaMovement().y, chargeDirection.z * 0.65);
                for (var player : online(level.getServer())) {
                    if (player.isAlive() && !player.isSpectator() && player.level() == level
                            && player.distanceToSqr(boss) < 4 && chargeHits.add(player.getUUID())) {
                        player.hurt(level.damageSources().mobAttack(boss), 8);
                    }
                }
            }
            return;
        }
        if (bossStrike == null && now >= bossReadyTick) {
            bossStrike = boss.position();
            bossStrikeTick = now + 25;
            var target = boss.getTarget();
            if (nextAttackCharges && target != null) {
                Vec3 delta = target.position().subtract(bossStrike);
                if (delta.horizontalDistanceSqr() >= 1) chargeDirection = new Vec3(delta.x, 0, delta.z).normalize();
            }
            nextAttackCharges = !nextAttackCharges;
            boss.getNavigation().stop();
            boss.setTarget(null);
            announce(level.getServer(), chargeDirection == null ? "首领正在蓄力，离开地面预警区域。"
                    : "首领准备冲锋，避开火线。");
        }
        if (bossStrike == null) return;
        if (now < bossStrikeTick) {
            if (now % 5 == 0) {
                for (int i = 0; i < 16; i++) {
                    double angle = i * Math.PI / 8;
                    Vec3 marker = chargeDirection == null
                            ? bossStrike.add(4 * Math.cos(angle), 0.2, 4 * Math.sin(angle))
                            : bossStrike.add(chargeDirection.scale(i * 0.46)).add(0, 0.2, 0);
                    level.sendParticles(ParticleTypes.FLAME, marker.x, marker.y, marker.z, 1, 0, 0, 0, 0);
                }
            }
            return;
        }
        if (chargeDirection != null) {
            bossStrike = null;
            chargeHits.clear();
            chargeUntil = now + 11;
            return;
        }
        for (var player : online(level.getServer())) {
            if (player.isAlive() && !player.isSpectator() && player.level() == level
                    && player.position().distanceToSqr(bossStrike) < 16) {
                player.hurt(level.damageSources().mobAttack(boss), 8);
            }
        }
        finishBossAttack(now);
    }

    private void finishBossAttack(int now) {
        bossStrike = null;
        chargeDirection = null;
        chargeUntil = 0;
        chargeHits.clear();
        bossReadyTick = now + 110;
        bossVulnerableUntil = now + 40;
    }

    private static void recordDamage(LivingDamageEvent.Post event) {
        var target = event.getEntity();
        if (!(event.getSource().getEntity() instanceof ServerPlayer player) || event.getNewDamage() <= 0
                || target.getServer() == null) return;
        var run = game(target.getServer());
        var entry = run.players.get(player.getUUID());
        if (entry == null || !run.enemies.containsKey(target.getUUID())) return;
        run.contributors.computeIfAbsent(target.getUUID(), ignored -> new HashSet<>()).add(player.getUUID());
        if (target == run.boss) entry.bossDamage += event.getNewDamage();
    }

    static WeaponStats weaponStats(ServerPlayer player) {
        var entry = game(player.getServer()).players.get(player.getUUID());
        return entry != null && entry.alive ? entry.weapons : null;
    }

    private static void death(LivingDeathEvent event) {
        var entity = event.getEntity();
        var server = entity.getServer();
        if (server == null) return;
        var mode = game(server);
        if (entity instanceof ServerPlayer player) {
            var entry = mode.players.get(player.getUUID());
            if (entry != null && entry.alive) {
                entry.deaths++;
                entry.alive = false;
            }
        } else if (mode.enemies.containsKey(entity.getUUID())
                && event.getSource().getEntity() instanceof ServerPlayer killer) {
            var entry = mode.players.get(killer.getUUID());
            if (entry != null) {
                entry.kills++;
                entry.weapons.kill(event.getSource(), null);
            }
            var players = mode.contributors.remove(entity.getUUID());
            if (entry != null && players != null) {
                for (var id : players) {
                    var assists = mode.players.get(id);
                    if (assists != null && assists != entry) assists.assists++;
                }
            }
        }
    }

    private static void drops(LivingDropsEvent event) {
        if (event.getEntity().getPersistentData().hasUUID(SESSION_TAG)) event.setCanceled(true);
    }

    private static void onEntityJoin(EntityJoinLevelEvent event) {
        if (!event.getEntity().getPersistentData().hasUUID(SESSION_TAG)
                || !(event.getLevel() instanceof net.minecraft.server.level.ServerLevel level)) return;
        UUID owner = event.getEntity().getPersistentData().getUUID(SESSION_TAG);
        if (!owner.equals(game(level.getServer()).session)) event.setCanceled(true);
    }

    private static void onToss(ItemTossEvent event) {
        if (event.getPlayer() instanceof ServerPlayer player && player.hasData(RETURN_STATE)) {
            event.setCanceled(true);
            player.getInventory().add(event.getEntity().getItem());
        }
    }

    private static void protectArena(LivingIncomingDamageEvent event) {
        Entity victim = event.getEntity();
        var server = victim.getServer();
        if (server == null) return;
        var mode = game(server);
        if (mode.session == null) return;
        Entity attacker = event.getSource().getEntity();
        boolean enemyVictim = mode.enemies.containsKey(victim.getUUID());
        boolean teamVictim = mode.players.containsKey(victim.getUUID());
        boolean playerAttacker = attacker instanceof ServerPlayer;
        boolean teamAttacker = playerAttacker && mode.players.containsKey(attacker.getUUID());
        boolean enemyAttacker = attacker != null && mode.enemies.containsKey(attacker.getUUID());
        if (enemyVictim && playerAttacker && !teamAttacker
                || teamVictim && playerAttacker && attacker != victim
                || victim instanceof ServerPlayer && !teamVictim && (teamAttacker || enemyAttacker)
                || teamVictim && mode.nextWave >= 0) {
            event.setCanceled(true);
        } else if (victim == mode.boss && teamAttacker && server.getTickCount() < mode.bossVulnerableUntil) {
            event.setAmount(event.getAmount() * 1.35f);
        }
    }

    private static int buySupply(ServerPlayer player, boolean armor) {
        if (!game(player.getServer()).canShop(player)) return 0;
        int cost = armor ? 280 : 100;
        int balance = score(player.getServer(), player, "cs2_pve_credit");
        if (balance < cost) return error(player.createCommandSourceStack(), "挑战积分不足。");
        if (armor) {
            runCommand(player, "function cs2:challenge/armor");
        } else if (!giveAmmo(player)) {
            return error(player.createCommandSourceStack(), "无法补给，请确认背包里有可用的 TaCZ 枪械和空位。");
        }
        setScore(player.getServer(), player, "cs2_pve_credit", balance - cost);
        player.sendSystemMessage(Component.literal("补给完成 · 剩余 " + (balance - cost) + " 积分"));
        return 1;
    }

    private static boolean giveAmmo(ServerPlayer player) {
        var keys = new LinkedHashSet<ResourceLocation>();
        var inventory = player.getInventory();
        var ammoItem = BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath("tacz", "ammo"));
        var gunItem = ResourceLocation.fromNamespaceAndPath("tacz", "modern_kinetic_gun");
        if (ammoItem == Items.AIR) return false;
        try {
            var api = Class.forName("com.tacz.guns.api.TimelessAPI");
            var gunIndex = api.getMethod("getCommonGunIndex", ResourceLocation.class);
            for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
                var item = inventory.getItem(slot);
                if (!gunItem.equals(BuiltInRegistries.ITEM.getKey(item.getItem()))) continue;
                var data = item.get(DataComponents.CUSTOM_DATA);
                var id = data == null ? null : ResourceLocation.tryParse(data.copyTag().getString("GunId"));
                if (id == null) continue;
                var index = (java.util.Optional<?>) gunIndex.invoke(null, id);
                if (index.isEmpty()) continue;
                var gunData = index.get().getClass().getMethod("getGunData").invoke(index.get());
                var ammoId = (ResourceLocation) gunData.getClass().getMethod("getAmmoId").invoke(gunData);
                if (ammoId != null) keys.add(ammoId);
            }
        } catch (ReflectiveOperationException | LinkageError ex) {
            Cs2FairPlay.LOGGER.warn("Cannot read TaCZ ammunition for challenge mode", ex);
            return false;
        }
        int spaces = 0;
        for (int slot = 0; slot < net.minecraft.world.entity.player.Inventory.INVENTORY_SIZE; slot++) {
            if (inventory.getItem(slot).isEmpty()) spaces++;
        }
        if (keys.isEmpty() || spaces < keys.size()) return false;
        for (var ammoId : keys) {
            var stack = new ItemStack(ammoItem, 45);
            CustomData.update(DataComponents.CUSTOM_DATA, stack, data -> data.putString("AmmoId", ammoId.toString()));
            inventory.add(stack);
        }
        return true;
    }

    private boolean canShop(ServerPlayer player) {
        return nextWave >= 0 && session != null && players.containsKey(player.getUUID())
                && player.isAlive() && !player.isSpectator();
    }

    private void end(MinecraftServer server, String reason, boolean settled) {
        announce(server, reason);
        if (settled) recordResults(server);
        for (var player : online(server)) {
            var entry = players.get(player.getUUID());
            player.sendSystemMessage(Component.literal("本场击杀 " + entry.kills + " · 助攻 " + entry.assists
                    + " · 首领伤害 " + Math.round(entry.bossDamage)));
            restore(player);
        }
        for (var mob : enemies.values()) mob.discard();
        enemies.clear();
        contributors.clear();
        chargeHits.clear();
        players.clear();
        playerPoints = List.of();
        enemyPoints = List.of();
        session = null;
        expedition = false;
        boss = null;
        bossStrike = null;
        chargeDirection = null;
        chargeUntil = 0;
        nextAttackCharges = false;
        bossVulnerableUntil = 0;
        nextWave = -1;
        setScore(server, STATE, "cs2_state", 0);
        setScore(server, SHOP, "cs2_pve", 0);
    }

    private void recordResults(MinecraftServer server) {
        int best = players.values().stream().mapToInt(entry -> entry.kills).max().orElse(0);
        players.forEach((id, entry) -> MatchStats.recordResult(server, "challenge", id, entry.kills, entry.deaths,
                best > 0 && entry.kills == best, entry.weapons));
    }

    private List<ServerPlayer> online(MinecraftServer server) {
        return server.getPlayerList().getPlayers().stream().filter(player -> players.containsKey(player.getUUID())).toList();
    }

    private void announce(MinecraftServer server, String message) {
        for (var player : online(server)) player.sendSystemMessage(Component.literal(message));
    }

    private static int enemiesFor(int wave, int players) {
        return 4 + 2 * wave + 3 * (players - 1);
    }

    private static int simultaneousLimit(int players) {
        return 5 + 3 * players;
    }

    private static int point(CommandSourceStack source, String kind, boolean remove)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        var server = source.getServer();
        if (!idle(server)) return error(source, "请先结束当前对局。");
        String map = mapName(server);
        if (map.isEmpty()) return error(source, "请先切换到命名地图。");
        var player = source.getPlayerOrException();
        var storage = server.getCommandStorage().get(POINTS).copy();
        var points = storage.getList(map + "/" + kind, Tag.TAG_COMPOUND);
        if (remove) {
            int closest = -1;
            double distance = 4;
            for (int i = 0; i < points.size(); i++) {
                var point = Spawn.read(server, points.getCompound(i));
                if (point == null || point.level() != player.level()) continue;
                double current = point.position().distanceToSqr(player.position());
                if (current <= distance) {
                    closest = i;
                    distance = current;
                }
            }
            if (closest == -1) return error(source, "两格内没有这类挑战点位。");
            points.remove(closest);
        } else {
            points.add(Spawn.capture(player));
        }
        storage.put(map + "/" + kind, points);
        server.getCommandStorage().set(POINTS, storage);
        source.sendSuccess(() -> Component.literal(remove ? "已移除挑战点位。" : "已记录挑战点位。"), false);
        return 1;
    }

    private static int listPoints(CommandSourceStack source) {
        var server = source.getServer();
        var starts = readPoints(server, "player");
        var waves = readPoints(server, "enemy");
        source.sendSuccess(() -> Component.literal(mapName(server) + " · 玩家点 " + starts.size()
                + " · 敌人点 " + waves.size()), false);
        return starts.size() + waves.size();
    }

    private static List<Spawn> readPoints(MinecraftServer server, String kind) {
        var result = new ArrayList<Spawn>();
        ListTag points = server.getCommandStorage().get(POINTS).getList(mapName(server) + "/" + kind, Tag.TAG_COMPOUND);
        for (int i = 0; i < points.size(); i++) {
            var point = Spawn.read(server, points.getCompound(i));
            if (point != null) result.add(point);
        }
        return result;
    }

    private static String mapName(MinecraftServer server) {
        return server.getCommandStorage().get(MAP).getString("active");
    }

    private static boolean idle(MinecraftServer server) {
        int state = score(server, STATE, "cs2_state");
        return state == 0 || state == 7;
    }

    private static int score(MinecraftServer server, ScoreHolder holder, String name) {
        var board = server.getScoreboard();
        var objective = board.getObjective(name);
        var value = objective == null ? null : board.getPlayerScoreInfo(holder, objective);
        return value == null ? 0 : value.value();
    }

    private static void setScore(MinecraftServer server, ScoreHolder holder, String name, int value) {
        var board = server.getScoreboard();
        var objective = board.getObjective(name);
        if (objective == null) objective = board.addObjective(name, ObjectiveCriteria.DUMMY,
                Component.literal(name), ObjectiveCriteria.RenderType.INTEGER, false, null);
        board.getOrCreatePlayerScore(holder, objective).set(value);
    }

    private static void runCommand(ServerPlayer player, String command) {
        player.getServer().getCommands().performPrefixedCommand(
                player.createCommandSourceStack().withPermission(2).withSuppressedOutput(), command);
    }

    private static int error(CommandSourceStack source, String message) {
        source.sendFailure(Component.literal(message));
        return 0;
    }

    private static final class PlayerRun {
        final WeaponStats weapons = new WeaponStats();
        final String name;
        boolean alive = true;
        int kills;
        int deaths;
        int assists;
        float bossDamage;

        PlayerRun(String name) {
            this.name = name;
        }
    }
}
