package com.sandrone.cs2fairplay;

import com.sandrone.cs2fairplay.ChallengeBoard.Edition;
import com.sandrone.cs2fairplay.ChallengeBoard.Result;
import com.sandrone.cs2fairplay.Deathmatch.Spawn;
import com.sandrone.cs2fairplay.GateRules.Kind;
import com.sandrone.cs2fairplay.GateRules.Trigger;
import com.sandrone.cs2fairplay.ChallengePerks.Perk;
import com.sandrone.cs2fairplay.ChallengeServices.Service;
import com.mojang.brigadier.arguments.IntegerArgumentType;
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
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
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
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.ScoreHolder;
import net.minecraft.world.scores.criteria.ObjectiveCriteria;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.EffectCure;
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
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

final class ChallengeMode {
    private static final int PHASE = 9;
    private static final int MAX_PLAYERS = 4;
    private ChallengeRules rules;
    private ChallengeGates gates;
    private static final String SESSION_TAG = "Cs2ChallengeSession";
    private static final ResourceLocation MAP = ResourceLocation.fromNamespaceAndPath("cs2", "map");
    private static final ResourceLocation LOBBY = ResourceLocation.fromNamespaceAndPath("cs2", "lobby");
    private static final ResourceLocation POINTS = ResourceLocation.fromNamespaceAndPath("cs2", "challenge_points");
    private static final ResourceLocation EQUIP = ResourceLocation.fromNamespaceAndPath("cs2", "challenge/equip");
    private static final ScoreHolder STATE = ScoreHolder.forNameOnly("#state");
    private static final ScoreHolder SHOP = ScoreHolder.forNameOnly("#shop");
    private static final ScoreHolder SHOP_SESSION = ScoreHolder.forNameOnly("#shop_session");
    private static final ScoreHolder SHOP_WAVE = ScoreHolder.forNameOnly("#shop_wave");
    private static final ScoreHolder SHOP_END = ScoreHolder.forNameOnly("#shop_end");
    private static final Map<MinecraftServer, ChallengeMode> GAMES = new WeakHashMap<>();
    private static final DeferredRegister<AttachmentType<?>> ATTACHMENTS =
            DeferredRegister.create(NeoForgeRegistries.Keys.ATTACHMENT_TYPES, Cs2FairPlay.MOD_ID);
    private static final Supplier<AttachmentType<CompoundTag>> RETURN_STATE =
            ATTACHMENTS.register("challenge_return", () -> AttachmentType.builder(() -> new CompoundTag())
                    .serialize(CompoundTag.CODEC).copyOnDeath().build());

    private final Set<UUID> queue = new LinkedHashSet<>();
    private final Map<UUID, PlayerRun> players = new LinkedHashMap<>();
    private final ReconnectWindow reconnect = new ReconnectWindow();
    private final ChallengePause pause = new ChallengePause();
    private final Map<UUID, Zombie> enemies = new LinkedHashMap<>();
    private final Map<UUID, ChallengeRecovery> recovery = new LinkedHashMap<>();
    private final Map<UUID, Set<UUID>> contributors = new LinkedHashMap<>();
    private final Set<UUID> chargeHits = new HashSet<>();
    private List<Spawn> playerPoints = List.of();
    private List<Spawn> enemyPoints = List.of();
    private UUID session;
    private String sessionMapId = "";
    private int shopSession;
    private final ChallengeReady ready = new ChallengeReady();
    private final ChallengeHud hud = new ChallengeHud();
    private static final ResourceLocation EXPEDITION_STATUS = ResourceLocation.fromNamespaceAndPath("cs2ai", "expedition_status");
    private boolean expedition;
    private enum Mode { SURVIVAL, CAMPAIGN, ENDLESS, WEEKLY }
    private final ChallengeBoard board = new ChallengeBoard();
    private WaveReward waveReward;
    private boolean ranked;
    private int completed, weeklyModifier;
    private long weeklySeed;
    private Mode mode;
    private ChallengeDifficulty difficulty = ChallengeDifficulty.NORMAL;
    private boolean relayCompleted, relaySpawning;
    private int relayNextSpawn, relaySpawnSeq;
    private int evacNextSpawn, evacSpawnSeq;
    private final List<ChallengeSporeZone> sporeZones = new ArrayList<>();
    private final Map<UUID, Integer> cloakedUntil = new LinkedHashMap<>();

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> boards() {
        var builder = Commands.literal("top");
        for (Mode type : Mode.values()) {
            String name = type.name().toLowerCase(java.util.Locale.ROOT);
            var mode = Commands.literal(name);
            for (boolean team : List.of(false, true)) {
                var defaultDiff = type == Mode.WEEKLY ? ChallengeDifficulty.HARD : ChallengeDifficulty.NORMAL;
                var scope = Commands.literal(team ? "team" : "solo").executes(c -> ChallengeBoard.show(c.getSource(),
                        mapName(c.getSource().getServer()), name, defaultDiff, team, Edition.CURRENT));
                if (type != Mode.WEEKLY) {
                    for (var diff : ChallengeDifficulty.values()) {
                        scope.then(Commands.literal(diff.id()).executes(c -> ChallengeBoard.show(c.getSource(),
                                mapName(c.getSource().getServer()), name, diff, team, Edition.CURRENT)));
                    }
                }
                scope.then(Commands.literal("previous").executes(c -> ChallengeBoard.show(
                        c.getSource(), mapName(c.getSource().getServer()), name, defaultDiff, team, Edition.PREVIOUS)));
                if (type == Mode.ENDLESS) scope.then(Commands.literal("legacy").executes(c -> ChallengeBoard.show(
                        c.getSource(), mapName(c.getSource().getServer()), name, defaultDiff, team, Edition.LEGACY)));
                mode.then(scope);
            }
            builder.then(mode);
        }
        return builder;
    }

    private final Map<Integer,List<Spawn>> stages = new LinkedHashMap<>(), hordes = new LinkedHashMap<>();
    private final Map<Integer,List<Spawn>> relays = new LinkedHashMap<>();
    private List<Spawn> exits = List.of();
    // A reconnect creates a different ServerPlayer. Objective contact must follow the same UUID.
    private final CampaignProgress<Spawn, UUID> campaign = new CampaignProgress<>((point, id) -> {
        var player = point.level().getServer().getPlayerList().getPlayer(id);
        return player != null && point.level() == player.level()
                ? point.position().distanceToSqr(player.position()) : Double.POSITIVE_INFINITY;
    });

    // Optional goal: hold or defend any marked terminal after the wave's main roster is cleared.
    private boolean synchronizedRelay(MinecraftServer server, List<ServerPlayer> alive, int now) {
        var points = relays.get(wave);
        if (points == null || relayCompleted) return true;
        var ids = alive.stream().map(ServerPlayer::getUUID).toList();
        if (!difficulty.relayPersistsOnLeave()) {
            var progress = campaign.relay(now, points, ids);
            if (progress.ticks() >= CampaignProgress.RELAY_TICKS) {
                relayCompleted = true;
                return true;
            }
            if (now % 10 == 0 && progress.point() != null) {
                var v = progress.point().position();
                progress.point().level().sendParticles(ParticleTypes.END_ROD, v.x, v.y+1, v.z, 8, 0.3, 0.7, 0.3, 0);
                announceHud(alive, "同步终端 " + net.minecraft.core.BlockPos.containing(v).toShortString()
                        + " · 在 2.5 格内停留 3 秒 · " + progress.ticks() * 100 / CampaignProgress.RELAY_TICKS + "%");
            }
            return false;
        }
        int requiredTicks = difficulty.relayTicks();
        var progress = campaign.relayPersistent(now, points, ids);
        if (!progress.active()) {
            if (now % 10 == 0 && progress.point() != null) {
                var v = progress.point().position();
                progress.point().level().sendParticles(ParticleTypes.END_ROD, v.x, v.y + 1, v.z, 8, 0.3, 0.7, 0.3, 0);
                announceHud(alive, "同步终端 " + net.minecraft.core.BlockPos.containing(v).toShortString()
                        + " · 靠近 2.5 格启动（防守 " + (requiredTicks / 20) + " 秒，离开不中断）");
            }
            return false;
        }
        if (progress.justStarted()) {
            relaySpawning = true;
            relaySpawnSeq = 0;
            relayNextSpawn = now + Math.min(20, difficulty.relaySpawnIntervalTicks());
            announce(server, "§c同步终端已启动 · 正在同步（" + (requiredTicks / 20)
                    + " 秒，离开不中断计时），准备迎击增援！");
        }
        if (progress.ticks() >= requiredTicks) {
            relaySpawning = false;
            relayCompleted = true;
            if (!unlock(server, Kind.RELAY, wave)) return false;
            announce(server, "§a同步终端已完成 · 增援停止" + (enemies.isEmpty() ? "" : "，请清除场上残余敌人后进入休整"));
            return true;
        }
        if (!worldFrozen && relaySpawning && difficulty.relaySpawnIntervalTicks() > 0
                && now >= relayNextSpawn && enemies.size() < rules.limit(teamSize, wave, difficulty)) {
            relayNextSpawn = now + difficulty.relaySpawnIntervalTicks();
            String kind = difficulty.relayReinforcementKind(relaySpawnSeq++);
            if (!rules.enemies().containsKey(kind)) kind = "normal";
            spawnMob(now, pickEnemySpawn(alive), kind, true);
        }
        if (now % 10 == 0 && progress.point() != null) {
            var v = progress.point().position();
            progress.point().level().sendParticles(ParticleTypes.END_ROD, v.x, v.y + 1, v.z, 10, 0.35, 0.8, 0.35, 0.01);
            if (online(server).stream().noneMatch(p -> players.get(p.getUUID()).coop.down())) {
                int leftSec = (requiredTicks - progress.ticks() + 19) / 20;
                announceHud(alive, "§e同步终端防守 · 剩余 " + leftSec + " 秒（离开不中断）· 场上敌人 " + enemies.size());
            }
        }
        return false;
    }

    private int evacuation;
    private int bossPhase, lockUntil;
    private final net.minecraft.server.level.ServerBossEvent bar = new net.minecraft.server.level.ServerBossEvent(
            Component.literal("封锁区守卫"), net.minecraft.world.BossEvent.BossBarColor.RED,
            net.minecraft.world.BossEvent.BossBarOverlay.PROGRESS);
    private static final ResourceLocation EVENT_SPEED = ResourceLocation.fromNamespaceAndPath("cs2", "challenge_event_speed");
    private static final int BOUNTY_EACH = 20, BOUNTY_CAP = 600;
    private String positiveEvent = "", negativeEvent = "";
    private boolean mistUsed, worldFrozen;
    private int pendingSpecial, originalSpores;
    private List<Spawn> supplyPoints = List.of();
    private final Map<UUID, SupplyProgress> supplyTicks = new LinkedHashMap<>();

    private boolean loadStages(MinecraftServer server, List<Spawn> starts, Mode requested) {
        stages.clear();
        hordes.clear();
        relays.clear();
        // Resupply is a map service. Reading relay positions here must not activate campaign objectives in other modes.
        var supplies = new LinkedHashSet<Spawn>();
        for (int n = 1; n <= rules.totalWaves(difficulty); n++) {
            for (var point : readPoints(server, "relay" + n)) {
                if (point.level() == starts.getFirst().level()) supplies.add(point);
            }
        }
        supplyPoints = supplies.isEmpty() ? List.copyOf(starts) : List.copyOf(supplies);
        exits = readPoints(server, "exit");
        if (requested != Mode.CAMPAIGN) return true;
        if (exits.isEmpty() || exits.stream().anyMatch(p -> p.level() != starts.getFirst().level())) return false;
        for (int n = 1; n <= rules.totalWaves(difficulty); n++) {
            var relay = readPoints(server, "relay" + n);
            if (relay.stream().anyMatch(p -> p.level() != starts.getFirst().level())) return false;
            if (!relay.isEmpty()) relays.put(n, relay);
            var stage = readPoints(server, "stage" + n);
            var horde = readPoints(server, "horde" + n);
            // Wave 1 allows horde1 alone without forcing a stage1 teleport.
            if (n == 1) {
                if (stage.stream().anyMatch(p -> p.level() != starts.getFirst().level())
                        || horde.stream().anyMatch(p -> p.level() != starts.getFirst().level())) return false;
                if (!stage.isEmpty()) stages.put(1, stage);
                if (!horde.isEmpty()) hordes.put(1, horde);
                continue;
            }
            if (stage.isEmpty() != horde.isEmpty()) return false;
            if (stage.isEmpty()) continue;
            if (java.util.stream.Stream.concat(stage.stream(), horde.stream())
                    .anyMatch(p -> p.level() != starts.getFirst().level())) return false;
            stages.put(n, stage);
            hordes.put(n, horde);
        }
        return true;
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> stagePoint(String name) {
        return Commands.literal(name).then(Commands.argument("wave", IntegerArgumentType.integer(1,100))
                .executes(c -> point(c.getSource(), name + IntegerArgumentType.getInteger(c,"wave"), false))
                .then(Commands.literal("remove").executes(c ->
                        point(c.getSource(), name + IntegerArgumentType.getInteger(c,"wave"), true))));
    }

    private void evacuate(MinecraftServer server, List<ServerPlayer> alive, int now) {
        if (now >= evacuation) {
            end(server, "战役失败 · 撤离超时", Result.DEFEAT);
            return;
        }
        long survivors = players.values().stream().filter(row -> row.alive).count();
        var progress = campaign.evacuate(now, exits, alive.stream().map(ServerPlayer::getUUID).toList(), survivors);
        if (progress.ticks() >= CampaignProgress.EXIT_TICKS) {
            end(server, "战役通关 · 成功撤离", Result.VICTORY);
            return;
        }
        if (now % 10 == 0) {
            for (var exit : exits) {
                Vec3 v = exit.position();
                exit.level().sendParticles(ParticleTypes.HAPPY_VILLAGER, v.x, v.y + 1, v.z, 16, 1, 1, 1, 0);
            }
            int secondsLeft = (evacuation - now + 19) / 20;
            for (var p : alive) {
                Spawn nearest = progress.point() != null ? progress.point() : exits.stream()
                        .filter(e -> e.level() == p.level())
                        .min(java.util.Comparator.comparingDouble(e -> e.position().distanceToSqr(p.position())))
                        .orElse(exits.getFirst());
                Vec3 v = nearest.position();
                p.displayClientMessage(Component.literal("撤离 " + secondsLeft + " 秒 · "
                        + net.minecraft.core.BlockPos.containing(v).toShortString()
                        + " (" + Math.round(p.position().distanceTo(v)) + " 格) · 集合 " + progress.ticks() / 20 + "/5 秒"), true);
            }
        }
    }

    private static void announceHud(List<ServerPlayer> players, String text) {
        for (var p : players) p.displayClientMessage(Component.literal(text), true);
    }

    private void rollEvent(MinecraftServer server, List<ServerPlayer> online) {
        var roll = difficulty.rollEvents(random, wave, !mistUsed);
        positiveEvent = roll.positive();
        negativeEvent = roll.negative();
        if ("迷雾".equals(negativeEvent)) mistUsed = true;
        if (!positiveEvent.isEmpty() || !negativeEvent.isEmpty()) {
            String pos = positiveEvent.isEmpty() ? "无" : eventLabel();
            String neg = negativeEvent.isEmpty() ? "无" : negativeEvent;
            String note = switch (negativeEvent) {
                case "皮肤硬化" -> " §7（普通怪抗性+1，特感抗性+1级）";
                case "感染爆发" -> " §7（本波敌人数量+25%）";
                case "急行潮" -> " §7（感染体移速+10%，最大生命-20%）";
                case "血怒" -> " §7（感染体伤害+12%）";
                case "疲劳" -> " §7（全队移速-8%）";
                case "特感渗透" -> " §7（额外 " + (1 + teamSize) + " 个特感）";
                case "迷雾" -> " §7（普通敌6格外隐身，本局不重复）";
                default -> "";
            };
            announce(server, "§6本波事件 · 增益：" + pos + " §7| §6减益：" + neg + note);
        }
        if ("感染爆发".equals(negativeEvent)) enemyCount += Math.max(1, enemyCount / 4);
        if ("特感渗透".equals(negativeEvent)) {
            pendingSpecial = 1 + teamSize;
            enemyCount += pendingSpecial;
        }
        if ("护盾充能".equals(positiveEvent)) {
            for (var p : online) {
                var row = players.get(p.getUUID());
                if (row != null) row.coop.grantShield(6);
            }
        }
        for (var p : online) refreshEventState(p);
    }

    private String eventLabel() {
        return ChallengeDifficulty.WORLD.equals(positiveEvent) ? "【The World！】" : positiveEvent;
    }

    private double enemyAttack(double base) {
        return "血怒".equals(negativeEvent) ? base * 1.12 : base;
    }

    private static EffectCure medicCure() {
        return EffectCure.get("cs2fairplay:challenge_medic");
    }

    private static void stripCombatEvents(ServerPlayer p) {
        if (p == null) return;
        ChallengeAmmo.revokeUnlimited(p.getInventory());
        var speed = p.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed != null) speed.removeModifier(EVENT_SPEED);
        var active = p.getEffect(MobEffects.REGENERATION);
        if (active != null && active.getCures().remove(medicCure()) && active.getAmplifier() == 1
                && active.getDuration() == MobEffectInstance.INFINITE_DURATION)
            p.removeEffect(MobEffects.REGENERATION);
    }

    private void refreshEventState(ServerPlayer p) {
        stripCombatEvents(p);
        var row = players.get(p.getUUID());
        if (row == null) return;
        boolean combat = !expedition && wave > 0 && nextWave < 0 && evacuation == 0
                && p.isAlive() && !p.isSpectator() && row.alive && !row.coop.down();
        if (!combat) return;
        if ("无限火力".equals(positiveEvent)) {
            if (!ChallengeAmmo.grantUnlimited(p.getInventory())) {
                p.sendSystemMessage(Component.literal("§e无限火力 · 背包已满，无法发放无限弹药箱"));
            }
        }
        double speedBonus = ("强心剂".equals(positiveEvent) ? 0.10 : 0.0)
                + ("疲劳".equals(negativeEvent) ? -0.08 : 0.0);
        var speed = p.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed != null && speedBonus != 0) speed.addOrUpdateTransientModifier(
                new AttributeModifier(EVENT_SPEED, speedBonus, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
        applyMedic(p);
    }

    private void applyMedic(ServerPlayer p) {
        if (!"战地医疗".equals(positiveEvent) || !standing(p) || p.hasEffect(MobEffects.REGENERATION)) return;
        var regen = new MobEffectInstance(MobEffects.REGENERATION, MobEffectInstance.INFINITE_DURATION,
                1, true, false, true);
        regen.getCures().add(medicCure());
        p.addEffect(regen);
    }

    private boolean worldStopped(int now) {
        return ChallengeDifficulty.WORLD.equals(positiveEvent) && evacuation == 0 && wave > 0
                && nextWave < 0 && ChallengeDifficulty.stopWindow(now - waveStartedAt);
    }

    private void applyWorldFreeze(boolean stopped, List<ServerPlayer> online) {
        if (worldFrozen != stopped) {
            worldFrozen = stopped;
            announceHud(online, stopped ? "§b【The World！】时停 1 秒" : "§e【The World！】时间恢复");
            for (var mob : enemies.values()) {
                mob.getPersistentData().putBoolean("Cs2CoopFrozen", stopped);
                mob.setNoAi(stopped);
                ((net.minecraft.server.level.ServerLevel) mob.level()).sendParticles(
                        stopped ? ParticleTypes.SNOWFLAKE : ParticleTypes.END_ROD,
                        mob.getX(), mob.getY() + 1.1, mob.getZ(), 4, 0.35, 0.6, 0.35, 0.02);
            }
        }
        if (!stopped) return;
        // A charging boss and a spore winding up must resume with their remaining warning time.
        if (bossStrike != null) bossStrikeTick++;
        if (chargeUntil > 0) chargeUntil++;
        if (bossReadyTick > 0) bossReadyTick++;
        for (var mob : enemies.values()) {
            mob.setDeltaMovement(Vec3.ZERO);
            if (mob == boss) mob.getNavigation().stop();
        }
    }

    record SupplyProgress(Spawn point, int ticks) {
        static SupplyProgress advance(SupplyProgress previous, Spawn point) {
            int ticks = previous == null || !previous.point.equals(point) ? 1 : Math.min(41, previous.ticks + 1);
            return new SupplyProgress(point, ticks);
        }
        boolean complete() { return ticks == 40; }
    }

    private void tickSupplyPoints(List<ServerPlayer> online, int now) {
        if (expedition) return;
        if (now % 20 == 0) {
            for (var point : supplyPoints) {
                var pos = point.position();
                point.level().sendParticles(ParticleTypes.HAPPY_VILLAGER,
                        pos.x, pos.y + 0.8, pos.z, 6, 0.4, 0.35, 0.4, 0);
            }
        }
        for (var p : online) {
            var id = p.getUUID();
            if (!standing(p) || p.isFullyFrozen()) {
                supplyTicks.remove(id);
                continue;
            }
            Spawn nearest = null;
            double distance = 9.0;
            for (var point : supplyPoints) {
                if (point.level() != p.level()) continue;
                double d = point.position().distanceToSqr(p.position());
                if (d <= distance) {
                    distance = d;
                    nearest = point;
                }
            }
            if (nearest == null || !p.isShiftKeyDown()) {
                supplyTicks.remove(id);
                if (nearest != null && now % 40 == 5)
                    p.displayClientMessage(Component.literal("§b弹药补给点 · 潜行 2 秒补满备弹"), true);
                continue;
            }
            var progress = SupplyProgress.advance(supplyTicks.get(id), nearest);
            supplyTicks.put(id, progress);
            if (progress.ticks() > 40) continue; // Hold until release. Avoid repeating full-inventory messages.
            if (progress.ticks() % 5 == 0) {
                p.displayClientMessage(Component.literal("§b弹药补给中 " + progress.ticks() * 100 / 40 + "% · 保持潜行"), true);
            }
            if (!progress.complete()) continue;
            int changed = ChallengeAmmo.refillAtPoint(p.getInventory());
            if (changed > 0) {
                p.sendSystemMessage(Component.literal("§a弹药补给完成 · 已补满 " + changed + " 个弹药盒"));
            } else {
                p.sendSystemMessage(Component.literal("§e弹药已满，或背包中没有可补给的弹药盒"));
            }
        }
    }

    private void awardBounty(MinecraftServer server) {
        int bounty = waveReward.bounty();
        if (!"赏金令".equals(positiveEvent) || bounty == 0) return;
        // Use the same roster and stable score holders as the wave payout, including reserved offline seats.
        for (var row : players.values()) {
            var member = ScoreHolder.forNameOnly(row.name);
            int balance = score(server, member, "cs2_pve_credit");
            setScore(server, member, "cs2_pve_credit", WaveReward.addCredits(balance, bounty));
        }
    }

    private java.util.Random inspirationRandom() {
        return mode == Mode.WEEKLY ? new java.util.Random(weeklySeed ^ (wave * 0x9E3779B97F4A7C15L)) : random;
    }

    private void grantInspiration(ServerPlayer p, PlayerRun row) {
        if (!row.inspirationPending) return;
        row.inspirationPending = false;
        boolean solo = teamSize == 1;
        if (!row.coop.canUpgrade(solo)) {
            p.sendSystemMessage(Component.literal("§e灵感迸发 · 已没有可继续升级的强化。"));
            return;
        }
        row.coop.prepareOffer(inspirationRandom(), solo);
        row.coop.reopenOffer(p);
        publishServices(p);
        p.sendSystemMessage(Component.literal("§6灵感迸发 · 获得一次免费额外强化抽选"));
    }

    private static final float[] THRESHOLDS = {0.70f, 0.40f, 0.15f};
    private static void capBossHit(LivingDamageEvent.Pre hit) {
        if (!(hit.getEntity() instanceof Zombie z) || z.getServer() == null) return;
        var run = game(z.getServer());
        if (run.boss != z || hit.getSource().is(net.minecraft.tags.DamageTypeTags.BYPASSES_INVULNERABILITY)) return;
        if (run.ticks(z.getServer()) < run.lockUntil) hit.setNewDamage(0);
        else if (run.bossPhase < THRESHOLDS.length) {
            float floor = z.getMaxHealth() * THRESHOLDS[run.bossPhase];
            hit.setNewDamage(Math.min(hit.getNewDamage(), Math.max(0, z.getHealth() - floor)));
        }
    }

    private void updateBoss(int now) {
        var server = boss.getServer();
        float ratio = boss.getHealth() / boss.getMaxHealth();
        bar.setProgress(Math.clamp(ratio, 0f, 1f));
        if (bossPhase >= THRESHOLDS.length || ratio > THRESHOLDS[bossPhase] + 0.0001f) return;
        bossPhase++;
        finishBossAttack(now);
        bossVulnerableUntil = 0;
        lockUntil = now + 20;
        boss.getPersistentData().putInt("Cs2CoopLockUntil", lockUntil);
        boss.getPersistentData().putInt("Cs2CoopBossPhase", bossPhase);
        bossReadyTick = now + difficulty.scaledBossCooldown(bossPhase == 3 ? 25 : 55);
        String label = switch (bossPhase) {
            case 1 -> "增援抵达";
            case 2 -> "震荡加速";
            default -> "狂暴";
        };
        if (bossPhase == 1) {
            addMinions(teamSize + (difficulty == ChallengeDifficulty.HELL ? 2 : 1));
            var alive = online(server).stream().filter(this::standing).toList();
            if (difficulty == ChallengeDifficulty.HARD && rules.enemies().containsKey("healer")) {
                spawnMob(now, pickEnemySpawn(alive), "healer", true);
            } else if (difficulty == ChallengeDifficulty.HELL) {
                for (String escort : List.of("elite", "healer", "spore")) {
                    if (rules.enemies().containsKey(escort)) spawnMob(now, pickEnemySpawn(alive), escort, true);
                }
            }
        } else if (bossPhase == 2 && difficulty == ChallengeDifficulty.HELL) {
            addMinions(teamSize);
        }
        bar.setName(Component.literal("封锁区守卫 · " + label));
        announce(server, "§c首领阶段 · " + label + " · 转阶段保护 1 秒");
    }

    private final ChallengeFreeze freeze = new ChallengeFreeze();
    private int freezeUntil;
    private int waveStartedAt;
    private java.util.Random random;
    private int wave;
    private int nextWave;
    private int nextSpawn;
    private int enemyCount;
    private int spawned;
    private int teamSize;
    private int teamKills;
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
        bus.addListener((net.neoforged.neoforge.event.AddReloadListenerEvent event) ->
                event.addListener((net.minecraft.server.packs.resources.ResourceManagerReloadListener) ChallengeRules::reload));
        bus.addListener((net.neoforged.neoforge.event.AddReloadListenerEvent event) ->
                event.addListener((net.minecraft.server.packs.resources.ResourceManagerReloadListener) GateRules::reload));
        bus.addListener(ChallengeMode::registerCommands);
        bus.addListener(EventPriority.HIGHEST, ChallengeMode::protectArena);
        bus.addListener(EventPriority.HIGHEST, ChallengeMode::downPlayer);
        bus.addListener(EventPriority.LOW, ChallengeMode::death);
        bus.addListener(EventPriority.HIGHEST, true, LivingDropsEvent.class, ChallengeMode::playerDrops);
        bus.addListener(ChallengeMode::recordDamage);
        bus.addListener(EventPriority.LOWEST, ChallengeMode::capBossHit);
        // Suppressed drops still confirm an actual death. A cancelled death never reaches this event.
        bus.addListener(EventPriority.NORMAL, true, LivingDropsEvent.class, ChallengeMode::drops);
        bus.addListener((LivingExperienceDropEvent event) -> {
            if (event.getEntity().getPersistentData().hasUUID(SESSION_TAG)) event.setDroppedExperience(0);
        });
        bus.addListener(ChallengeMode::onEntityJoin);
        bus.addListener((EntityTickEvent.Pre event) -> {
            if (!(event.getEntity() instanceof Zombie mob) || mob.getServer() == null) return;
            var match = GAMES.get(mob.getServer());
            if (match != null && match.reconnect.paused() && match.enemies.get(mob.getUUID()) == mob)
                event.setCanceled(true);
        });
        bus.addListener(ChallengeMode::onToss);
        bus.addListener(EventPriority.HIGHEST, (net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.RightClickItem event) -> {
            if (event.getEntity() instanceof ServerPlayer player && isDowned(player)) {
                event.setCanceled(true);
            }
        });
        bus.addListener(EventPriority.LOWEST, (PlayerEvent.PlayerRespawnEvent event) -> {
            if (event.getEntity() instanceof ServerPlayer player) game(player.getServer()).respawn(player);
        });
        bus.addListener(EventPriority.LOWEST, (PlayerEvent.PlayerLoggedInEvent event) -> {
            if (event.getEntity() instanceof ServerPlayer player) {
                var game = game(player.getServer());
                game.rejoin(player);
            }
        });
        bus.addListener((PlayerEvent.PlayerLoggedOutEvent event) -> {
            if (event.getEntity() instanceof ServerPlayer p) {
                var current = GAMES.get(p.server);
                var row = current == null ? null : current.players.get(p.getUUID());
                if (hasReturn(p)) {
                    // Remove temporary items from cursor/crafting slots before detaching the menu.
                    stripCombatEvents(p);
                    if (current != null) current.supplyTicks.remove(p.getUUID());
                    // Vanilla removes the disconnected menu after saving and drops its contents.
                    var menu = ChallengeInventory.detachMenu(p);
                    if (row != null) row.disconnectedMenu = menu;
                }
                if (row != null) {
                    setScore(p.server, p, ChallengeServices.OBJECTIVE, 0);
                    current.bar.removePlayer(p);
                    current.ready.forget(p.getUUID());
                    ChallengePerks.suspendResistance(p);
                    row.coop.disconnect(current.standing(p) ? p.getHealth() : 0);
                    for (var member : current.players.values()) {
                        if (p.getUUID().equals(member.coop.helper)) member.coop.resetHelp();
                    }
                    // Logout fires before the entity is saved. Keep the rescue deadline in the run.
                    if (row.coop.down()) ChallengePerks.clearDowned(p);
                    current.reconnect.disconnect(p.getUUID(), current.players.size(), p.server.getTickCount());
                    current.enterPause(p.server);
                    current.announce(p.server, row.name + " 暂时离线，保留席位 120 秒。");
                }
            }
        });
        bus.addListener(ChallengeMode::tick);
        bus.addListener((ServerStoppingEvent event) -> {
            var game = GAMES.remove(event.getServer());
            if (game != null && game.session != null) game.end(event.getServer(), "挑战已停止。", Result.ABORTED, true);
            else GateSnapshots.restoreAll(event.getServer());
        });
        bus.addListener((ServerStoppedEvent event) -> GAMES.remove(event.getServer()));
    }

    static boolean challengeGunActive(ServerPlayer player) {
        var current = GAMES.get(player.server);
        if (current == null || current.session == null || current.expedition) return false;
        var run = current.players.get(player.getUUID());
        return run != null && run.alive && score(player.server, STATE, "cs2_state") == PHASE;
    }

    static SpectatorRules.Seat spectatorSeat(ServerPlayer player) {
        var current = GAMES.get(player.server);
        if (current == null || current.session == null || current.reconnect.offline(player.getUUID()))
            return SpectatorRules.Seat.NONE;
        var row = current.players.get(player.getUUID());
        if (row == null) return SpectatorRules.Seat.NONE;
        var arena = current.expedition ? SpectatorRules.Arena.EXPEDITION : SpectatorRules.Arena.CHALLENGE;
        return new SpectatorRules.Seat(arena, !row.alive, row.coop.down(), player.isSpectator());
    }

    static boolean expeditionListener(ServerPlayer player) {
        return spectatorSeat(player).arena() == SpectatorRules.Arena.EXPEDITION;
    }

    static boolean expeditionFootsteps(ServerPlayer player) {
        var current = GAMES.get(player.server);
        return current != null && current.expedition && current.session != null && !current.reconnect.paused()
                && !current.reconnect.offline(player.getUUID()) && current.standing(player);
    }

    static boolean isDowned(ServerPlayer player) {
        if (player == null || player.getServer() == null) return false;
        var run = GAMES.get(player.getServer());
        if (run == null || run.session == null || run.expedition) return false;
        var row = run.players.get(player.getUUID());
        return row != null && row.alive && row.coop.down();
    }

    /** Challenge members emit Tarkov footsteps only while standing during an active wave. */
    static boolean challengeFootsteps(ServerPlayer player) {
        if (player == null || player.getServer() == null) return false;
        var current = GAMES.get(player.getServer());
        if (current == null || current.session == null || current.expedition) return false;
        var row = current.players.get(player.getUUID());
        return row != null && row.alive && !row.coop.down() && current.nextWave < 0 && !current.reconnect.paused()
                && player.isAlive() && !player.isSpectator()
                && score(player.server, STATE, "cs2_state") == PHASE;
    }

    /** Any member still in the challenge run receives challenge footsteps, including downed teammates. */
    static boolean challengeListener(ServerPlayer player) {
        if (player == null || player.getServer() == null) return false;
        var current = GAMES.get(player.getServer());
        if (current == null || current.session == null || current.expedition) return false;
        var row = current.players.get(player.getUUID());
        return row != null && score(player.server, STATE, "cs2_state") == PHASE;
    }

    /** Suppress vanilla steps on every tracked enemy. Custom audibility is checked separately. */
    static boolean challengeEnemy(Entity entity) {
        if (!(entity instanceof Zombie enemy) || enemy.getServer() == null) return false;
        var current = GAMES.get(enemy.getServer());
        return current != null && current.session != null && !current.expedition
                && current.enemies.get(enemy.getUUID()) == enemy;
    }

    private boolean enemyFootsteps(Zombie enemy) {
        if (enemy == null || enemy.isInvisible() || reconnect.paused()) return false;
        var spore = spores.get(enemy.getUUID());
        if (spore != null && spore.holding()) return false;
        return enemies.get(enemy.getUUID()) == enemy
                && enemy.isAlive() && !enemy.isRemoved() && !enemy.isSilent()
                && !enemy.isSpectator() && !enemy.isNoAi()
                && !expedition && nextWave < 0 && !worldFrozen
                && score(enemy.getServer(), STATE, "cs2_state") == PHASE;
    }

    /** Enemies the server may authorize as custom footstep sources for challenge listeners this tick. */
    static List<Zombie> challengeFootstepEnemies(MinecraftServer server) {
        var current = GAMES.get(server);
        if (current == null || current.session == null || current.expedition || current.nextWave >= 0
                || current.worldFrozen || score(server, STATE, "cs2_state") != PHASE) return List.of();
        var result = new ArrayList<Zombie>();
        for (var enemy : current.enemies.values()) {
            if (current.enemyFootsteps(enemy)) result.add(enemy);
        }
        return result;
    }

    static void pickFromMenu(ServerPlayer player, int index) {
        if (player == null || player.getServer() == null) return;
        game(player.getServer()).action(player, "pick", index);
    }

    static void triggerSkillFromMenu(ServerPlayer player, String key) {
        if (player == null || player.getServer() == null) return;
        game(player.getServer()).action(player, key, 0);
    }

    private static ChallengeMode game(MinecraftServer server) {
        return GAMES.computeIfAbsent(server, ignored -> new ChallengeMode());
    }

    static ChallengeGates currentGates(MinecraftServer server) {
        var run = GAMES.get(server);
        return run == null ? null : run.gates;
    }

    private int gateStatus(CommandSourceStack source) {
        var server = source.getServer();
        var view = gates != null ? gates : new ChallengeGates(mapName(server), "",
                readPoints(server, "player").stream().findFirst().orElse(null),
                role -> readPoints(server, role), Set.of());
        view.status(line -> source.sendSuccess(() -> Component.literal(line), false));
        int count = GateSnapshots.count(server);
        source.sendSuccess(() -> Component.literal("原貌快照 · " + (count < 0 ? "读取失败" : count + " 格")), false);
        return 1;
    }

    private int restoreGates(CommandSourceStack source) {
        var server = source.getServer();
        if (session != null || !idle(server)) return error(source, "请先结束当前对局。");
        if (!GateSnapshots.restoreAll(server)) return error(source, "还原未完成，已保留快照，请检查日志。");
        source.sendSuccess(() -> Component.literal("门禁原貌已还原。"), true);
        return 1;
    }

    private boolean unlock(MinecraftServer server, Kind kind, int number) {
        if (gates.unlock(new Trigger(kind, number), text -> announce(server, text))) return true;
        end(server, "门禁还原失败，挑战已停止。", Result.ABORTED);
        return false;
    }

    private static void registerCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("cs2challenge")
                .then(boards())
                .then(Commands.literal("gates").requires(src -> src.hasPermission(2))
                        .then(Commands.literal("status").executes(c ->
                                game(c.getSource().getServer()).gateStatus(c.getSource())))
                        .then(Commands.literal("restore").executes(c ->
                                game(c.getSource().getServer()).restoreGates(c.getSource()))))
                .then(Commands.literal("check_join").requires(src -> src.hasPermission(2)).executes(ctx -> {
                    var player = ctx.getSource().getPlayerOrException();
                    String problem = game(player.server).checkJoin(player);
                    if (problem != null) throw new com.mojang.brigadier.exceptions.SimpleCommandExceptionType(
                            Component.literal(problem)).create();
                    return 1;
                }))
                .then(Commands.literal("join").executes(ctx -> {
                    var player = ctx.getSource().getPlayerOrException();
                    return game(ctx.getSource().getServer()).join(player);
                }))
                .then(Commands.literal("release_queue").requires(src -> src.hasPermission(2)).executes(ctx -> {
                    var player = ctx.getSource().getPlayerOrException();
                    game(player.server).queue.remove(player.getUUID());
                    return 1;
                }))
                .then(Commands.literal("leave").executes(ctx -> {
                    var player = ctx.getSource().getPlayerOrException();
                    return game(ctx.getSource().getServer()).leave(player);
                }))
                .then(Commands.literal("perks").executes(c -> {
                    var player = c.getSource().getPlayerOrException();
                    var run = game(player.server);
                    var row = run.players.get(player.getUUID());
                    if (row == null || run.expedition) return error(c.getSource(), "当前未参加波次挑战。");
                    row.coop.describe(player);
                    return 1;
                }))
                .then(Commands.literal("pick")
                        .executes(c -> {
                            var player = c.getSource().getPlayerOrException();
                            var run = game(player.server);
                            var row = run.players.get(player.getUUID());
                            if (row == null || run.expedition || !run.canShop(player))
                                return error(c.getSource(), "请在波间休整时选择强化。");
                            if (!row.coop.reopenOffer(player))
                                return error(c.getSource(), "当前没有待领取的强化选项。");
                            return 1;
                        })
                        .then(Commands.argument("choice", IntegerArgumentType.integer(1,3))
                                .executes(c -> game(c.getSource().getServer()).action(c.getSource().getPlayerOrException(),
                                        "pick", IntegerArgumentType.getInteger(c, "choice")))))
                .then(Commands.literal("skills").executes(c -> {
                    var player = c.getSource().getPlayerOrException();
                    var run = game(player.server);
                    var row = run.players.get(player.getUUID());
                    if (row == null || run.expedition || !run.standing(player))
                        return error(c.getSource(), "当前无法打开主动技能面板。");
                    ChallengeMenu.openSkills(player, row.coop);
                    return 1;
                }))
                .then(Commands.literal("revive").executes(c -> game(c.getSource().getServer())
                        .action(c.getSource().getPlayerOrException(), "revive", 0)))
                .then(Commands.literal("heal").executes(c -> game(c.getSource().getServer())
                        .action(c.getSource().getPlayerOrException(), "heal", 0)))
                .then(Commands.literal("barrier").executes(c -> game(c.getSource().getServer())
                        .action(c.getSource().getPlayerOrException(), "barrier", 0)))
                .then(Commands.literal("freeze").executes(c -> game(c.getSource().getServer())
                        .action(c.getSource().getPlayerOrException(), "freeze", 0)))
                .then(Commands.literal("hud").executes(c -> ChallengeHud.toggle(c.getSource().getPlayerOrException())))
                .then(Commands.literal("ready")
                        .executes(c -> {
                            var run = game(c.getSource().getServer());
                            return run.vote(c.getSource().getPlayerOrException(), run.shopSession, run.wave + 1);
                        })
                        .then(Commands.argument("session", IntegerArgumentType.integer(1))
                                .then(Commands.argument("upcoming", IntegerArgumentType.integer(1))
                                        .executes(c -> game(c.getSource().getServer()).vote(c.getSource().getPlayerOrException(),
                                                IntegerArgumentType.getInteger(c, "session"),
                                                IntegerArgumentType.getInteger(c, "upcoming"))))))
                .then(Commands.literal("shop").executes(ctx -> {
                    var player = ctx.getSource().getPlayerOrException();
                    var run = game(player.getServer());
                    if (!run.canShop(player)) return error(ctx.getSource(), "补给商店在波间休整时开放。");
                    runCommand(player, "cs2shop open cs2:challenge/main");
                    return 1;
                }))
                .then(startCommand())
                .then(Commands.literal("stop").requires(src -> src.hasPermission(2)).executes(ctx -> {
                    var run = game(ctx.getSource().getServer());
                    if (run.session == null) return error(ctx.getSource(), "没有进行中的挑战。");
                    run.end(ctx.getSource().getServer(), "挑战已停止。", Result.ABORTED);
                    return 1;
                }))
                .then(Commands.literal("point").requires(src -> src.hasPermission(2))
                        .then(stagePoint("stage")).then(stagePoint("horde")).then(stagePoint("relay"))
                        .then(Commands.literal("exit").executes(c -> point(c.getSource(),"exit",false))
                                .then(Commands.literal("remove").executes(c -> point(c.getSource(),"exit",true))))
                        .then(Commands.literal("player").executes(ctx -> point(ctx.getSource(), "player", false))
                                .then(Commands.literal("remove").executes(ctx -> point(ctx.getSource(), "player", true))))
                        .then(Commands.literal("enemy").executes(ctx -> point(ctx.getSource(), "enemy", false))
                                .then(Commands.literal("remove").executes(ctx -> point(ctx.getSource(), "enemy", true))))
                        .then(Commands.literal("list").executes(ctx -> listPoints(ctx.getSource()))))
                .then(Commands.literal("extra").requires(src -> src.hasPermission(2))
                        .executes(ctx -> game(ctx.getSource().getServer()).extraOffer(ctx.getSource().getPlayerOrException())))
                .then(Commands.literal("reroll").requires(src -> src.hasPermission(2))
                        .executes(ctx -> game(ctx.getSource().getServer()).reroll(ctx.getSource().getPlayerOrException())))
                .then(Commands.literal("supply").requires(src -> src.hasPermission(2))
                        .then(supplyCommand("armor", Service.ARMOR))
                        .then(supplyCommand("heal", Service.HEAL)))
                .then(Commands.literal("upgrade").requires(src -> src.hasPermission(2))
                        .executes(ctx -> game(ctx.getSource().getServer())
                                .upgradeArmor(ctx.getSource().getPlayerOrException()))));
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> supplyCommand(
            String name, Service service) {
        return Commands.literal(name).executes(ctx -> {
            var self = ctx.getSource().getPlayerOrException();
            return game(self.server).buySupply(self, service, self.getUUID());
        }).then(Commands.argument("target", UuidArgument.uuid()).executes(ctx ->
                game(ctx.getSource().getServer()).buySupply(ctx.getSource().getPlayerOrException(), service,
                        UuidArgument.getUuid(ctx, "target"))));
    }

    record EntryCheck(String team, boolean online, boolean alive, boolean spectator, boolean occupied,
                      boolean deathmatch, boolean bomb, boolean hasReturn, boolean saved) {
        String problem() {
            if (!online) return "玩家已离线，请重新核对名单。";
            if (occupied) return "请先退出当前模式并完成背包返还。";
            if (!alive) return "请先复活再参加挑战。";
            if (spectator) return "当前处于旁观游戏模式，请先返回大厅。";
            if (ActivityTeams.owner(team) != null) return "仍在比赛队伍 " + team + "，请先离队。";
            if (deathmatch) return "仍有死斗席位或待返还记录，请先退出死斗。";
            if (bomb) return "仍有爆破参赛记录，请先退出原对局。";
            if (hasReturn) return "上次挑战背包尚未返还，请先退出挑战或重新登录。";
            if (saved) return "原比赛背包尚未返还，请先退出原队伍或重新登录。";
            return null;
        }
    }

    private static String problem(ServerPlayer player, boolean checkSaved) {
        return new EntryCheck(ActivityTeams.team(player), !player.hasDisconnected(), player.isAlive(),
                player.isSpectator(), ModeOwnership.occupied(player), Deathmatch.hasPendingReturn(player)
                || score(player.server, player, "cs2_dm") == 1,
                score(player.server, player, "cs2_inmatch") == 1, hasReturn(player),
                checkSaved && MatchInventory.hasSaved(player)).problem();
    }

    private String checkJoin(ServerPlayer player) {
        if (session != null || !idle(player.server)) return "请等当前对局结束后加入挑战。";
        String issue = problem(player, true);
        if (issue != null) return issue;
        if (!ChallengeInventory.safeMenu(player)) return "请先关闭工作台等外部容器。";
        return null;
    }

    private int join(ServerPlayer player) {
        var source = player.createCommandSourceStack();
        if (session != null || !idle(player.server)) return error(source, "请等当前对局结束后加入挑战。");
        // Direct join retains the existing recovery path. The lobby check above never mutates inventory.
        String issue = problem(player, false);
        if (issue != null) return error(source, issue);
        if (!MatchInventory.recoverUnassigned(player)) return 0;
        issue = checkJoin(player);
        if (issue != null) return error(source, issue);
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
        var removed = players.remove(player.getUUID());
        if (removed == null) {
            if (!hasReturn(player)) return 0;
            restore(player);
            return hasReturn(player) ? 0 : 1;
        }
        ranked = false;
        bar.removePlayer(player);
        ready.forget(player.getUUID());
        ChallengeHud.clear(player);
        ChallengePerks.clearDowned(player);
        stripCombatEvents(player);
        supplyTicks.remove(player.getUUID());
        restore(player);
        reconnect.remove(player.getUUID(), player.server.getTickCount());
        if (players.isEmpty()) end(player.server, "队员已退出，挑战中止。", Result.ABORTED);
        else {
            reconnect.checkRoster(players.size(), player.server.getTickCount());
            enterPause(player.server);
        }
        return 1;
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> startCommand() {
        var root = Commands.literal("start").requires(src -> src.hasPermission(2))
                .executes(ctx -> game(ctx.getSource().getServer()).start(ctx.getSource(), Mode.SURVIVAL, null));
        for (var diff : ChallengeDifficulty.values()) {
            root.then(Commands.literal(diff.id())
                    .executes(c -> game(c.getSource().getServer()).start(c.getSource(), Mode.SURVIVAL, diff)));
        }
        for (var variant : List.of(Mode.CAMPAIGN, Mode.ENDLESS, Mode.WEEKLY)) {
            var branch = Commands.literal(variant.name().toLowerCase(java.util.Locale.ROOT))
                    .executes(c -> game(c.getSource().getServer()).start(c.getSource(), variant, null));
            for (var diff : ChallengeDifficulty.values()) {
                branch.then(Commands.literal(diff.id())
                        .executes(c -> game(c.getSource().getServer()).start(c.getSource(), variant, diff)));
            }
            root.then(branch);
        }
        return root;
    }

    private static int unavailable(CommandSourceStack source, String detail) {
        Cs2FairPlay.LOGGER.warn("Challenge start rejected: {}", detail);
        // The lobby elevates the command source for dispatch. Check the actual player.
        return error(source, source.getEntity() instanceof ServerPlayer player && !player.hasPermissions(2)
                ? "挑战暂不可用，请联系管理员。" : detail);
    }

    private int start(CommandSourceStack source, Mode requested, ChallengeDifficulty explicitDifficulty) {
        var server = source.getServer();
        if (session != null || !idle(server)) return error(source, "请先结束当前对局。");
        // Plain start also handles authored expeditions. Explicit variants need their own scoped points.
        String gate = requested == Mode.SURVIVAL ? "pve" : "pve " + requested.name().toLowerCase(java.util.Locale.ROOT);
        if (!LobbyModeGate.ready(source, gate)) return 0;
        String mapId = mapName(server);
        if (!ChallengeBoard.mapReady(mapId, server.getCommandStorage().get(LOBBY).getString("map")))
            return error(source, "当前地图与大厅选择不一致，请重新选择地图后开赛。");
        if (server.getScoreboard().getObjective("cs2_state") == null || server.getFunctions().get(EQUIP).isEmpty()
                || server.getCommands().getDispatcher().findNode(List.of("cs2shop", "challenge")) == null) {
            return unavailable(source, "请先加载支持挑战模式的数据包和商店模组。");
        }
        var starts = readPoints(server, "player");
        var waves = readPoints(server, "enemy");
        var map = server.getCommandStorage().get(MAP);
        boolean authored = map.getString("submode").equals("expedition");
        if (starts.isEmpty() || !authored && waves.isEmpty()) return unavailable(source, "当前地图缺少玩家点或刷怪点。");
        var arena = starts.getFirst().level();
        if (starts.stream().anyMatch(p -> p.level() != arena) || waves.stream().anyMatch(p -> p.level() != arena)) {
            return unavailable(source, "当前地图的挑战点位需要在同一个维度。");
        }
        var ready = LobbyModeGate.roster(source, queue);
        if (ready == null) return 0;
        if (ready.isEmpty()) return error(source, "没有在线玩家加入挑战队列。");
        if (ready.size() > MAX_PLAYERS) return error(source, "合作挑战最多 4 人，当前 " + ready.size() + " 人。");
        for (var player : ready) {
            String reason = checkJoin(player);
            if (reason != null) return error(source, player.getScoreboardName() + " 无法入场 · " + reason);
        }
        if (authored && requested != Mode.SURVIVAL) return error(source, "探索副本请使用原有 start 入口。");
        rules = ChallengeRules.current();
        ChallengeDifficulty resolvedDifficulty = authored ? ChallengeDifficulty.NORMAL
                : (explicitDifficulty != null ? explicitDifficulty
                        : ChallengeDifficulty.parse(server.getCommandStorage().get(LOBBY).getString("challenge_difficulty")))
                        .effectiveForMode(requested == Mode.WEEKLY);
        difficulty = resolvedDifficulty;
        if (!loadStages(server, starts, requested)) {
            difficulty = ChallengeDifficulty.NORMAL;
            return unavailable(source, "战役需要同维度撤离点，且每个阶段的 stage 和 horde 必须成对配置。");
        }
        if (GateSnapshots.count(server) != 0 && !GateSnapshots.restoreAll(server))
            return unavailable(source, "有未还原的门禁快照，请检查日志并执行 /cs2challenge gates restore。");
        if (authored) {
            var key = map.getString("active");
            if (!key.matches("[a-z0-9_-]{1,32}")) return error(source, "没有有效的探索地图。");
            try {
                int readyToPlay = server.getCommands().getDispatcher().execute("cs2expedition prepare " + key,
                        server.createCommandSourceStack().withSuppressedOutput());
                if (readyToPlay != 1) {
                    String reason = server.getCommandStorage().get(EXPEDITION_STATUS).getString("reason");
                    return unavailable(source, reason.isBlank() ? "探索地图尚未准备就绪。" : "探索地图配置有误 · " + reason);
                }
            } catch (com.mojang.brigadier.exceptions.CommandSyntaxException missing) {
                return unavailable(source, "请安装支持探索的 CS2 AI 服务端模组。");
            }
        }
        String week = ChallengeBoard.week();
        mode = requested;
        if (requested == Mode.WEEKLY) {
            String locked = ChallengeBoard.lockedMap(server, week);
            if (!locked.isBlank() && !locked.equals(mapId)) return error(source, "本周挑战已锁定，请选择" + ChallengeBoard.displayMap(server, locked) + "。");
        }
        // Preflight the entire team before taking anyone's inventory or consuming lobby readiness.
        var snapshots = new LinkedHashMap<ServerPlayer, CompoundTag>();
        for (var player : ready) {
            try {
                if (!ChallengeInventory.safeMenu(player))
                    return error(source, "请让 " + player.getScoreboardName() + " 先关闭工作台等外部容器，再开始挑战。");
                var snapshot = ChallengeInventory.capture(player);
                ChallengeInventory.prepare(player, snapshot, false);
                snapshots.put(player, snapshot);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
                Cs2FairPlay.LOGGER.error("Cannot snapshot challenge inventory for {}", player.getUUID(), failure);
                return error(source, player.getScoreboardName() + " 的背包无法完整保存，挑战未开始。请联系管理员。");
            }
        }
        var pendingGates = new ChallengeGates(mapId, authored ? "expedition" : mode.name().toLowerCase(java.util.Locale.ROOT),
                starts.getFirst(), role -> readPoints(server, role), relays.keySet());
        if (!pendingGates.install()) return unavailable(source, "门禁放置失败，未开赛。请检查日志与门禁快照。");
        gates = pendingGates;
        weeklySeed = (week + "/" + mapId).hashCode();
        weeklyModifier = mode == Mode.WEEKLY ? Math.floorMod((int) weeklySeed, 3) : -1;
        ranked = !authored;
        completed = 0;
        board.start(mapId, mode.name().toLowerCase(java.util.Locale.ROOT), difficulty, week, ready, server.getTickCount());
        evacuation = 0;
        relayCompleted = false;
        relaySpawning = false;
        relayNextSpawn = relaySpawnSeq = 0;
        evacNextSpawn = evacSpawnSeq = 0;
        sporeZones.clear();
        cloakedUntil.clear();
        campaign.reset();
        expedition = authored;
        playerPoints = mode == Mode.CAMPAIGN ? stages.getOrDefault(1, starts) : starts;
        enemyPoints = mode == Mode.CAMPAIGN ? hordes.getOrDefault(1, waves) : waves;
        session = UUID.randomUUID();
        sessionMapId = mapId;
        random = new java.util.Random(mode == Mode.WEEKLY ? weeklySeed : session.getLeastSignificantBits());
        teamSize = ready.size();
        teamKills = 0;
        freeze.reset();
        positiveEvent = "";
        negativeEvent = "";
        mistUsed = false;
        worldFrozen = false;
        pendingSpecial = 0;
        originalSpores = 0;
        supplyTicks.clear();
        wave = 0;
        spawned = 0;
        enemyCount = 0;
        int firstRestTicks = difficulty.firstRestTicks(rules.firstRestTicks());
        nextWave = expedition ? -1 : server.getTickCount() + firstRestTicks;
        setScore(server, STATE, "cs2_state", PHASE);
        if (expedition) pause.expedition(server, false, reconnect);
        int previous = score(server, SHOP_SESSION, "cs2_pve");
        shopSession = previous > 0 && previous < Integer.MAX_VALUE ? previous + 1 : 1;
        setScore(server, SHOP_SESSION, "cs2_pve", shopSession);
        publishShop(server, expedition ? 0 : 1, nextWave);
        try {
            for (var player : ready) enter(player, snapshots.get(player));
            for (var player : ready) runCommand(player, "function cs2:challenge/equip");
            RoundBloodDecals.boundary(server, "CHALLENGE", ready);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            Cs2FairPlay.LOGGER.error("Cannot equip challenge team", failure);
            end(server, "挑战入场失败，正在返还背包。", Result.ABORTED);
            return unavailable(source, "挑战入场失败，请检查日志。");
        }
        // A failed handoff keeps the complete waiting list and its ready flags available for a retry.
        queue.clear();
        LobbyModeGate.consume(source);
        if (mode == Mode.WEEKLY) ChallengeBoard.lock(server, week, mapId);
        if (mode == Mode.WEEKLY) announce(server, "§6每周挑战 · 锁定困难难度 · " + week + " · "
                + List.of("敌人数量 +25%", "起始积分减半", "敌人生命 +20%").get(weeklyModifier));
        if (!expedition) {
            for (var player : ready) {
                var row = players.get(player.getUUID());
                row.coop.offer(player, mode == Mode.WEEKLY ? new java.util.Random(weeklySeed) : random, teamSize == 1);
                publishServices(player);
            }
        }
        if (!expedition) openBallot(server, ready);
        String diffHeader = difficulty == ChallengeDifficulty.NORMAL ? "" : difficulty.badge() + " ";
        String waveInfo = mode == Mode.ENDLESS ? "" : "（共 " + rules.totalWaves(difficulty) + " 波）";
        announce(server, expedition ? "探索开始 · 调查地图并找到撤离区。"
                : diffHeader + "挑战开始" + waveInfo + " · " + difficulty.firstRestSeconds(rules.firstRestSeconds())
                        + " 秒后进入第 1 波 · /cs2challenge shop · /cs2challenge pick");
        return 1;
    }

    private void enter(ServerPlayer player, CompoundTag previous) throws ReflectiveOperationException {
        if (!eligible(player)) throw new IllegalStateException("队员状态已变化");
        var slots = new ChallengeSlots(player, previous);
        var row = new PlayerRun(player.getScoreboardName());
        row.coop.revives = teamSize == 1 ? 1 : 0;
        players.put(player.getUUID(), row);
        player.setData(RETURN_STATE, previous);
        if (!hasReturn(player) || !previous.equals(player.getData(RETURN_STATE)))
            throw new IllegalStateException("挑战背包保存失败");
        ChallengeInventory.clear(player, slots);
        setScore(player.getServer(), player, "cs2_pve", 1);
        setScore(player.server, player, "cs2_pve_armor", 0);
        setScore(player.server, player, ChallengeServices.OBJECTIVE, 0);
        int baseCredits = difficulty.startCredits(rules.credits());
        setScore(player.getServer(), player, "cs2_pve_credit", weeklyModifier == 1 ? baseCredits / 2 : baseCredits);
        activate(player);
        if (player.gameMode.getGameModeForPlayer() != GameType.ADVENTURE)
            throw new IllegalStateException("无法进入冒险模式");
        slots.ensureHotbar(player);
    }

    private int ticks(MinecraftServer server) {
        return reconnect.now(server.getTickCount());
    }

    static int ticks(ServerPlayer player) { return game(player.server).ticks(player.server); }

    private void enterPause(MinecraftServer server) {
        if (!reconnect.paused()) return;
        if (expedition) pause.expedition(server, true, reconnect);
        pause.hold(enemies.values());
        if (nextWave >= 0) publishShop(server, 0, 0);
    }

    private void expireSeats(MinecraftServer server) {
        int tick = server.getTickCount();
        if (reconnect.teamExpired(tick)) {
            end(server, "挑战中止 · 全队离线超过 60 秒。", Result.ABORTED);
            return;
        }
        for (var id : reconnect.expired(tick)) {
            reconnect.remove(id, tick);
            var row = players.remove(id);
            if (row == null) continue;
            ranked = false;
            ready.forget(id);
            announce(server, row.name + " 重连超时，已离队。");
            // The original inventory remains attached to the offline player until the next login.
            if (players.isEmpty()) {
                end(server, "挑战中止 · 重连超时。", Result.ABORTED);
                return;
            }
        }
    }

    private void rejoin(ServerPlayer player) {
        if (session != null) expireSeats(player.server);
        var row = players.get(player.getUUID());
        if (row == null) {
            restore(player);
            return;
        }
        boolean resume = reconnect.paused();
        if (!reconnect.reconnect(player.getUUID(), player.server.getTickCount())) return;
        if (resume) {
            pause.release();
            if (expedition) pause.expedition(player.server, false, reconnect);
            if (nextWave >= 0) publishShop(player.server, wave + 1, nextWave);
        }
        announce(player.server, row.name + " 已重连，继续挑战。");
        var state = row.coop;
        int now = ticks(player.server);
        if (row.expireDowned(now)) ChallengePerks.clearDowned(player);
        float loadedMax = player.getMaxHealth();
        state.apply(player);
        if (boss != null && boss.isAlive()) bar.addPlayer(player);
        if (!player.isAlive()) return;
        if (row.disconnectedMenu != null) {
            row.disconnectedMenu.apply(player);
            row.disconnectedMenu = null;
            MatchInventory.sync(player);
        }
        row.checkShopItem = true;
        if (!expedition && row.joinedWave < wave) {
            row.joinedWave = wave;
            ChallengePerks.clearDowned(player);
            boolean fullWaveStart = nextWave >= 0 || now - waveStartedAt <= 100;
            // Wave changes reset charges, not a survivor's health. Read logout HP before begin clears it.
            float health = row.healthAcrossWave(player.getHealth(), loadedMax, player.getMaxHealth());
            state.begin(player, fullWaveStart, wave);
            if ("护盾充能".equals(positiveEvent)) state.grantShield(6);
            activate(player, health);
        } else if (!row.alive) {
            respawn(player);
        } else if (state.awaitingRecovery()) {
            state.recover(player, now);
        } else if (state.down()) {
            state.applyDowned(player);
        } else if (standing(player)) {
            float restored = state.rejoinHealth(player.getHealth(), loadedMax, player.getMaxHealth());
            if (restored > player.getHealth()) player.setHealth(restored);
        }
        if (row.alive) saturate(player);
        refreshEventState(player);
        publishServices(player);
        if (serviceActive(player)) promptReady(player);
    }

    private void respawn(ServerPlayer player) {
        var run = players.get(player.getUUID());
        if (run == null) {
            restore(player);
        } else if (run.alive || nextWave >= 0) {
            activate(player);
            publishServices(player);
        } else {
            ChallengeGuns.clear(player);
            player.setGameMode(GameType.SPECTATOR);
            playerPoints.getFirst().teleport(player);
        }
    }

    // Saturation is instantaneous. Do not leave a ticking effect on the player after a round.
    static void saturate(ServerPlayer player) {
        if (!player.isAlive() || player.isSpectator() || player.hasDisconnected()) return;
        var food = player.getFoodData();
        if (food.getFoodLevel() < 20 || food.getSaturationLevel() < 20)
            net.minecraft.world.effect.MobEffects.SATURATION.value().applyEffectTick(player, 19);
    }

    private void activate(ServerPlayer player) {
        activate(player, 0);
    }

    private void activate(ServerPlayer player, float carriedHealth) {
        var row = players.get(player.getUUID());
        row.alive = true;
        row.coop.apply(player);
        giveArmor(player);
        player.setGameMode(GameType.ADVENTURE);
        refreshEventState(player);
        row.checkShopItem = true;
        if (carriedHealth > 0) player.setHealth(Math.min(carriedHealth, player.getMaxHealth()));
        else player.setHealth(player.getMaxHealth());
        saturate(player);
        playerPoints.get(player.getRandom().nextInt(playerPoints.size())).teleport(player);
        runCommand(player, "scoreboard players enable @s cs2_shop");
    }

    private static boolean eligible(ServerPlayer player) {
        return problem(player, true) == null;
    }

    static void setDownedGlow(ServerPlayer player, boolean downed) {
        if (!player.hasData(RETURN_STATE)) return;
        var saved = player.getData(RETURN_STATE);
        boolean current = player.hasGlowingTag();
        boolean glow = ChallengePerks.updateGlow(saved, current, downed);
        if (current != glow) player.setGlowingTag(glow);
    }

    static boolean hasReturn(ServerPlayer player) {
        return player.hasData(RETURN_STATE);
    }

    private static void restore(ServerPlayer player) {
        if (!player.hasData(RETURN_STATE)) return;
        ChallengePerks.clear(player);
        stripCombatEvents(player);
        setScore(player.server, player, "cs2_pve_armor", 0);
        setScore(player.server, player, ChallengeServices.OBJECTIVE, 0);
        setScore(player.getServer(), player, "cs2_pve_credit", 0);
        if (!player.isAlive()) return;
        try {
            ChallengeInventory.restore(player, player.getData(RETURN_STATE));
            player.removeData(RETURN_STATE);
            setScore(player.server, player, "cs2_pve", 0);
            player.sendSystemMessage(Component.literal("已返还挑战入场前的背包物品。"));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            Cs2FairPlay.LOGGER.error("Cannot restore challenge inventory for {}", player.getUUID(), failure);
            player.sendSystemMessage(Component.literal("背包暂未完整返还，记录已保留。请联系管理员，修复后用 /cs2challenge leave 重试。"));
        }
    }

    private static void tick(ServerTickEvent.Post event) {
        var server = event.getServer();
        var run = game(server);
        if (run.session == null) {
            if (score(server, STATE, "cs2_state") == PHASE) {
                setScore(server, STATE, "cs2_state", 0);
                run.publishShop(server, 0, 0);
            }
            return;
        }
        run.tickSession(server);
    }

    private static void downPlayer(LivingDeathEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer p)) return;
        var run = game(p.server);
        var row = run.players.get(p.getUUID());
        if (row == null || !row.alive || run.expedition || run.nextWave >= 0
                || event.getSource().is(net.minecraft.tags.DamageTypeTags.BYPASSES_INVULNERABILITY)) return;
        var state = row.coop;
        if (state.down() || (state.last == 0 && state.downs >= 2)) return;
        if (state.last > 0) {
            event.setCanceled(true);
            p.setHealth(1);
            state.last--;
            state.fortify(p, run.ticks(p.server));
            state.protectedUntil = run.ticks(p.server) + 20;
            p.sendSystemMessage(Component.literal("§e不屈意志已触发 · 本波还剩 " + state.last + " 次"));
            return;
        }
        boolean canBeSaved = state.revives > 0 || run.online(p.server).stream().anyMatch(ally -> ally != p && run.standing(ally));
        if (!canBeSaved) return;
        event.setCanceled(true);
        p.setHealth(1);
        state.startDown(run.ticks(p.server), run.difficulty.downedTicks());
        stripCombatEvents(p);
        run.supplyTicks.remove(p.getUUID());
        state.applyDowned(p);
        run.announce(p.server, "§c" + row.name + " 倒地（已高亮标记）· 2.5 格内持续潜行救援");
        if (state.revives > 0) p.sendSystemMessage(ChallengePerks.button("使用一次自救", "revive"));
    }

    private int action(ServerPlayer p, String key, int index) {
        var row = players.get(p.getUUID());
        if (row == null || !row.alive || !p.isAlive() || expedition) return 0;
        var s = row.coop;
        int now = ticks(p.server);
        if (key.equals("pick") && canShop(p) && s.choose(p, index)) {
            publishServices(p);
            grantInspiration(p, row);
            return 1;
        }
        if (key.equals("revive") && s.down() && now < s.until && s.revives > 0) {
            s.revives--;
            s.recover(p, now);
            refreshEventState(p);
            return 1;
        }
        if (nextWave >= 0 || !standing(p)) return error(p.createCommandSourceStack(), "请在波次中使用。");
        if (key.equals("heal") && s.medkit) {
            if (p.getHealth() >= p.getMaxHealth()) return error(p.createCommandSourceStack(), "生命已满，急救次数已保留。");
            p.heal(s.amount(Perk.MEDKIT));
            s.medkit = false;
            return 1;
        }
        if (key.equals("barrier") && s.barrier) {
            boolean gained = false;
            int points = s.amount(Perk.BARRIER);
            for (var ally : online(p.server)) {
                if (!standing(ally) || p.level() != ally.level() || p.distanceToSqr(ally) > s.supportRangeSquared()) continue;
                float added = players.get(ally.getUUID()).coop.grantShield(points);
                if (added <= 0) continue;
                gained = true;
                ally.sendSystemMessage(Component.literal("§b集体屏障 · 护盾 +" + added));
            }
            if (!gained) return error(p.createCommandSourceStack(), "范围内护盾已满，保留屏障次数。");
            s.barrier = false;
            return 1;
        }
        if (key.equals("freeze") && s.freeze) {
            String rejected = freeze.tryUse(now);
            if (rejected != null) return error(p.createCommandSourceStack(), rejected);
            s.freeze = false;
            int seconds = s.amount(Perk.FREEZE);
            freezeUntil = Math.max(freezeUntil, now + seconds * 20);
            announce(p.server, "§b时间冻结 · " + seconds + " 秒");
            return 1;
        }
        return error(p.createCommandSourceStack(), "当前没有可用的该项能力。");
    }

    private boolean standing(ServerPlayer p) {
        var row = players.get(p.getUUID());
        return row != null && row.alive && p.isAlive() && !p.isSpectator() && !row.coop.down();
    }

    private double rescueDistanceSquared(ServerPlayer target, ServerPlayer helper) {
        if (!standing(helper) || !helper.isShiftKeyDown() || target.level() != helper.level())
            return Double.POSITIVE_INFINITY;
        double distance = target.distanceToSqr(helper);
        return distance <= 6.25 && helper.hasLineOfSight(target) ? distance : Double.POSITIVE_INFINITY;
    }

    private void recoverAtTransition(MinecraftServer server, int now) {
        players.forEach((id, row) -> {
            if (!row.alive || !row.coop.queuePhaseRecovery(now)) return;
            var player = server.getPlayerList().getPlayer(id);
            if (player != null && player.isAlive()) row.coop.recover(player, now);
        });
    }

    private void rescue(MinecraftServer server, List<ServerPlayer> online, int now) {
        var downed = new LinkedHashMap<ServerPlayer, ChallengePerks>();
        for (var p : online) {
            var row = players.get(p.getUUID());
            var s = row.coop;
            if (!row.alive || !p.isAlive()) continue;
            if (!s.down()) {
                if (now % 60 == 0 && s.has(Perk.AURA))
                    for (var ally : online)
                        if (ally != p && standing(ally) && p.level() == ally.level() && p.distanceToSqr(ally) <= s.supportRangeSquared()) ally.heal(s.amount(Perk.AURA));
                continue;
            }
            downed.put(p, s);
            ChallengePerks.maintainDownedPose(p);
            p.setHealth(1);
        }
        var pairs = ChallengeRescue.tick(downed, online, ServerPlayer::getUUID, this::rescueDistanceSquared, now);
        // Matched players have already had their deadlines extended. Absent players still bleed out.
        for (var entry : players.entrySet()) {
            if (!entry.getValue().expireDowned(now)) continue;
            var player = server.getPlayerList().getPlayer(entry.getKey());
            if (player == null) continue;
            downed.remove(player);
            ChallengePerks.clearDowned(player);
            ChallengeGuns.clear(player);
            player.setGameMode(GameType.SPECTATOR);
            player.displayClientMessage(Component.literal("§c流血倒计时结束 · 已阵亡"), true);
        }
        for (var p : downed.keySet()) {
            var row = players.get(p.getUUID());
            var s = row.coop;
            var helper = pairs.get(p);
            int seconds = ChallengeHud.seconds(s.until - now, 0);
            String timer = seconds + " 秒";
            if (helper != null) {
                var other = players.get(s.helper).coop;
                int percent = s.rescuePercent(other);
                if (percent >= 100) {
                    other.saves++;
                    s.recover(p, now);
                    refreshEventState(p);
                    other.rewardRescue(s);
                    helper.displayClientMessage(Component.literal("§a已救起 " + row.name), true);
                    announce(p.server, helper.getScoreboardName() + " 救起了 " + row.name);
                    continue;
                }
                timer = "§a救援中 " + percent + "% · 流血倒计时已锁定 " + timer;
                helper.displayClientMessage(Component.literal("§a" + row.name + " · " + timer), true);
            }
            String self = "§c倒地 · " + timer + (s.revives > 0 ? " · /cs2challenge revive" : "");
            p.displayClientMessage(Component.literal(self), true);
            if (now % 10 == 0) for (var q : online) {
                if (q.level() != p.level() || downed.containsKey(q) || pairs.containsValue(q)) continue;
                String text = "§e" + row.name + " · " + Math.round(p.distanceTo(q)) + " 格 · " + timer;
                q.displayClientMessage(Component.literal(text), true);
            }
        }
    }

    private void promptReady(ServerPlayer player) {
        String action = "ready " + shopSession + " " + (wave + 1);
        player.sendSystemMessage(Component.literal("§e全员准备后 3 秒开波，未领强化默认第一项 · ")
                .append(ChallengePerks.button(ready.ready(player.getUUID()) ? "取消准备" : "准备下一波", action)));
    }

    private void openBallot(MinecraftServer server, List<ServerPlayer> online) {
        ready.open(shopSession, wave + 1);
        refreshBallot(server, online, ticks(server));
        for (var player : online) if (standing(player)) promptReady(player);
    }

    private void syncRoster(List<ServerPlayer> online) {
        var ids = new HashSet<UUID>();
        for (var p : online) if (standing(p)) ids.add(p.getUUID());
        ready.roster(ids);
    }

    private int vote(ServerPlayer player, int expectedSession, int upcoming) {
        if (!serviceActive(player)) return rejectService(player, "请在休整期间准备。");
        int now = ticks(player.server);
        var online = online(player.server);
        syncRoster(online);
        if (!ready.toggle(player.getUUID(), expectedSession, upcoming, now, nextWave))
            return rejectService(player, ready.locked() ? "开波倒计时已锁定。" : "准备操作过快或已过期。");
        refreshBallot(player.server, online, now);
        if (!ready.locked()) {
            player.sendSystemMessage(Component.literal("§a已准备 " + ready.count() + "/" + ready.total()));
            promptReady(player);
        }
        return 1;
    }

    private void refreshBallot(MinecraftServer server, List<ServerPlayer> online, int now) {
        syncRoster(online);
        int deadline = ready.deadline(now, nextWave);
        if (deadline != nextWave) {
            nextWave = deadline;
            publishShop(server, wave + 1, nextWave);
            announce(server, "§a全员已准备 · 3 秒后进入第 " + (wave + 1) + " 波");
        }
        // Mirrors are read-only for the shop. Only change scoreboard entries when the view changes.
        for (var p : online) publishServices(p);
    }

    private void syncHud(MinecraftServer server, List<ServerPlayer> online, int now) {
        var cards = new ArrayList<ChallengeHud.Member>(players.size());
        for (var entry : players.entrySet()) {
            var row = entry.getValue();
            var p = server.getPlayerList().getPlayer(entry.getKey());
            var state = row.coop;
            var status = p == null ? ChallengeHud.Status.OFFLINE
                    : !row.alive || !p.isAlive() || p.isSpectator() ? ChallengeHud.Status.SPECTATOR
                    : state.down() ? ChallengeHud.Status.DOWN : ChallengeHud.Status.ACTIVE;
            cards.add(new ChallengeHud.Member(row.name, p == null ? 0 : p.getHealth(), p == null ? 0 : p.getMaxHealth(),
                    state.shield, status, state.down() ? Math.max(0, state.until - now) : 0,
                    state.helper != null, nextWave >= 0 && ready.ready(entry.getKey()), state.styleMask()));
        }
        int left = Math.max(0, enemyCount - spawned + enemies.size());
        boolean rest = nextWave >= 0;
        boolean inRelay = !rest && (relaySpawning || left == 0 && relays.containsKey(wave) && !relayCompleted);
        String baseLabel = evacuation != 0 ? "EVACUATION" : inRelay ? "RELAY" : mode.name();
        int totalWaves = mode == Mode.ENDLESS ? 0 : rules.totalWaves(difficulty);
        var viewers = MatchFairPlay.pveHudViewers(server, SpectatorRules.Arena.CHALLENGE);
        var recipients = new ArrayList<ServerPlayer>(online.size() + viewers.size());
        recipients.addAll(online);
        for (var viewer : viewers) if (!players.containsKey(viewer.getUUID())) recipients.add(viewer);
        hud.update(server, recipients, now, baseLabel + difficulty.hudSuffix(), rest ? wave + 1 : wave, totalWaves, left,
                rest ? Math.max(0, nextWave - now) : -1, cards);
        if (boss != null && boss.isAlive()) {
            var allowed = new HashSet<ServerPlayer>(recipients);
            for (var existing : new ArrayList<>(bar.getPlayers())) {
                if (!allowed.contains(existing)) bar.removePlayer(existing);
            }
            for (var recipient : recipients) bar.addPlayer(recipient);
        }
    }

    private void tickSession(MinecraftServer server) {
        expireSeats(server);
        if (session == null || reconnect.paused()) return;
        int now = ticks(server);
        var online = online(server);
        for (var player : online) {
            var row = players.get(player.getUUID());
            if (row.alive && now % 10 == 0) {
                saturate(player);
                applyMedic(player);
            }
            if (row.checkShopItem && player.isAlive() && !player.isSpectator()) {
                row.checkShopItem = false;
                ChallengeShopItem.ensure(player);
            }
        }
        if (!expedition) {
            for (var p : online) players.get(p.getUUID()).coop.tickResistance(p, now);
            if (nextWave < 0) rescue(server, online, now);
            else if (now < nextWave) refreshBallot(server, online, now);
            syncHud(server, online, now);
        }
        var alive = online.stream().filter(this::standing).toList();
        if (alive.isEmpty() && online.stream().anyMatch(p -> {
            var s = players.get(p.getUUID()).coop;
            return s.down() && s.revives > 0 && p.isAlive();
        })) return;
        if (online.isEmpty() || alive.isEmpty() && nextWave < 0) {
            boolean missingSurvivor = players.entrySet().stream().anyMatch(entry ->
                    entry.getValue().alive && server.getPlayerList().getPlayer(entry.getKey()) == null);
            if (missingSurvivor && players.entrySet().stream().anyMatch(entry ->
                    entry.getValue().alive && reconnect.offline(entry.getKey()))) return;
            Result result = Result.teamLost(online.isEmpty(), missingSurvivor);
            end(server, result == Result.ABORTED ? "挑战中止 · 存活队员离线。" : "挑战失败 · 全队阵亡。", result);
            return;
        }
        if (expedition) {
            String result = server.getCommandStorage().get(EXPEDITION_STATUS).getString("result");
            if ("success".equals(result)) end(server, "探索完成 · 全员成功撤离。", Result.VICTORY);
            else if ("failed".equals(result)) end(server, "探索中止，请联系管理员。", Result.ABORTED);
            return;
        }
        gates.tick(now, alive, playerPoints);
        tickSupplyPoints(online, now);
        boolean stopped = worldStopped(now);
        boolean freezeTransition = stopped != worldFrozen;
        applyWorldFreeze(stopped, online);
        if (evacuation != 0) {
            if (difficulty.evacSpawnIntervalTicks() > 0 || !enemies.isEmpty() || !sporeZones.isEmpty()) {
                if (!pruneEnemies(server)) return;
                recovery.keySet().retainAll(enemies.keySet());
                contributors.keySet().retainAll(enemies.keySet());
                variants.keySet().retainAll(enemies.keySet());
                spores.keySet().retainAll(enemies.keySet());
                cloakedUntil.keySet().retainAll(enemies.keySet());
                if (difficulty.evacSpawnIntervalTicks() > 0
                        && now >= evacNextSpawn && enemies.size() < rules.limit(teamSize, wave, difficulty)) {
                    evacNextSpawn = now + difficulty.evacSpawnIntervalTicks();
                    String kind = difficulty.evacReinforcementKind(evacSpawnSeq++);
                    if (!rules.enemies().containsKey(kind)) kind = "normal";
                    spawnMob(now, pickEnemySpawn(alive), kind, true);
                }
                tickSpecial(now, server.getTickCount(), alive);
                tickSporeZones(now, alive);
                if (!tickPursuit(server, now, alive)) return;
            }
            evacuate(server, alive, now);
            return;
        }
        if (nextWave >= 0) {
            if (now >= nextWave) beginWave(server, online, now);
        } else {
            if (!pruneEnemies(server)) return;
            recovery.keySet().retainAll(enemies.keySet());
            contributors.keySet().retainAll(enemies.keySet());
            variants.keySet().retainAll(enemies.keySet());
            spores.keySet().retainAll(enemies.keySet());
            cloakedUntil.keySet().retainAll(enemies.keySet());
            if (!stopped && spawned < enemyCount && enemies.size() < rules.limit(teamSize, wave, difficulty) && now >= nextSpawn) {
                nextSpawn = now + rules.spawnInterval(teamSize, wave, difficulty);
                if (!spawnEnemy(now, alive)) {
                    end(server, "挑战中止，请联系管理员。", Result.ABORTED);
                    return;
                }
                spawned++;
            }
            tickSpecial(now, server.getTickCount(), alive);
            tickSporeZones(now, alive);
            if (!stopped) {
                if (!tickPursuit(server, now, alive)) return;
                tickBoss(now);
            }
            if (spawned == enemyCount && relays.containsKey(wave) && !relayCompleted
                    && (relaySpawning || enemies.isEmpty())) {
                if (!synchronizedRelay(server, alive, now)) return;
                if (!difficulty.relayPersistsOnLeave() && !unlock(server, Kind.RELAY, wave)) return;
                // Persistent relay stops spawning and unlocks gates, then requires clearing remaining mobs before rest.
                if (!enemies.isEmpty()) return;
            }
            if (spawned == enemyCount && enemies.isEmpty() && (!relays.containsKey(wave) || relayCompleted)) {
                completed = wave;
                board.cleared(now);
                bar.removeAllPlayers();
                for (var p : online) stripCombatEvents(p);
                supplyTicks.clear();
                pendingSpecial = 0;
                originalSpores = 0;
                if (waveReward.hasRest) rest(server, online, now);
                else if (mode == Mode.CAMPAIGN) {
                    positiveEvent = "";
                    negativeEvent = "";
                    mistUsed = false;
                    worldFrozen = false;
                    if (!unlock(server, Kind.EVACUATION, 0)) return;
                    evacuation = now + 90 * 20;
                    recoverAtTransition(server, now);
                    sporeZones.clear();
                    cloakedUntil.clear();
                    int ambush = difficulty.evacAmbushCount(teamSize);
                    if (ambush > 0) {
                        evacSpawnSeq = 0;
                        evacNextSpawn = now + difficulty.evacSpawnIntervalTicks();
                        for (int i = 0; i < ambush; i++) {
                            String kind = difficulty.evacAmbushKind(i);
                            if (!rules.enemies().containsKey(kind)) kind = "normal";
                            spawnMob(now, exits.get(i % exits.size()), kind, true);
                        }
                        announce(server, "§c最后任务 · 撤离点发现伏击感染体，刷怪点无限增援已启动！存活队员在同一撤离点 4 格内集合 5 秒");
                    } else {
                        announce(server, "§a最后任务 · 存活队员在同一撤离点 4 格内集合 5 秒");
                    }
                } else end(server, "挑战通关 · 所有波次已清除", Result.VICTORY);
                return;
            }
        }
        if (now % 20 == 0 && !freezeTransition && !relaySpawning && online.stream().noneMatch(p -> players.get(p.getUUID()).coop.down())) {
            String status = nextWave >= 0 ? "休整 " + Math.max(0, (nextWave - now + 19) / 20) + " 秒"
                    : "剩余敌人 " + (enemyCount - spawned + enemies.size()) + waveReward.progress();
            String diffPrefix = difficulty == ChallengeDifficulty.NORMAL ? "" : difficulty.badge() + " ";
            String baseText = diffPrefix + (nextWave >= 0 ? "准备第 " : "第 ") + (nextWave >= 0 ? wave + 1 : wave) + "/"
                    + (mode == Mode.ENDLESS ? "∞" : rules.totalWaves(difficulty)) + " 波 · " + status;
            for (var player : online) {
                var coop = players.get(player.getUUID()).coop;
                String suffix = "";
                if (nextWave >= 0 && coop.hasPendingOptions()) suffix = " · §e待选强化 (/cs2challenge pick)";
                else if (nextWave < 0) {
                    String ready = coop.activeSkillsSummary();
                    if (!ready.isEmpty()) suffix = " · §b技能 " + ready + " (/cs2challenge skills)";
                }
                if (nextWave < 0 && (!positiveEvent.isEmpty() || !negativeEvent.isEmpty())) {
                    if (!positiveEvent.isEmpty()) suffix += " §a" + eventLabel();
                    if (!negativeEvent.isEmpty()) suffix += " §c" + negativeEvent;
                }
                player.displayClientMessage(Component.literal(baseText + suffix), true);
            }
        }
    }

    private void beginWave(MinecraftServer server, List<ServerPlayer> online, int now) {
        ready.clear();
        wave++;
        if (!unlock(server, Kind.WAVE, wave)) return;
        boolean newStage = wave > 1 && stages.containsKey(wave);
        if (newStage && !gates.teleportOnStage()) {
            // Respawns in the activation loop already use the new stage. Survivors keep walking.
            playerPoints = stages.get(wave);
            enemyPoints = hordes.get(wave);
        }
        board.beginWave();
        waveStartedAt = now;
        campaign.reset();
        relayCompleted = false;
        relaySpawning = false;
        relayNextSpawn = relaySpawnSeq = 0;
        sporeZones.clear();
        cloakedUntil.clear();
        positiveEvent = "";
        negativeEvent = "";
        pendingSpecial = 0;
        originalSpores = 0;
        worldFrozen = false;
        freezeUntil = extra = pending = calls = 0;
        freeze.nextWave();
        enemyCount = rules.initialCount(wave, teamSize, weeklyModifier == 0, mode == Mode.ENDLESS, difficulty);
        spawned = 0;
        nextSpawn = now;
        nextWave = -1;
        publishShop(server, 0, 0);
        for (var player : online) {
            setScore(server, player, ChallengeServices.OBJECTIVE, 0);
            player.closeContainer();
            var row = players.get(player.getUUID());
            row.joinedWave = wave;
            if (row.inspirationPending) {
                // Resolve both offers before begin resets charges for the new wave.
                row.inspirationPending = false;
                row.coop.choose(player, 1);
                row.coop.prepareOffer(inspirationRandom(), teamSize == 1);
            }
            row.coop.begin(player, true, wave);
            if (player.isAlive() && !players.get(player.getUUID()).alive) activate(player);
        }
        // A paid or free choice cannot be carried into another rest by logging out.
        for (var member : players.entrySet()) {
            if (server.getPlayerList().getPlayer(member.getKey()) != null) continue;
            var row = member.getValue();
            row.coop.claim(1);
            if (row.inspirationPending) {
                row.inspirationPending = false;
                row.coop.prepareOffer(inspirationRandom(), teamSize == 1);
                row.coop.claim(1);
            }
        }
        if (newStage && gates.teleportOnStage()) {
            playerPoints = stages.get(wave);
            enemyPoints = hordes.get(wave);
            int i = 0;
            for (var p : online) if (standing(p)) playerPoints.get(i++ % playerPoints.size()).teleport(p);
            announce(server, "§a新区域开放 · 小队已抵达下一阶段");
        } else if (newStage) {
            announce(server, "§a新防线启用 · 复活点与刷怪点已切换，请徒步前往");
        }
        rollEvent(server, online);
        // Freeze after all opening modifiers. Later addMinions calls only change the combat total.
        waveReward = new WaveReward(wave, enemyCount, rules.waveReward(wave, difficulty), "双倍积分".equals(positiveEvent),
                mode == Mode.ENDLESS || wave < rules.totalWaves(difficulty));
        String diffTag = difficulty == ChallengeDifficulty.NORMAL ? "" : " · " + difficulty.badge();
        announce(server, "第 " + wave + "/" + (mode == Mode.ENDLESS ? "∞" : rules.totalWaves(difficulty)) + " 波" + diffTag);
    }

    // A new ledger belongs to one wave of one run. Both kills and payouts are idempotent by UUID.
    static final class WaveReward {
        private final int initial, base, regular, cap;
        private final boolean hasRest;
        private final Set<UUID> originals = new HashSet<>();
        private final Set<UUID> credited = new HashSet<>();
        private final Set<UUID> paid = new HashSet<>();
        private boolean assisted;

        WaveReward(int wave, int initial, int base, boolean doubled, boolean hasRest) {
            this.initial = initial;
            this.base = base;
            this.regular = doubled ? 2 * base : base;
            this.hasRest = hasRest;
            cap = wave < 3 ? 100 : wave < 5 ? 60 : wave < 8 ? 40 : 20;
        }

        void spawned(UUID enemy, boolean reinforcement) {
            if (!reinforcement) originals.add(enemy);
        }

        boolean defeated(UUID enemy) {
            return originals.contains(enemy) && credited.add(enemy);
        }

        int bounty() {
            return !credited.isEmpty() && credited.size() <= BOUNTY_CAP / BOUNTY_EACH ? BOUNTY_EACH : 0;
        }

        boolean markAssisted() {
            if (assisted) return false;
            assisted = true;
            return true;
        }

        int shared() {
            if (!hasRest || initial <= 0 || originals.size() > initial) return 0;
            return assisted ? (int) ((long) base * credited.size() / (2L * initial))
                    : (int) ((long) cap * credited.size() / initial);
        }

        int common() {
            return hasRest ? shared() + (assisted ? 0 : regular) : 0;
        }

        int claim(UUID member, ChallengePerks perks) {
            if (!hasRest || !paid.add(member)) return 0;
            // Neither bonuses nor doubling apply to the shared amount.
            return assisted ? shared() : addCredits(perks.reward(regular), shared());
        }

        static int addCredits(int balance, int grant) {
            return (int) Math.min(Integer.MAX_VALUE, (long) balance + grant);
        }

        String progress() {
            if (!hasRest) return "";
            return " · " + (assisted ? "补偿" : "共享") + " " + credited.size() + "/" + initial + " 暂存 +" + shared();
        }

        String summary() {
            return assisted ? "异常清波 · 每人补偿 +" + shared()
                    : "已清除 · 每人过波 +" + regular + " · 共享击败 +" + shared();
        }
    }

    private void lostLiveEnemy(MinecraftServer server, String reason) {
        ranked = false;
        if (waveReward.markAssisted())
            announce(server, "§e" + reason + "，不计击败，本局不入榜。"
                    + (waveReward.hasRest ? "进入休整时仅按进度补偿，最多为基础分的一半。" : ""));
    }

    private void rest(MinecraftServer server, List<ServerPlayer> online, int now) {
        RoundBloodDecals.boundary(server, "CHALLENGE", online);
        sporeZones.clear();
        cloakedUntil.clear();
        supplyTicks.clear();
        worldFrozen = false;
        boolean inspired = "灵感迸发".equals(positiveEvent);
        boolean perkWave = wave % 2 == 0;
        nextWave = now + (perkWave ? difficulty.perkRestTicks(rules.perkRestTicks())
                : difficulty.restTicks(rules.restTicks()));
        publishShop(server, wave + 1, nextWave);
        if (waveReward.initial <= 0 || waveReward.originals.size() != waveReward.initial)
            Cs2FairPlay.LOGGER.warn("Challenge wave {} registered {} original enemies, expected {}",
                    wave, waveReward.originals.size(), waveReward.initial);
        int reward = waveReward.common();
        for (var member : players.entrySet()) {
            var entry = member.getValue();
            var holder = ScoreHolder.forNameOnly(entry.name);
            int balance = score(server, holder, "cs2_pve_credit");
            int grant = waveReward.claim(member.getKey(), entry.coop);
            if (grant == 0) continue;
            var p = server.getPlayerList().getPlayer(member.getKey());
            if (p != null && grant > reward)
                p.sendSystemMessage(Component.literal("§6强化额外积分 +" + (grant - reward)));
            setScore(server, holder, "cs2_pve_credit", WaveReward.addCredits(balance, grant));
        }
        for (var player : online) {
            if (player.isAlive() && !players.get(player.getUUID()).alive) activate(player);
        }
        recoverAtTransition(server, now);
        if (inspired) {
            for (var member : players.entrySet()) {
                if (server.getPlayerList().getPlayer(member.getKey()) != null) continue;
                var row = member.getValue();
                if (row.coop.hasPendingOptions()) row.inspirationPending = true;
                else row.coop.prepareOffer(inspirationRandom(), teamSize == 1);
            }
        }
        for (var p : online) {
            var row = players.get(p.getUUID());
            var s = row.coop;
            boolean solo = teamSize == 1;
            var rng = mode == Mode.WEEKLY ? new java.util.Random(weeklySeed + wave) : random;
            if (perkWave) s.offer(p, rng, solo);
            if (inspired) {
                if (s.hasPendingOptions()) {
                    row.inspirationPending = true;
                    p.sendSystemMessage(Component.literal("§6灵感迸发 · 选完本次强化后，将再获得一次免费额外强化抽选"));
                } else if (s.canUpgrade(solo)) {
                    s.offer(p, inspirationRandom(), solo);
                    p.sendSystemMessage(Component.literal("§6灵感迸发 · 获得一次免费额外强化抽选"));
                } else {
                    p.sendSystemMessage(Component.literal("§e灵感迸发 · 已没有可继续升级的强化。"));
                }
            }
            publishServices(p);
        }
        positiveEvent = "";
        negativeEvent = "";
        openBallot(server, online);
        announce(server, "第 " + wave + " 波" + waveReward.summary() + " · /cs2challenge shop"
                + (perkWave ? " · /cs2challenge pick" : ""));
    }

    private boolean champion(Zombie mob) {
        return mob == boss || "elite".equals(variants.get(mob.getUUID()));
    }

    private boolean pruneEnemies(MinecraftServer server) {
        var iterator = enemies.values().iterator();
        while (iterator.hasNext()) {
            var mob = iterator.next();
            if (mob.isAlive()) continue;
            // Chunk unload marks a living entity as removed. It isn't a kill.
            if (mob.getHealth() > 0) {
                Cs2FairPlay.LOGGER.warn("Challenge wave {} lost live mob {} at {} ({})",
                        wave, mob.getUUID(), mob.blockPosition(), mob.getRemovalReason());
                if (evacuation == 0) {
                    if (champion(mob)) {
                        end(server, "精英或首领异常离场，挑战中止。", Result.ABORTED);
                        return false;
                    }
                    lostLiveEnemy(server, "敌人异常离场");
                }
            }
            iterator.remove();
        }
        return true;
    }

    private boolean tickPursuit(MinecraftServer server, int now, List<ServerPlayer> alive) {
        var iterator = enemies.values().iterator();
        while (iterator.hasNext()) {
            var mob = iterator.next();
            var watch = recovery.computeIfAbsent(mob.getUUID(), id -> new ChallengeRecovery());
            var caster = spores.get(mob.getUUID());
            boolean paused = mob.isNoAi() || caster != null && caster.holding()
                    || mob == boss && (bossStrike != null || chargeUntil != 0 || now < lockUntil);
            var action = watch.tick(mob, alive, enemyPoints, now, paused, champion(mob), mode == Mode.CAMPAIGN);
            if (paused) continue;
            switch (action) {
                case HINT -> announce(server, "§e敌人长时间未移动 · " + mob.blockPosition().toShortString());
                case RELOCATE -> Cs2FairPlay.debug("Relocated stuck enemy {}", mob.getUUID());
                case DISCARD -> {
                    Cs2FairPlay.LOGGER.warn("Challenge wave {} discarded unreachable {} at {}",
                            wave, mob.getUUID(), mob.blockPosition());
                    if (evacuation == 0) lostLiveEnemy(server, "敌人异常离场");
                    mob.discard();
                    iterator.remove();
                    continue;
                }
                case ABORT -> {
                    Cs2FairPlay.LOGGER.warn("Challenge wave {} still blocked by {} at {}",
                            wave, mob.getUUID(), mob.blockPosition());
                    end(server, "敌人持续受困，挑战中止。", Result.ABORTED);
                    return false;
                }
                default -> { }
            }
            if (now % 10 == 0 || mob.tickCount == 0) mob.setTarget(watch.target(mob, alive, now));
            pursueNearby(mob, alive);
        }
        return true;
    }

    // A moving player can leave the last path node before the vanilla melee goal repaths.
    // Stagger short path refreshes and keep vanilla collision, reach and attack cooldowns.
    private static void pursueNearby(Zombie enemy, List<ServerPlayer> alive) {
        if ((enemy.tickCount + enemy.getId()) % 3 != 0) return;
        if (!(enemy.getTarget() instanceof ServerPlayer player) || !alive.contains(player)
                || player.level() != enemy.level() || enemy.distanceToSqr(player) > 36
                || enemy.isWithinMeleeAttackRange(player)) return;
        var navigation = enemy.getNavigation();
        if (!navigation.isDone() && player.blockPosition().equals(navigation.getTargetPos())) return;
        if (!enemy.hasLineOfSight(player)) return;
        // moveTo(entity, speed) accepts a one-block gap, leaving a fleeing target out of reach.
        var path = navigation.createPath(player.blockPosition(), 0);
        if (path != null) navigation.moveTo(path, 1.0);
    }

    private final Map<UUID, ChallengeSpore> spores = new LinkedHashMap<>();
    private int extra, pending, calls;
    private final Map<UUID, String> variants = new LinkedHashMap<>();
    private void tickSpecial(int now, int serverTick, List<ServerPlayer> alive) {
        // Screamer reinforcements can append to enemies immediately during relay defense and evacuation.
        for (var mob : List.copyOf(enemies.values())) {
            String type = variants.get(mob.getUUID());
            if (type == null || mob == boss || "elite".equals(type)) continue;
            boolean frozen = worldFrozen || now < freezeUntil;
            var hints = mob.getPersistentData();
            if (hints.getBoolean("Cs2CoopFrozen") != frozen) hints.putBoolean("Cs2CoopFrozen", frozen);
            var caster = spores.get(mob.getUUID());
            if (caster != null) {
                if (worldFrozen) caster.stopCastingClock(alive);
                else caster.tick(now, alive, frozen);
                var impact = caster.pollImpact();
                if (impact != null && difficulty.sporeZoneTicks() > 0) {
                    var level = (net.minecraft.server.level.ServerLevel) mob.level();
                    var ground = ChallengeSporeZone.snapToGround(level, impact);
                    if (sporeZones.size() >= ChallengeSporeZone.MAX_ACTIVE) sporeZones.removeFirst();
                    sporeZones.add(new ChallengeSporeZone(level, ground, difficulty.sporeZoneRadius(),
                            now, difficulty.sporeZoneTicks(), (float) enemyAttack(difficulty.sporeZoneDamagePerHalfSec())));
                }
                if (hints.getBoolean("Cs2CoopCasting") != caster.casting())
                    hints.putBoolean("Cs2CoopCasting", caster.casting());
                continue;
            }
            if (mob.isNoAi() != frozen) mob.setNoAi(frozen);
            if (frozen) continue;
            if ("shade".equals(type) && difficulty.shadeAuraIntervalTicks() > 0
                    && mob.tickCount >= 40 && (now + mob.getId()) % difficulty.shadeAuraIntervalTicks() == 0) {
                double rSq = difficulty.shadeAuraRadius() * difficulty.shadeAuraRadius();
                int expire = now + difficulty.shadeAuraDurationTicks();
                boolean cloakedAny = false;
                for (var other : enemies.values()) {
                    if (other == mob || other == boss || "elite".equals(variants.get(other.getUUID()))
                            || other.level() != mob.level()) continue;
                    if (other.distanceToSqr(mob) <= rSq) {
                        cloakedUntil.merge(other.getUUID(), expire, Math::max);
                        cloakedAny = true;
                    }
                }
                if (cloakedAny) {
                    hints.putInt("Cs2CoopPulseUntil", reconnect.serverDeadline(now + 16, serverTick));
                    ((net.minecraft.server.level.ServerLevel) mob.level()).sendParticles(
                            ParticleTypes.SQUID_INK, mob.getX(), mob.getY() + 1.0, mob.getZ(),
                            10, difficulty.shadeAuraRadius() * 0.4, 0.4, difficulty.shadeAuraRadius() * 0.4, 0.02);
                }
            }
            if (now % 10 == 0) {
                int cloakExpiry = cloakedUntil.getOrDefault(mob.getUUID(), 0);
                if (cloakExpiry > 0 && cloakExpiry <= now) cloakedUntil.remove(mob.getUUID());
                boolean cloakActive = "shade".equals(type) || cloakExpiry > now
                        || "迷雾".equals(negativeEvent) && ChallengeDifficulty.isRegular(type);
                boolean shouldHide = cloakActive && alive.stream()
                        .noneMatch(p -> p.level() == mob.level() && p.distanceToSqr(mob) < 36);
                if (mob.isInvisible() != shouldHide) mob.setInvisible(shouldHide);
            }
            if ("healer".equals(type) && now % 60 == 0) {
                boolean healed = false;
                for (var other : enemies.values()) {
                    if (other != mob && other != boss && other.distanceToSqr(mob) < 36 && mob.hasLineOfSight(other)) {
                        float before = other.getHealth();
                        other.heal(2);
                        healed |= other.getHealth() > before;
                    }
                }
                if (healed) hints.putInt("Cs2CoopPulseUntil", reconnect.serverDeadline(now + 16, serverTick));
                ((net.minecraft.server.level.ServerLevel) mob.level()).sendParticles(
                        ParticleTypes.HEART, mob.getX(), mob.getY()+2, mob.getZ(), 2, 0.2, 0.2, 0.2, 0);
            }
            if ("screamer".equals(type) && !relayCompleted && mob.tickCount >= 80
                    && !hints.getBoolean("Cs2CoopShouted") && calls < (difficulty == ChallengeDifficulty.HELL ? 3 : 2)) {
                hints.putBoolean("Cs2CoopShouted", true);
                calls++;
                int count = difficulty == ChallengeDifficulty.HELL ? 3 : 2;
                boolean spawnedReinforcement = false;
                if (evacuation != 0 || relaySpawning || relayCompleted) {
                    int cap = rules.limit(teamSize, wave, difficulty);
                    for (int i = 0; i < count && enemies.size() < cap; i++) {
                        spawnedReinforcement |= spawnMob(now, pickEnemySpawn(alive), "normal", true);
                    }
                } else {
                    int before = extra;
                    addMinions(count);
                    spawnedReinforcement = extra > before;
                }
                if (spawnedReinforcement) {
                    hints.putInt("Cs2CoopPulseUntil", reconnect.serverDeadline(now + 16, serverTick));
                    announce(mob.getServer(), "§c尖啸者呼叫了增援");
                }
            }
        }
    }

    private void tickSporeZones(int now, List<ServerPlayer> alive) {
        if (sporeZones.isEmpty()) return;
        sporeZones.removeIf(zone -> zone.expired(now));
        for (var zone : sporeZones) zone.tick(now, alive);
    }

    private void addMinions(int count) {
        int allowed = Math.min(count, rules.reinforcementRoom(wave, teamSize, extra, bossPhase == 0, difficulty));
        extra += allowed;
        enemyCount += allowed;
        pending += allowed;
    }

    // An empty modifier list falls back to item defaults in NeoForge. Keep the visual
    // gear, but let the per-wave armor curve specify the entire defensive attribute.
    private static ItemStack cosmeticArmor(net.minecraft.world.item.Item item, EquipmentSlot slot) {
        var stack = new ItemStack(item);
        var modifier = new net.minecraft.world.entity.ai.attributes.AttributeModifier(
                ResourceLocation.fromNamespaceAndPath("cs2", "challenge_visual_" + slot.getName()), 0,
                net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.ADD_VALUE);
        stack.set(DataComponents.ATTRIBUTE_MODIFIERS,
                net.minecraft.world.item.component.ItemAttributeModifiers.EMPTY.withModifierAdded(
                        Attributes.ARMOR, modifier, net.minecraft.world.entity.EquipmentSlotGroup.bySlot(slot)));
        return stack;
    }

    private Spawn pickEnemySpawn(List<ServerPlayer> alive) {
        if (mode == Mode.CAMPAIGN || alive.isEmpty() || enemyPoints.size() <= 4) {
            return enemyPoints.get((spawned + wave - 1) % enemyPoints.size());
        }
        // On large multi-zone maps in non-campaign modes, prefer spawn points near active players so mobs don't stall across the map.
        var inBand = new ArrayList<Spawn>();
        for (var point : enemyPoints) {
            double minDistSqr = Double.POSITIVE_INFINITY;
            for (var player : alive) {
                if (player.level() != point.level()) continue;
                minDistSqr = Math.min(minDistSqr, point.position().distanceToSqr(player.position()));
            }
            if (ChallengeRecovery.inSpawnBand(minDistSqr)) inBand.add(point);
        }
        if (!inBand.isEmpty()) {
            return inBand.get((spawned + wave - 1) % inBand.size());
        }
        var nearest = enemyPoints.stream()
                .sorted(java.util.Comparator.comparingDouble(point -> alive.stream()
                        .filter(p -> p.level() == point.level())
                        .mapToDouble(p -> point.position().distanceToSqr(p.position()))
                        .min().orElse(Double.POSITIVE_INFINITY)))
                .limit(4).toList();
        return nearest.get((spawned + wave - 1) % nearest.size());
    }

    private boolean spawnEnemy(int now, List<ServerPlayer> alive) {
        var point = pickEnemySpawn(alive);
        boolean reinforcement = pending > 0;
        String kind;
        if (reinforcement) {
            pending--;
            kind = "normal";
        } else if (ChallengeDifficulty.isIntruderSlot(enemyCount - spawned, pendingSpecial)) {
            // Append extras after the authored roster. In particular, index zero may be a required boss.
            pendingSpecial--;
            kind = difficulty.intruderKind(rules, wave, originalSpores, random);
        } else {
            kind = rules.enemyKindFor(wave, spawned - extra, difficulty);
        }
        if ("spore".equals(kind)) originalSpores++;
        return spawnMob(now, point, kind, reinforcement);
    }

    private boolean spawnMob(int now, Spawn point, String kind, boolean reinforcement) {
        var stats = rules.enemies().get(kind);
        if (stats == null) stats = rules.enemies().get("normal");
        boolean champion = kind.equals("elite") || kind.equals("boss");
        boolean heavy = kind.equals("heavy");
        Zombie spawn = champion || heavy ? EntityType.HUSK.create(point.level()) : EntityType.ZOMBIE.create(point.level());
        if (spawn == null) return false;
        double hp = rules.hp(kind, wave, teamSize, weeklyModifier == 2, mode == Mode.ENDLESS, difficulty);
        if ("急行潮".equals(negativeEvent)) hp *= 0.8;
        spawn.moveTo(point.position().x, point.position().y, point.position().z, point.yaw(), point.pitch());
        spawn.getAttribute(Attributes.MAX_HEALTH).setBaseValue(hp);
        spawn.getAttribute(Attributes.FOLLOW_RANGE).setBaseValue(160.0);
        boolean ranged = kind.equals("spore");
        spawn.getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(ranged ? 0 : enemyAttack(rules.attackAt(stats.damage(), wave, difficulty)));
        double speed = stats.speed() * difficulty.speedScale() * ("急行潮".equals(negativeEvent) ? 1.1 : 1.0);
        spawn.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(Math.min(0.6, speed));
        spawn.setHealth((float) hp);
        spawn.setPersistenceRequired();
        spawn.setCanPickUpLoot(false);
        spawn.setBaby(false);
        spawn.getPersistentData().putUUID(SESSION_TAG, session);
        // Optional appearance mod reads these hints without a compile-time dependency.
        spawn.getPersistentData().putString("Cs2CoopVariant", kind);
        spawn.getPersistentData().putBoolean("Cs2CoopFrozen", false);
        if (ranged) spawn.getPersistentData().putBoolean("Cs2CoopCasting", false);
        spawn.setItemSlot(EquipmentSlot.HEAD, cosmeticArmor(heavy ? Items.IRON_HELMET : Items.CHAINMAIL_HELMET, EquipmentSlot.HEAD));
        if (heavy) spawn.setItemSlot(EquipmentSlot.CHEST, cosmeticArmor(Items.IRON_CHESTPLATE, EquipmentSlot.CHEST));
        spawn.getAttribute(Attributes.ARMOR).setBaseValue(stats.armor().at(wave));
        int resistance = difficulty.effectiveResistance(kind, rules.resistance(kind, wave, teamSize), "皮肤硬化".equals(negativeEvent));
        if (resistance > 0) spawn.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE,
                MobEffectInstance.INFINITE_DURATION, Math.min(4, resistance) - 1, false, false));
        if (champion) {
            spawn.setCustomName(Component.literal(kind.equals("boss") ? "封锁区守卫" : "精英重装感染体"));
            spawn.setCustomNameVisible(true);
        }
        String label = switch (kind) {
            case "screamer" -> "尖啸者";
            case "healer" -> "医疗感染体";
            case "splitter" -> "分裂者";
            case "shade" -> "隐匿者";
            case "spore" -> "§b荧光孢子体";
            default -> "";
        };
        if (!label.isEmpty()) spawn.setCustomName(Component.literal(label));
        if (!point.level().addFreshEntity(spawn)) return false;
        if (waveReward != null) waveReward.spawned(spawn.getUUID(), reinforcement);
        if (ranged) spores.put(spawn.getUUID(), new ChallengeSpore(spawn, (float) enemyAttack(stats.damage())));
        variants.put(spawn.getUUID(), kind);
        enemies.put(spawn.getUUID(), spawn);
        if (kind.equals("boss")) {
            nextAttackCharges = false;
            bossVulnerableUntil = 0;
            boss = spawn;
            bossPhase = lockUntil = 0;
            bar.setName(Component.literal("封锁区守卫"));
            bar.setProgress(1);
            online(point.level().getServer()).forEach(bar::addPlayer);
            bossReadyTick = now + difficulty.scaledBossCooldown(80);
        }
        return true;
    }

    private void tickBoss(int now) {
        if (boss == null || !boss.isAlive() || boss.isRemoved()) {
            if (boss != null) bar.removeAllPlayers();
            boss = null;
            chargeDirection = null;
            bossStrike = null;
            chargeUntil = 0;
            return;
        }
        updateBoss(now);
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
                        player.hurt(level.damageSources().mobAttack(boss), (float) enemyAttack(rules.attackAt(8, wave, difficulty)));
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
                player.hurt(level.damageSources().mobAttack(boss), (float) enemyAttack(rules.attackAt(8, wave, difficulty)));
            }
        }
        finishBossAttack(now);
    }

    private void finishBossAttack(int now) {
        bossStrike = null;
        chargeDirection = null;
        chargeUntil = 0;
        chargeHits.clear();
        bossReadyTick = now + difficulty.scaledBossCooldown(bossPhase == 3 ? 45 : bossPhase == 2 ? 75 : 110);
        bossVulnerableUntil = now + 40;
    }

    // Older HE sources only carried the direct thrower. A projectile's owner still takes precedence.
    static Entity damageAttacker(net.minecraft.world.damagesource.DamageSource source) {
        Entity cause = source.getEntity();
        return cause != null ? cause : source.getDirectEntity();
    }

    static boolean friendlyFire(UUID victim, UUID attackingPlayer) {
        return attackingPlayer != null && !attackingPlayer.equals(victim);
    }

    private static void recordDamage(LivingDamageEvent.Post event) {
        var target = event.getEntity();
        if (!(damageAttacker(event.getSource()) instanceof ServerPlayer player) || event.getNewDamage() <= 0
                || target.getServer() == null) return;
        var run = game(target.getServer());
        var entry = run.players.get(player.getUUID());
        if (entry == null || !run.enemies.containsKey(target.getUUID())) return;
        run.contributors.computeIfAbsent(target.getUUID(), ignored -> new HashSet<>()).add(player.getUUID());
        // This is post-mitigation damage to a registered enemy. The drops callback records only the kill.
        if (KillFeedHandler.isHighExplosiveDamage(event.getSource()))
            entry.weapons.hit(event.getSource(), null, event.getNewDamage());
        if (target == run.boss) entry.bossDamage += event.getNewDamage();
    }

    static WeaponStats weaponStats(ServerPlayer player) {
        var entry = game(player.getServer()).players.get(player.getUUID());
        return entry != null && entry.alive ? entry.weapons : null;
    }

    private static void death(LivingDeathEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        var run = game(player.server);
        var entry = run.players.get(player.getUUID());
        if (entry == null || !hasReturn(player)) return;
        // After down/revive effects, before Corpse's LOWEST listener and vanilla dropAll.
        // Preserve this player's loadout without changing the world's keepInventory rule.
        event.setCanceled(true);
        player.setHealth(1);
        player.clearFire();
        player.resetFallDistance();
        if (entry.markDead()) {
            if (run.expedition) {
                var message = KillFeedHandler.pveDeath(player, event.getSource());
                if (message != null) for (var member : run.online(player.server)) member.sendSystemMessage(message);
            }
            stripCombatEvents(player);
            run.supplyTicks.remove(player.getUUID());
            ChallengePerks.clearDowned(player);
            ChallengeGuns.clear(player);
            run.respawn(player);
        }
    }

    private static void playerDrops(LivingDropsEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && hasReturn(player)) {
            event.getDrops().clear();
            event.setCanceled(true);
        }
    }

    private static void drops(LivingDropsEvent event) {
        var entity = event.getEntity();
        var data = entity.getPersistentData();
        if (!data.hasUUID(SESSION_TAG)) return;
        event.setCanceled(true);
        var server = entity.getServer();
        if (server == null || entity.isAlive()) return;
        var mode = game(server);
        UUID id = entity.getUUID();
        if (!data.getUUID(SESSION_TAG).equals(mode.session) || mode.enemies.get(id) != entity) return;
        String kind = mode.variants.remove(id);
        if (kind == null) return; // This death has already been processed.
        if ("splitter".equals(kind)) {
            int now = mode.ticks(server);
            if (mode.worldStopped(now)) {
                mode.addMinions(2);
            } else if (mode.evacuation != 0 || mode.relaySpawning || mode.relayCompleted) {
                int cap = mode.rules.limit(mode.teamSize, mode.wave, mode.difficulty);
                var alive = mode.online(server).stream().filter(mode::standing).toList();
                for (int i = 0; i < 2 && mode.enemies.size() < cap; i++) {
                    mode.spawnMob(now, mode.pickEnemySpawn(alive), "normal", true);
                }
            } else {
                mode.addMinions(2);
            }
        }
        if (!(damageAttacker(event.getSource()) instanceof ServerPlayer killer)) return;
        var entry = mode.players.get(killer.getUUID());
        if (entry == null) return;
        if (entry.creditKill(id, mode.waveReward)) mode.awardBounty(server);
        mode.board.defeated(id);
        mode.teamKills++;
        if (mode.teamKills % 4 == 0 || mode.teamKills % 5 == 0) {
            for (var ally : mode.online(server)) {
                if (mode.standing(ally)) mode.players.get(ally.getUUID()).coop.onTeamKill(ally, mode.teamKills);
            }
        }
        entry.weapons.kill(event.getSource(), null);
        var contributors = mode.contributors.remove(id);
        if (contributors != null) {
            for (var player : contributors) {
                var assists = mode.players.get(player);
                if (assists != null && assists != entry) assists.assists++;
            }
        }
    }

    private static void onEntityJoin(EntityJoinLevelEvent event) {
        if (!event.getEntity().getPersistentData().hasUUID(SESSION_TAG)
                || !(event.getLevel() instanceof net.minecraft.server.level.ServerLevel level)) return;
        UUID owner = event.getEntity().getPersistentData().getUUID(SESSION_TAG);
        // A reloaded copy is no longer the live instance tracked by its wave.
        if (event.loadedFromDisk() || !owner.equals(game(level.getServer()).session)) event.setCanceled(true);
    }

    private static void onToss(ItemTossEvent event) {
        if (event.getPlayer() instanceof ServerPlayer player && player.hasData(RETURN_STATE)) {
            event.setCanceled(true);
            var stack = event.getEntity().getItem();
            if (ChallengeShopItem.matches(stack)) {
                // A left-click outside clears the cursor *after* ItemTossEvent.
                var row = game(player.server).players.get(player.getUUID());
                if (row != null) row.checkShopItem = true;
            } else player.getInventory().add(stack);
        }
    }

    private static boolean teamDisabled(ChallengeMode mode, Entity attacker) {
        return attacker instanceof ServerPlayer p && mode.players.containsKey(p.getUUID()) && !mode.standing(p);
    }

    private boolean blockDamage(ServerPlayer victim, LivingIncomingDamageEvent event) {
        var s = players.get(victim.getUUID()).coop;
        int now = ticks(victim.server);
        if (event.getSource().is(net.minecraft.tags.DamageTypeTags.BYPASSES_INVULNERABILITY)) return false;
        if (s.down() || s.protectedUntil > now || nextWave >= 0) return true;
        float absorbed = Math.min(event.getAmount(), s.shield);
        s.shield -= absorbed;
        event.setAmount(event.getAmount() - absorbed);
        return event.getAmount() <= 0;
    }

    private static void protectArena(LivingIncomingDamageEvent event) {
        Entity victim = event.getEntity();
        var server = victim.getServer();
        if (server == null) return;
        var mode = game(server);
        if (mode.session == null) return;
        Entity attacker = damageAttacker(event.getSource());
        var caster = attacker == null ? null : mode.spores.get(attacker.getUUID());
        if (caster != null) {
            // Suppress vanilla melee during navigation, cap difficulty scaling before shields.
            if (!event.getSource().is(net.minecraft.world.damagesource.DamageTypes.MOB_PROJECTILE)) {
                event.setCanceled(true);
                return;
            }
            event.setAmount(Math.min(event.getAmount(), caster.damage));
        }
        if (mode.worldFrozen && attacker != null && mode.enemies.get(attacker.getUUID()) == attacker
                && event.getSource().getDirectEntity() == attacker
                && !event.getSource().is(net.minecraft.world.damagesource.DamageTypes.MOB_PROJECTILE)) {
            event.setCanceled(true);
            return;
        }
        if (teamDisabled(mode, attacker) || victim instanceof ServerPlayer p && mode.players.containsKey(p.getUUID())
                && (friendlyFire(p.getUUID(), attacker instanceof ServerPlayer other ? other.getUUID() : null)
                    || !mode.expedition && mode.blockDamage(p, event))) {
            event.setCanceled(true);
            return;
        }
        boolean enemyVictim = mode.enemies.containsKey(victim.getUUID());
        boolean teamVictim = mode.players.containsKey(victim.getUUID());
        boolean playerAttacker = attacker instanceof ServerPlayer;
        boolean teamAttacker = playerAttacker && mode.players.containsKey(attacker.getUUID());
        boolean enemyAttacker = attacker != null && mode.enemies.containsKey(attacker.getUUID());
        if (enemyVictim && (mode.reconnect.paused() || playerAttacker && !teamAttacker)
                || victim instanceof ServerPlayer && !teamVictim && (teamAttacker || enemyAttacker)
                || teamVictim && mode.nextWave >= 0) {
            event.setCanceled(true);
        } else {
            if (enemyVictim && teamAttacker && "火力激励".equals(mode.positiveEvent)
                    && KillFeedHandler.resolveGunId(event.getSource(), null) != null) {
                event.setAmount(event.getAmount() * 1.10f);
            }
            if (victim == mode.boss && teamAttacker && mode.ticks(server) < mode.bossVulnerableUntil) {
                event.setAmount(event.getAmount() * 1.35f);
            }
        }
    }

    private boolean serviceActive(ServerPlayer player) {
        if (player == null || !canShop(player) || !standing(player)) return false;
        var server = player.server;
        return player == server.getPlayerList().getPlayer(player.getUUID())
                && score(server, STATE, "cs2_state") == PHASE && score(server, player, "cs2_pve") == 1
                && score(server, SHOP, "cs2_pve") == 1 && shopSession > 0
                && score(server, SHOP_SESSION, "cs2_pve") == shopSession
                && score(server, SHOP_WAVE, "cs2_pve") == wave + 1
                && score(server, SHOP_END, "cs2_pve") == reconnect.serverDeadline(nextWave, server.getTickCount());
    }

    private void publishServices(ServerPlayer player) {
        var row = players.get(player.getUUID());
        int flags = serviceActive(player)
                ? row.services.status(wave + 1, mode == Mode.WEEKLY, teamSize == 1, row.coop) : 0;
        if (flags != 0) {
            if (score(player.server, player, "cs2_pve_armor") >= 1) flags |= ChallengeServices.ARMOR_UPGRADED;
            if (row.coop.giftRefund(100) > 0) flags |= 1 << 18;
            if (ready.ready(player.getUUID())) flags |= 1 << 19;
            flags |= (ready.count() << 20) | (ready.total() << 23);
            if (ready.locked()) flags |= 1 << 26;
        }
        if (score(player.server, player, ChallengeServices.OBJECTIVE) != flags)
            setScore(player.server, player, ChallengeServices.OBJECTIVE, flags);
    }

    private static int rejectService(ServerPlayer payer, String reason) {
        // Shop commands suppress command output. Tell the payer directly.
        payer.sendSystemMessage(Component.literal("§e" + reason));
        return 0;
    }

    private int extraOffer(ServerPlayer player) {
        if (!serviceActive(player)) return rejectService(player, "请在挑战休整时购买额外强化抽选。");
        var row = players.get(player.getUUID());
        int balance = score(player.server, player, "cs2_pve_credit");
        long seed = mode == Mode.WEEKLY ? weeklySeed :
                session.getLeastSignificantBits() ^ player.getUUID().getMostSignificantBits();
        var reason = row.services.extra(wave + 1, mode == Mode.WEEKLY, teamSize == 1, row.coop, balance, seed);
        if (reason != null) return rejectService(player, reason);
        int remaining = balance - ChallengeServices.EXTRA_PRICE;
        setScore(player.server, player, "cs2_pve_credit", remaining);
        publishServices(player);
        player.sendSystemMessage(Component.literal("额外强化抽选 · 可选一项 · 剩余 " + remaining + " 积分"));
        row.coop.reopenOffer(player);
        return 1;
    }

    private int reroll(ServerPlayer player) {
        if (!serviceActive(player)) return rejectService(player, "请在挑战休整时重抽强化。");
        var row = players.get(player.getUUID());
        int balance = score(player.server, player, "cs2_pve_credit");
        long seed = session.getMostSignificantBits() ^ player.getUUID().getLeastSignificantBits() ^ (long) wave;
        var reason = row.services.reroll(wave + 1, mode == Mode.WEEKLY, teamSize == 1, row.coop, balance, seed);
        if (reason != null) return rejectService(player, reason);
        int remaining = balance - ChallengeServices.REROLL_PRICE;
        setScore(player.server, player, "cs2_pve_credit", remaining);
        publishServices(player);
        player.sendSystemMessage(Component.literal("强化已重抽 · 仍可选一项 · 剩余 " + remaining + " 积分"));
        row.coop.reopenOffer(player);
        return 1;
    }

    private int buySupply(ServerPlayer payer, Service service, UUID targetId) {
        var target = payer.server.getPlayerList().getPlayer(targetId);
        if (!serviceActive(payer) || !serviceActive(target))
            return rejectService(payer, "付款人和领取人均须为当前休整中的在线行动队员。");
        var account = players.get(payer.getUUID()).services;
        var recipient = players.get(targetId).services;
        int balance = score(payer.server, payer, "cs2_pve_credit");
        var reason = account.supply(wave + 1, balance, service, recipient, () -> switch (service) {
            case ARMOR -> giveArmor(target);
            case HEAL -> {
                float before = target.getHealth();
                float after = ChallengeServices.healTo(before, target.getMaxHealth());
                if (after > before) target.setHealth(after);
                boolean shield = players.get(targetId).coop.reserveMedicalShield(wave + 1);
                yield shield || target.getHealth() > before;
            }
        });
        if (reason != null) return rejectService(payer, reason);
        int refund = target == payer ? 0 : players.get(payer.getUUID()).coop.giftRefund(service.price);
        int remaining = balance - service.price + refund;
        setScore(payer.server, payer, "cs2_pve_credit", remaining);
        if (refund != 0) payer.sendSystemMessage(Component.literal("§a战地支援 · 代付返还 " + refund + " 积分"));
        publishServices(payer);
        if (service == Service.HEAL) target.sendSystemMessage(Component.literal("§a医疗补给 · 生命已满，下波临时护盾 +4"));
        if (target != payer) {
            publishServices(target);
            target.sendSystemMessage(Component.literal("收到 " + payer.getScoreboardName() + " 代付的" + service.label));
        }
        String who = target == payer ? "已领取" : "已为 " + target.getScoreboardName() + " 代付";
        payer.sendSystemMessage(Component.literal(who + service.label + " · 剩余 " + remaining + " 积分"));
        return 1;
    }

    private static net.minecraft.world.item.Item baseArmor(EquipmentSlot slot) {
        return switch (slot) {
            case HEAD -> Items.IRON_HELMET;
            case CHEST -> Items.IRON_CHESTPLATE;
            case LEGS -> Items.IRON_LEGGINGS;
            case FEET -> Items.IRON_BOOTS;
            default -> Items.AIR;
        };
    }

    private static net.minecraft.world.item.Item upgradedArmor(EquipmentSlot slot) {
        return switch (slot) {
            case HEAD -> Items.NETHERITE_HELMET;
            case CHEST -> Items.NETHERITE_CHESTPLATE;
            case LEGS -> Items.NETHERITE_LEGGINGS;
            case FEET -> Items.NETHERITE_BOOTS;
            default -> Items.AIR;
        };
    }

    private static boolean giveArmor(ServerPlayer player) {
        return giveArmor(player, score(player.server, player, "cs2_pve_armor") >= 1);
    }

    private static final List<EquipmentSlot> ARMOR_SLOTS =
            List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET);

    private static boolean giveArmor(ServerPlayer player, boolean upgraded) {
        boolean changed = false;
        for (var slot : ARMOR_SLOTS) {
            var base = baseArmor(slot);
            var premium = upgradedArmor(slot);
            var worn = player.getItemBySlot(slot);
            if (!upgraded) {
                if (worn.is(premium)) continue; // Never downgrade an existing netherite piece.
                if (!worn.isEmpty() && (!worn.is(base) || !worn.isDamaged())) continue;
                var fresh = worn.isEmpty() ? new ItemStack(base) : worn.copy();
                fresh.setDamageValue(0);
                player.setItemSlot(slot, fresh);
                changed = true;
                continue;
            }
            if (worn.is(premium) && !worn.isDamaged()) continue;
            if (!worn.isEmpty() && !worn.is(base) && !worn.is(premium)) continue;
            var fresh = worn.is(premium) ? worn.copy() : new ItemStack(premium);
            fresh.setDamageValue(0);
            player.setItemSlot(slot, fresh);
            changed = true;
        }
        return changed;
    }

    private int upgradeArmor(ServerPlayer player) {
        if (!serviceActive(player)) return rejectService(player, "请在挑战休整时升级护甲。");
        int balance = score(player.server, player, "cs2_pve_credit");
        String rejected = ChallengeServices.upgradeArmor(balance, score(player.server, player, "cs2_pve_armor") >= 1, () -> {
            for (var slot : ARMOR_SLOTS) {
                var worn = player.getItemBySlot(slot);
                if (!worn.isEmpty() && !worn.is(baseArmor(slot)) && !worn.is(upgradedArmor(slot))) return false;
            }
            return giveArmor(player, true);
        });
        if (rejected != null) return rejectService(player, rejected);
        setScore(player.server, player, "cs2_pve_armor", 1);
        setScore(player.server, player, "cs2_pve_credit", balance - ChallengeServices.UPGRADE_PRICE);
        publishServices(player);
        player.sendSystemMessage(Component.literal("§a本局护甲已升级为下界合金 · 剩余 "
                + (balance - ChallengeServices.UPGRADE_PRICE) + " 积分"));
        return 1;
    }

    // Shared with the server-only Shop mod. A rest sells the wave about to start.
    private void publishShop(MinecraftServer server, int upcoming, int deadline) {
        setScore(server, SHOP_WAVE, "cs2_pve", upcoming);
        setScore(server, SHOP_END, "cs2_pve", upcoming > 0 ? reconnect.serverDeadline(deadline, server.getTickCount()) : 0);
        setScore(server, SHOP, "cs2_pve", upcoming > 0 ? 1 : 0);
    }

    private boolean canShop(ServerPlayer player) {
        return !expedition && !reconnect.paused() && nextWave >= 0 && nextWave > ticks(player.server)
                && session != null && players.containsKey(player.getUUID())
                && player.isAlive() && !player.isSpectator();
    }

    private void end(MinecraftServer server, String reason, Result result) {
        end(server, reason, result, false);
    }

    private void end(MinecraftServer server, String reason, Result result, boolean stopping) {
        gates = null;
        RoundBloodDecals.boundary(server, "CHALLENGE", online(server));
        if (!GateSnapshots.restoreAll(server)) announce(server, "§c门禁还原未完成，请联系管理员检查快照。");
        ready.clear();
        hud.reset(server, online(server));
        String diffBadge = !expedition && difficulty != ChallengeDifficulty.NORMAL && result != Result.ABORTED
                ? difficulty.badge() + " " : "";
        announce(server, diffBadge + reason);
        if (result != Result.ABORTED) recordResults(server);
        if (TerminalClearBridge.qualifiesTidalHardPlus(sessionMapId, expedition, difficulty, result == Result.VICTORY)) {
            TerminalClearBridge.recordTidalClear(server, players.keySet());
        }
        if (result.qualifies(ranked, mode == Mode.ENDLESS, completed))
            board.record(server, completed, ticks(server), enemyCount);
        for (var player : online(server)) {
            var entry = players.get(player.getUUID());
            ChallengePerks.clearDowned(player);
            stripCombatEvents(player);
            player.sendSystemMessage(Component.literal("本场击杀 " + entry.kills + " · 助攻 " + entry.assists
                    + " · 救援 " + entry.coop.saves + " · 首领伤害 " + Math.round(entry.bossDamage)));
            // The shutdown save omits the cursor and crafting grid. Return them on next login.
            if (!stopping) restore(player);
        }
        bar.removeAllPlayers();
        stages.clear();
        hordes.clear();
        campaign.reset();
        evacuation = 0;
        relayCompleted = false;
        relaySpawning = false;
        relayNextSpawn = relaySpawnSeq = 0;
        evacNextSpawn = evacSpawnSeq = 0;
        sporeZones.clear();
        cloakedUntil.clear();
        supplyTicks.clear();
        positiveEvent = "";
        negativeEvent = "";
        mistUsed = false;
        worldFrozen = false;
        pendingSpecial = 0;
        originalSpores = 0;
        difficulty = ChallengeDifficulty.NORMAL;
        relays.clear();
        exits = List.of();
        supplyPoints = List.of();
        for (var mob : enemies.values()) mob.discard();
        enemies.clear();
        pause.release();
        reconnect.clear();
        if (expedition) pause.expedition(server, false, reconnect);
        waveReward = null;
        recovery.clear();
        variants.clear();
        spores.clear();
        contributors.clear();
        chargeHits.clear();
        players.clear();
        playerPoints = List.of();
        enemyPoints = List.of();
        session = null;
        sessionMapId = "";
        shopSession = 0;
        expedition = false;
        boss = null;
        bossStrike = null;
        chargeDirection = null;
        chargeUntil = 0;
        nextAttackCharges = false;
        bossVulnerableUntil = 0;
        nextWave = -1;
        setScore(server, STATE, "cs2_state", 0);
        publishShop(server, 0, 0);
    }

    private void recordResults(MinecraftServer server) {
        int best = players.values().stream().mapToInt(entry -> entry.kills).max().orElse(0);
        players.forEach((id, entry) -> MatchStats.recordResult(server, "challenge", id, entry.kills, entry.deaths,
                best > 0 && entry.kills == best, entry.weapons));
    }

    private List<ServerPlayer> online(MinecraftServer server) {
        return server.getPlayerList().getPlayers().stream().filter(player -> players.containsKey(player.getUUID())
                && !reconnect.offline(player.getUUID()) && !player.hasDisconnected()).toList();
    }

    private void announce(MinecraftServer server, String message) {
        for (var player : online(server)) player.sendSystemMessage(Component.literal(message));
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
        var rows = new ArrayList<String>();
        var storage = server.getCommandStorage().get(POINTS);
        String prefix = mapName(server) + "/";
        for (var key : storage.getAllKeys().stream().sorted().toList()) {
            if (!key.startsWith(prefix)) continue;
            int count = storage.getList(key, Tag.TAG_COMPOUND).size();
            if (count > 0) rows.add(key.substring(prefix.length()) + " ×" + count);
        }
        source.sendSuccess(() -> Component.literal(mapName(server) + " · " + String.join(" · ", rows)), false);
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

    static final class PlayerRun {
        final WeaponStats weapons = new WeaponStats();
        final String name;
        boolean alive = true;
        boolean inspirationPending;
        boolean checkShopItem;
        ChallengeInventory.Menu disconnectedMenu;
        final ChallengePerks coop = new ChallengePerks();
        final ChallengeServices services = new ChallengeServices();
        int joinedWave;
        int kills;
        int deaths;
        int assists;
        float bossDamage;

        PlayerRun(String name) {
            this.name = name;
        }

        // Called once per registered casualty after variants.remove has consumed its identity.
        boolean creditKill(UUID enemy, WaveReward reward) {
            kills++;
            return reward != null && reward.defeated(enemy);
        }

        float healthAcrossWave(float loaded, float loadedMax, float restoredMax) {
            if (!alive) return 0; // Only a genuine respawn gets the full-health activation.
            return coop.awaitingRecovery() ? coop.recoveryHealth() : coop.rejoinHealth(loaded, loadedMax, restoredMax);
        }

        boolean expireDowned(int now) {
            return coop.down() && now >= coop.until && markDead();
        }

        boolean markDead() {
            if (!alive) return false;
            alive = false;
            deaths++;
            coop.clearDownState();
            return true;
        }
    }
}
