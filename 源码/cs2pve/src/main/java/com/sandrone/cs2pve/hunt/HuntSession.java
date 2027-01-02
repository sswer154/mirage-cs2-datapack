package com.sandrone.cs2pve.hunt;

import com.sandrone.cs2coopmodels.Cs2CoopModels;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;

/** One hunt. Preparation, approach, activation and completion are distinct transitions. */
public final class HuntSession {
    public static final String MEMBER_TAG = "cs2_hunt_member";
    public static final String DOWN_TAG = "cs2_hunt_down";
    public static final String ENTRY_INV_KEY = "cs2hunt:entry_inventory";
    static final int DOWN_BLEED_TICKS = 400;
    static final int REVIVE_TICKS = 60;
    static final double REVIVE_RANGE = 2.8;

    static boolean isCaster(ServerPlayer player) {
        return player != null && player.getTeam() != null && "cs2_cast".equals(player.getTeam().getName());
    }

    static boolean canObserve(boolean sameLevel, boolean member, boolean caster) {
        return sameLevel && (member || caster);
    }

    boolean canObserve(ServerPlayer player) {
        return player != null && !player.hasDisconnected()
                && canObserve(player.level() == level, hasMember(player.getUUID()), isCaster(player));
    }

    List<ServerPlayer> observers() {
        var list = new ArrayList<ServerPlayer>(onlineMembers());
        var seen = new HashSet<UUID>();
        for (var p : list) seen.add(p.getUUID());
        for (var p : level.players()) {
            if (isCaster(p) && !p.hasDisconnected() && seen.add(p.getUUID())) {
                list.add(p);
            }
        }
        return list;
    }

    static boolean stepRevive(HuntPlayerState ps, UUID rescuerId) {
        if (ps == null || !ps.downed || ps.eliminated) return false;
        if (rescuerId != null) {
            ps.activeRescuer = rescuerId;
            ps.reviveProgressTicks++;
            return ps.reviveProgressTicks >= REVIVE_TICKS;
        }
        ps.activeRescuer = null;
        ps.reviveProgressTicks = 0;
        ps.downRemainingTicks--;
        return false;
    }

    static String formatHudStageTitle(int act, String rawName) {
        String base = rawName == null ? "" : rawName.trim();
        int sep = base.indexOf(" · ");
        if (sep >= 0) base = base.substring(0, sep).trim();
        return act == 0 ? base : "第" + act + "幕 · " + base;
    }

    private static String progressBar(int current, int total) {
        int filled = Math.clamp((int) Math.round(10.0 * current / Math.max(1, total)), 0, 10);
        return "█".repeat(filled) + "░".repeat(10 - filled);
    }

    public final MinecraftServer server;
    public final ServerLevel level;
    public final HuntMapDef map;
    public final HuntDifficulty difficulty;
    public final HuntMapDef.Vec3i anchor;
    public final HuntStageGraph graph;
    public final HuntDestructibleManager destructibles;
    public final HuntTrapManager traps = new HuntTrapManager();
    public final HuntHordeDirector horde = new HuntHordeDirector();
    public final HuntFrenzy frenzy = new HuntFrenzy();
    public final HuntCheckpoint checkpoint = new HuntCheckpoint();
    public final HuntStats stats = new HuntStats();

    private final UUID clearId = UUID.randomUUID();
    private final HuntRoute route = new HuntRoute();
    private final HuntStageArea area;
    final HuntGunHits gunHits = new HuntGunHits();
    private final HuntGates gates;
    private final Map<UUID, HuntPlayerState> players = new LinkedHashMap<>();
    private final Map<UUID, HuntLoadout> savedGear = new HashMap<>();
    private final Set<UUID> entered = new HashSet<>();
    private final Set<UUID> shopping = new HashSet<>();
    private final List<HuntBoss> bosses = new ArrayList<>();
    private final Set<HuntBoss> defeated = new HashSet<>();
    private final Set<Integer> rewardedBossSlots = new HashSet<>();
    private final int startPlayerCount;
    private int elapsedTicks;
    private boolean prompted;
    private boolean ended;
    private boolean debugMode;

    public HuntSession(MinecraftServer server, ServerLevel level, HuntMapDef map,
                       HuntDifficulty difficulty, BlockPos anchorPos,
                       List<ServerPlayer> squad, Map<UUID, HuntFrenzySpec> chosenSpecs) {
        this.server = server;
        this.level = level;
        this.map = map;
        this.difficulty = difficulty;
        this.anchor = new HuntMapDef.Vec3i(anchorPos.getX(), anchorPos.getY(), anchorPos.getZ());
        this.graph = new HuntStageGraph(map);
        this.area = new HuntStageArea(this);
        this.gates = new HuntGates(level, map, anchorPos);
        this.destructibles = new HuntDestructibleManager(gates);
        this.startPlayerCount = squad.size();
        int startCoins = HuntLoader.shop().startCoins();
        for (ServerPlayer p : squad) {
            HuntFrenzySpec spec = chosenSpecs.getOrDefault(p.getUUID(), HuntFrenzySpec.FIREPOWER);
            players.put(p.getUUID(), new HuntPlayerState(p.getUUID(), p.getScoreboardName(), startCoins, spec));
        }
    }

    public HuntPlayerState stateOf(UUID id) { return players.get(id); }
    public boolean hasMember(UUID id) { return players.containsKey(id); }
    public boolean isEnded() { return ended; }
    public int elapsedSeconds() { return elapsedTicks / 20; }
    public HuntMapDef.StageDef currentStage() { return graph.current(); }
    public boolean insideArena(BlockPos pos) {
        return currentStage() == null || area.contains(currentStage().arena(), pos);
    }

    public boolean isCombatant(ServerPlayer p) {
        if (p == null || ended || checkpoint.isVoting() || p.level() != level || p.hasDisconnected()) return false;
        var ps = players.get(p.getUUID());
        return ps != null && ps.standing() && !p.isSpectator() && p.isAlive();
    }

    public List<ServerPlayer> onlineMembers() {
        var online = new ArrayList<ServerPlayer>();
        for (UUID id : players.keySet()) {
            ServerPlayer p = server.getPlayerList().getPlayer(id);
            if (p != null && !p.hasDisconnected()) online.add(p);
        }
        return online;
    }

    public List<ServerPlayer> livingMembers() {
        return onlineMembers().stream().filter(this::isCombatant).toList();
    }

    public boolean begin() {
        var squad = onlineMembers();
        if (squad.isEmpty() || squad.size() > 4 || squad.size() != startPlayerCount) return false;
        for (var p : squad) {
            if (!HuntReturn.canEnter(p)) {
                broadcast("§c[猎场] " + p.getScoreboardName() + " 仍有其他对局或未完成的背包返还。");
                return false;
            }
        }
        try {
            gates.install(route);
            for (var p : squad) {
                if (!HuntReturn.save(p)) throw new IllegalStateException("无法保存 " + p.getScoreboardName() + " 的背包");
                entered.add(p.getUUID());
            }
            for (var p : squad) {
                HuntLoadout.clear(p);
                resetPlayer(p);
                if (!HuntShop.giveStarterLoadout(p)) throw new IllegalStateException("初始装备不可用，请检查猎场商店与枪包");
            }
            var first = currentStage();
            var look = first.arrival() == null ? null : first.objectivePos();
            area.move(squad, map.spawnOffset(), null, look);
            for (var p : squad) p.sendSystemMessage(Component.literal("§6§l[猎场] §f" + map.name()
                    + "（" + difficulty.label + "）开战！" + (hasHud(p) ? "" : "狂热蓄满后输入 §e/cs2hunt frenzy")));
            prepare(false);
            return !ended;
        } catch (RuntimeException | LinkageError e) {
            abort(e);
            return false;
        }
    }

    private void resetPlayer(ServerPlayer p) {
        var ps = players.get(p.getUUID());
        HuntFrenzy.cancel(p, ps);
        p.setCamera(p);
        p.setGameMode(GameType.ADVENTURE);
        if (p.gameMode.getGameModeForPlayer() != GameType.ADVENTURE) {
            throw new IllegalStateException("无法切换至冒险模式");
        }
        p.removeTag(DOWN_TAG);
        p.removeAllEffects();
        p.setAbsorptionAmount(0);
        p.clearFire();
        HuntShop.applyHealthAttribute(p, ps, false);
        p.setHealth(p.getMaxHealth());
        refillFood(p.getFoodData());
        HuntFairPlayBridge.syncGunModifier(p, ps);
    }

    // Restore the two vanilla meters directly. No effect survives a leave,
    // checkpoint retry, or the return of the player's saved world state.
    static void refillFood(net.minecraft.world.food.FoodData food) {
        if (food.getFoodLevel() < 20) food.setFoodLevel(20);
        if (food.getSaturationLevel() < 20) food.setSaturation(20);
    }

    private void prepare(boolean restart) {
        var stage = currentStage();
        route.prepare(stage);
        prompted = false;
        traps.loadStage(map, stage, map.anchorOrigin(), anchor);
        if (restart) {
            area.move(onlineMembers(), stage.regroupPoint(), stage.arena() == null ? null : stage.arrival(), stage.objectivePos());
            gates.install(route);
        }
        if (checkpoint.stageId().isEmpty() || stage.isCheckpoint() && stage.arrival() == null) saveCheckpoint(stage);
        broadcast("§e[阶段 " + graph.indexOfCurrent() + "/" + graph.totalStages() + "] §f" + stage.name());
        if (!stage.briefing().isBlank()) broadcast("§b" + stage.briefing());
        tryActivate();
        syncHudImmediate();
    }

    private void saveCheckpoint(HuntMapDef.StageDef stage) {
        if (stage.id().equals(checkpoint.stageId())) return;
        int bonus = difficulty.checkpointCoinBonus(startPlayerCount, stage.checkpointCoins());
        var rescued = new ArrayList<ServerPlayer>();
        savedGear.clear();
        for (var p : onlineMembers()) {
            var ps = players.get(p.getUUID());
            if (ps.eliminated || ps.downed || p.isSpectator()) {
                revivePlayer(p, null);
                rescued.add(p);
            }
            if (ps.heavyTicks > 0) expireHeavy(p, ps);
            ps.coins += bonus;
            p.setHealth(p.getMaxHealth());
            refillFood(p.getFoodData());
            HuntTaCZBridge.checkpointAmmo(p, ps);
            savedGear.put(p.getUUID(), HuntLoadout.capture(p));
            HuntLoadout.sync(p);
        }
        if (!rescued.isEmpty()) area.move(rescued, stage.regroupPoint(), null, stage.objectivePos());
        checkpoint.save(stage.id(), players);
        route.save();
        HuntFairPlayBridge.clearBlood(server);
        broadcast("§a[检查点] 全队复活、回血补弹" + (bonus > 0 ? "，每人 +" + bonus + " 金币" : "") + "。");
    }

    private List<UUID> present() {
        return livingMembers().stream().filter(p -> area.contains(currentStage().arrival(), p.blockPosition()))
                .map(ServerPlayer::getUUID).toList();
    }

    private int required() {
        return HuntRoute.required(players.values());
    }

    public boolean ready(ServerPlayer p) {
        if (!isCombatant(p) || route.active() || !currentStage().confirm()) {
            p.sendSystemMessage(Component.literal("§e当前阶段无需确认。"));
            return false;
        }
        if (currentStage().isCheckpoint() && !checkpoint.stageId().equals(currentStage().id())) {
            p.sendSystemMessage(Component.literal("§e请先到达检查点，等待全队复活。"));
            return false;
        }
        if (!route.approve(p.getUUID(), present(), required())) {
            p.sendSystemMessage(Component.literal("§e需要全员进入集结区。已确认的队员无需重复确认。"));
            return false;
        }
        broadcast("§a[集结] " + p.getScoreboardName() + " 已确认（" + route.confirmed() + "/" + required() + "）。");
        return true;
    }

    private void tryActivate() {
        var stage = currentStage();
        var present = present();
        if (!present.isEmpty() && stage.isCheckpoint() && !stage.id().equals(checkpoint.stageId())) {
            saveCheckpoint(stage);
            present = present();
        }
        int required = required();
        boolean assembled = route.assembled(present, required);
        if (!assembled) prompted = false;
        if (assembled && stage.confirm() && !prompted) {
            prompted = true;
            String label = switch (stage.type()) {
                case BOSS_ARENA -> "完成补给后，点击确认入场";
                case HOLD_TIMER -> "点击确认合闸";
                case ESCAPE_RUN -> "点击确认限时撤离";
                default -> "点击确认出发";
            };
            for (var p : livingMembers()) {
                p.sendSystemMessage(HuntCommands.action("§6[集结] §e" + label + (hasHud(p) ? "" : " §7/cs2hunt ready"), "ready"));
            }
        }
        if (!route.activate(present, required)) return;
        if (!stage.openEntryOnActivation()) {
            for (var p : livingMembers()) if (HuntShop.isShop(p.containerMenu)) p.closeContainer();
            area.move(livingMembers(), stage.teleportOffset(), stage.arena(), stage.objectivePos());
        }
        for (var id : stage.destructibleIds()) {
            if (route.destroyed(id) || destructibles.get(id) != null) continue;
            var def = map.destructible(id);
            area.hold(def.pos());
            var obj = destructibles.spawn(level, def, map.anchorOrigin(), anchor, difficulty.objectiveHpScale(startPlayerCount),
                    def.kind() != HuntDestructible.Kind.BOSS_PILLAR, stage.openEntryOnActivation() ? stage.id() : null);
            if (obj == null || !obj.anchor.isAlive()) throw new IllegalStateException("目标生成失败 " + id);
        }
        // Transfer overlapping entry cells directly to the barricade before opening the rest.
        if (stage.openEntryOnActivation()) gates.release(stage.id(), true);
        if (stage.type() == HuntMapDef.StageType.BOSS_ARENA) {
            HuntBossDef def = map.bosses().get(stage.bossId());
            bosses.add(new HuntBoss(level, def, area.hold(stage.objectivePos()), difficulty, startPlayerCount));
            stats.resetBossWindow();
            if (!def.twinId().isEmpty() && map.bosses().containsKey(def.twinId())) {
                var twin = map.bosses().get(def.twinId());
                bosses.add(new HuntBoss(level, twin, area.hold(stage.objectivePos().add(new HuntMapDef.Vec3i(5, 0, 0))),
                        difficulty, startPlayerCount));
            }
            broadcast("§4§l[首领战] " + def.name() + " 登场！");
        }
        horde.loadStage(stage, difficulty, startPlayerCount, server.getTickCount());
        if (stage.arrival() != null) broadcast("§b[任务] " + objectiveText());
    }

    public void tick() {
        if (ended) return;
        try {
            update();
        } catch (RuntimeException | LinkageError e) {
            abort(e);
        }
    }

    private void update() {
        elapsedTicks++;
        area.tick();
        for (var p : onlineMembers()) if (p.level() != level) leave(p);
        var online = onlineMembers();
        if (online.isEmpty()) {
            close("全员离线，猎场结束。");
            return;
        }
        if (checkpoint.isVoting()) {
            var result = checkpoint.tickVote(difficulty, online.size());
            if (result == HuntCheckpoint.VoteOutcome.RETRY) retryFromCheckpoint();
            else if (result == HuntCheckpoint.VoteOutcome.QUIT) close("§c[猎场] 本局已结束。");
            else if (elapsedTicks % 20 == 0) syncHudImmediate();
            return;
        }
        for (var p : online) {
            var ps = players.get(p.getUUID());
            if (elapsedTicks % 10 == 0 && isCombatant(p)) refillFood(p.getFoodData());
            if (ps.heavyTicks > 0 && route.active() && --ps.heavyTicks == 0) expireHeavy(p, ps);
            frenzy.tick(level, p, ps, online, bosses.isEmpty() ? null : bosses.getFirst(), this);
            if (ps.downed && !ps.eliminated) {
                ServerPlayer rescuer = null;
                for (var mate : livingMembers()) {
                    if (mate.distanceToSqr(p) <= REVIVE_RANGE * REVIVE_RANGE && mate.hasLineOfSight(p)) {
                        rescuer = mate;
                        break;
                    }
                }
                if (stepRevive(ps, rescuer == null ? null : rescuer.getUUID())) {
                    revivePlayer(p, rescuer);
                } else if (ps.downed && rescuer != null) {
                    if (elapsedTicks % 5 == 0) {
                        String sec = String.format("%.1f", ps.reviveProgressTicks / 20f);
                        String bar = progressBar(ps.reviveProgressTicks, REVIVE_TICKS);
                        rescuer.displayClientMessage(Component.literal(
                                "§a[救援中] §f拉起 " + p.getScoreboardName() + " §e[" + bar + "] " + sec + "s/3.0s"), true);
                        p.displayClientMessage(Component.literal(
                                "§a[救援中] §f" + rescuer.getScoreboardName() + " 正在拉起 · 倒计时已锁定 [" + bar + "] " + sec + "s/3.0s"), true);
                    }
                } else if (ps.downed) {
                    if (ps.downRemainingTicks <= 0) {
                        eliminatePlayer(p, ps);
                    } else if (elapsedTicks % 10 == 0) {
                        int left = (ps.downRemainingTicks + 19) / 20;
                        p.displayClientMessage(Component.literal("§c等待救援 " + left + " 秒 · 靠近 2.8 格持续 3 秒拉起"), true);
                    }
                }
            }
            if (elapsedTicks % 20 == 0 && isCombatant(p)) {
                if (HuntDeployment.METRO.equals(map.id()) && ps.emergencyDue(elapsedTicks)
                        && HuntTaCZBridge.starterRounds(p, ps, 17, true) > 0) {
                    ps.emergencyReceived(elapsedTicks);
                    p.sendSystemMessage(Component.literal("§e[应急] 已向副武器弹药盒补充应急弹药，请换弹。"));
                }
                if (isInSafehouse(p)) {
                    if (shopping.add(p.getUUID())) {
                        p.sendSystemMessage(HuntCommands.action("§a[安全屋] §e点击购买武器、补给或升级" + (hasHud(p) ? "" : " §7/cs2hunt shop"), "shop"));
                    }
                } else shopping.remove(p.getUUID());
                traps.suggest(p);
            }
        }
        var living = livingMembers();
        if (living.isEmpty()) {
            wipe("小队团灭");
            return;
        }
        var stage = currentStage();
        traps.tick(level, living, this);
        if (!route.active()) tryActivate();
        else {
            if (stage.arena() != null) {
                var outside = online.stream().filter(p -> !p.isSpectator() && !insideArena(p.blockPosition())).toList();
                area.move(outside, stage.teleportOffset(), stage.arena(), stage.objectivePos());
            }
            tickEncounter(stage, living, online);
        }
        if (!ended && elapsedTicks % 5 == 0) syncHudImmediate();
    }

    private void tickEncounter(HuntMapDef.StageDef stage, List<ServerPlayer> living, List<ServerPlayer> online) {
        int now = server.getTickCount();
        var viewers = observers();
        destructibles.syncBarViewers(viewers);
        for (var obj : destructibles.all()) {
            if (obj.state.isDestroyed()) continue;
            if (!obj.anchor.isAlive()) throw new IllegalStateException("任务目标意外消失 " + obj.def.id());
            if (obj.def.kind() == HuntDestructible.Kind.NEST && now >= obj.nextSpawnTick) {
                horde.reinforce(obj.def);
                obj.nextSpawnTick = now + obj.def.spawnIntervalTicks();
            }
        }
        horde.tick(level, stage, difficulty, living, map.anchorOrigin(), anchor, now, startPlayerCount);
        for (var b : bosses) {
            b.syncBar(viewers);
            if (!b.isAlive() && !defeated.contains(b)) throw new IllegalStateException("首领异常离场 " + b.def().name());
            b.tick(level, difficulty, living, this);
        }
        if (bosses.size() >= 2) {
            bosses.get(0).tickTwinLink(bosses.get(1), this);
            bosses.get(1).tickTwinLink(bosses.get(0), this);
        }
        if (livingMembers().isEmpty()) {
            wipe("小队团灭");
            return;
        }
        switch (stage.type()) {
            case CLEAR_BREACH -> {
                boolean breach = stage.arrival() != null && stage.destructibleIds().stream()
                        .anyMatch(id -> map.destructible(id).kind() == HuntDestructible.Kind.BARRICADE);
                if (remaining(HuntDestructible.Kind.BARRICADE) == 0 && (breach || horde.remainingWave() == 0)) advance(null);
            }
            case NEST_PURGE -> {
                if (remaining(HuntDestructible.Kind.NEST) == 0) advance(null);
            }
            case HOLD_TIMER -> {
                if (route.countdown(stage.arrival() == null || inObjective() > 0)) advance(null);
            }
            case ESCAPE_RUN -> {
                if (route.escaped(inObjective(), required())) advance(null);
                else if (route.countdown(true)) wipe("未在时限内全员撤离");
            }
            case BOSS_ARENA -> {
                if (!bosses.isEmpty() && defeated.containsAll(bosses)) advance(null);
            }
            case BRANCH_CHOICE -> {
                if (route.countdown(true)) advance(null);
            }
        }
    }

    private int remaining(HuntDestructible.Kind kind) {
        return (int) currentStage().destructibleIds().stream()
                .filter(id -> map.destructible(id).kind() == kind && !route.destroyed(id)).count();
    }

    private int inObjective() {
        var stage = currentStage();
        Vec3 target = Vec3.atBottomCenterOf(area.world(stage.objectivePos()));
        double r = stage.objectiveRadius();
        return (int) livingMembers().stream().filter(p -> p.position().distanceToSqr(target) <= r * r).count();
    }

    private void advance(String branch) {
        var previous = currentStage();
        route.finish();
        if (!previous.openEntryOnActivation()) gates.release(previous.id(), true);
        gates.release(previous.id(), false);
        if (previous.supplyRounds() > 0) {
            for (var player : onlineMembers()) {
                int supplied = HuntTaCZBridge.starterRounds(player, players.get(player.getUUID()), previous.supplyRounds(), false);
                if (supplied > 0) player.sendSystemMessage(Component.literal("§a[补给] 副武器弹药盒 +" + supplied));
            }
        }
        var next = graph.advance(branch);
        if (next == null) {
            finishVictory();
            return;
        }
        clearEncounter(next);
        prepare(false);
    }

    private void clearEncounter(HuntMapDef.StageDef next) {
        clearBosses();
        horde.clearAll();
        traps.clear();
        // Keep a wounded optional nest targetable during the entire approach to the substation.
        var objectives = destructibles.all();
        boolean carry = next != null && objectives.stream().anyMatch(o -> o.def.kind() == HuntDestructible.Kind.NEST
                && !o.state.isDestroyed() && next.destructibleIds().contains(o.def.id()))
                && objectives.stream().noneMatch(o -> o.def.kind() == HuntDestructible.Kind.BARRICADE);
        if (carry) {
            for (var obj : objectives) {
                if (obj.def.kind() != HuntDestructible.Kind.NEST || obj.state.isDestroyed()
                        || !next.destructibleIds().contains(obj.def.id())) destructibles.remove(obj.def.id());
            }
        } else destructibles.clearAllAndRestoreBlocks(level);
        area.retire();
        if (carry) for (var obj : destructibles.all()) area.hold(obj.def.pos());
    }

    private void expireHeavy(ServerPlayer p, HuntPlayerState ps) {
        HuntTaCZBridge.expireHeavy(p, ps.heavyGun);
        ps.heavyTicks = 0;
        ps.heavyGun = "";
        HuntFairPlayBridge.syncGunModifier(p, ps);
        p.sendSystemMessage(Component.literal("§e[补给] 临时重武器已收回。"));
    }

    private void wipe(String reason) {
        clearEncounter(null);
        checkpoint.beginWipeVote(difficulty);
        boolean retry = difficulty.canRetry(checkpoint.retriesUsed());
        for (var p : onlineMembers()) {
            HuntFrenzy.cancel(p, players.get(p.getUUID()));
            p.setGameMode(GameType.SPECTATOR);
            p.sendSystemMessage(Component.literal("§c[猎场] " + reason + "。")
                    .append(retry ? HuntCommands.action("§e[从检查点重试] ", "vote retry") : Component.literal("重试次数已用尽。"))
                    .append(HuntCommands.action("§f[结束本局] ", "vote quit"))
                    .append("§7" + checkpoint.voteSecondsLeft() + " 秒，过半立即生效"
                            + (retry ? "，超时平票默认重试。" : "。")));
        }
        syncHudImmediate();
    }

    private void retryFromCheckpoint() {
        graph.jumpTo(checkpoint.stageId());
        route.rewind();
        shopping.clear();
        for (var p : onlineMembers()) {
            var ps = players.get(p.getUUID());
            ps.restore(checkpoint.snapshotOf(p.getUUID()));
            HuntLoadout.clear(p);
            resetPlayer(p);
            savedGear.get(p.getUUID()).restore(p);
        }
        prepare(true);
        broadcast("§e[重试] 返回「" + currentStage().name() + "」，已重试 " + checkpoint.retriesUsed() + " 次。");
    }

    public boolean isInSafehouse(ServerPlayer player) {
        if (!isCombatant(player)) return false;
        if (debugMode) return true;
        for (var sh : map.safehouses()) {
            double r = sh.radius();
            if (player.position().distanceToSqr(Vec3.atBottomCenterOf(area.world(sh.pos()))) <= r * r) return true;
        }
        return false;
    }

    public void rewardSquadCoins(int amount) {
        if (amount <= 0) return;
        for (var ps : players.values()) ps.coins += amount;
    }

    public void rewardSquadFrenzy(int amount) {
        if (amount <= 0) return;
        for (var ps : players.values()) ps.addFrenzyCharge(amount);
    }

    public void onObjectiveDestroyed(String id) {
        if (!route.destroy(id)) return;
        var d = map.destructible(id);
        if (d != null && d.kind() == HuntDestructible.Kind.NEST) {
            horde.stopNest(id);
            boolean closed = currentStage().portals().stream().anyMatch(p -> id.equals(p.requiresNest()));
            broadcast("§a[猎场] 已清除" + d.name() + (closed ? "，对应增援口已关闭" : "")
                    + "（全队 +" + d.coinReward() + " 金币，狂热 +" + d.frenzyReward() + "%）");
        }
    }

    public void onBossDefeated(HuntBoss boss) {
        if (!bosses.contains(boss) || !defeated.add(boss)) return;
        HuntStats.Entry mvp = stats.bossMvp();
        String mvpMsg = mvp == null ? "" : " | 首领战 MVP §e" + mvp.name + "§f（"
                + String.format("%.1f%%", stats.bossWindowSharePct(mvp.uuid)) + "）";
        broadcast("§6§l[首领击破] §a" + boss.def().name() + " 已被消灭！" + mvpMsg);
        if (rewardedBossSlots.add(bosses.indexOf(boss))) rewardSquadCoins(600);
    }

    boolean reviveTwin(HuntBoss fallen) {
        int slot = bosses.indexOf(fallen);
        if (ended || slot < 0 || !defeated.contains(fallen) || livingMembers().isEmpty()) return false;
        HuntBoss replacement = fallen.reviveHalf(level, difficulty, startPlayerCount);
        if (!replacement.isAlive()) {
            replacement.kill();
            throw new IllegalStateException("双子首领复活失败 " + fallen.def().name());
        }
        bosses.set(slot, replacement);
        defeated.remove(fallen);
        replacement.syncBar(observers());
        syncHudImmediate();
        return true;
    }

    public boolean onPillarBroken(String pillarId) {
        boolean interrupted = false;
        for (var b : bosses) interrupted |= b.onPillarBroken(pillarId, this);
        return interrupted;
    }

    public void handleMobKill(ServerPlayer killer, LivingEntity victim, boolean headshot) {
        if (!horde.owns(victim)) return;
        boolean pays = horde.paysBounty(victim.getUUID());
        horde.onMobDeath(victim.getUUID());
        if (!isCombatant(killer)) return;
        var ps = players.get(killer.getUUID());
        var def = HuntLoader.enemies().get(HuntHordeDirector.archetypeOf(victim));
        if (pays && def != null) ps.coins += def.coinReward() + (headshot ? 10 : 0);
        stats.recordKill(killer.getUUID(), killer.getScoreboardName(), headshot);
        frenzy.onKill(killer, ps, headshot);
    }

    public void handlePlayerLethalDamage(ServerPlayer player) {
        HuntPlayerState ps = players.get(player.getUUID());
        if (ps == null || !ps.standing() || checkpoint.isVoting()) return;
        HuntFrenzy.cancel(player, ps);
        ps.downed = true;
        ps.downRemainingTicks = DOWN_BLEED_TICKS;
        ps.reviveProgressTicks = 0;
        ps.activeRescuer = null;
        player.stopUsingItem();
        if (HuntShop.isShop(player.containerMenu)) player.closeContainer();
        player.addTag(DOWN_TAG);
        player.setHealth(1.0f);
        stats.recordDown(player.getUUID(), player.getScoreboardName());
        broadcast("§c[倒地] " + player.getScoreboardName() + " 倒地！靠近 2.8 格持续 3 秒即可救援（20s）");
    }

    public void revivePlayer(ServerPlayer target, ServerPlayer rescuer) {
        HuntPlayerState ps = players.get(target.getUUID());
        if (ps == null) return;
        ps.revive();
        target.removeTag(DOWN_TAG);
        target.setCamera(target);
        target.setGameMode(GameType.ADVENTURE);
        target.setHealth(Math.max(8f, target.getMaxHealth() * 0.5f));
        refillFood(target.getFoodData());
        if (rescuer != null) {
            stats.recordRevive(rescuer.getUUID(), rescuer.getScoreboardName());
            broadcast("§a[救援] " + rescuer.getScoreboardName() + " 拉起了 " + target.getScoreboardName());
        }
    }

    private void eliminatePlayer(ServerPlayer p, HuntPlayerState ps) {
        ps.downed = false;
        ps.reviveProgressTicks = 0;
        ps.activeRescuer = null;
        ps.eliminated = true;
        p.removeTag(DOWN_TAG);
        p.setGameMode(GameType.SPECTATOR);
        broadcast("§7[阵亡] " + p.getScoreboardName() + " 失血阵亡，已进入观战（下个检查点自动复活）。");
    }

    private void finishVictory() {
        HuntGrading.Result grade = HuntGrading.evaluate(
                difficulty, elapsedSeconds(), map.parSeconds(),
                checkpoint.retriesUsed(), stats.totalDowns());
        List<HuntStats.Entry> ranked = stats.ranked();
        String mvpName = ranked.isEmpty() ? "" : ranked.get(0).name;
        if (!debugMode) HuntRecords.recordClear(clearId, map.id(), difficulty, grade, mvpName);
        if (com.sandrone.cs2pve.TerminalClearBridge.qualifiesHuntHardPlus(map.id(), debugMode, difficulty)) {
            com.sandrone.cs2pve.TerminalClearBridge.recordClear(level.getServer(), players.keySet(), "hunt");
        }
        broadcast("§6§l[通关] §f" + map.name() + "（" + difficulty.label + "） 评级：§e§l" + grade.rank().label
                + " §f| 分数 " + grade.score() + " | 耗时 " + grade.elapsedSeconds() + "s");
        for (int i = 0; i < Math.min(4, ranked.size()); i++) {
            HuntStats.Entry e = ranked.get(i);
            broadcast("  §7#" + (i + 1) + " §f" + e.name
                    + " §e" + String.format("%.1f%%", stats.dpsSharePct(e.uuid))
                    + " §7| 击杀 " + e.kills + " | 拆障 " + Math.round(e.objectiveDamage) + " | 救援 " + e.revives);
        }
        close("");
    }

    public boolean activateFrenzy(ServerPlayer player) {
        if (!isCombatant(player)) return false;
        return frenzy.activate(level, player, players.get(player.getUUID()), onlineMembers(), this);
    }

    public boolean chooseBranch(String id) {
        var stage = currentStage();
        if (!route.active() || stage.type() != HuntMapDef.StageType.BRANCH_CHOICE || !stage.next().contains(id)) return false;
        try {
            advance(id);
            return true;
        } catch (RuntimeException | LinkageError e) {
            abort(e);
            return false;
        }
    }

    public HuntBoss bossByEntity(LivingEntity entity) {
        for (var b : bosses) if (b.entity() == entity) return b;
        return null;
    }

    public boolean handleIncomingDamage(LivingEntity victim, DamageSource source, float amount) {
        if (ended || victim.level() != level) return false;
        var obj = destructibles.byEntity(victim);
        if (obj != null) {
            destructibles.handleDamage(level, obj, source, amount, this);
            return true;
        }
        var boss = bossByEntity(victim);
        if (boss != null) return boss.onIncomingDamage(level, source, amount, this);
        if (victim instanceof ServerPlayer p && hasMember(p.getUUID())) {
            if (!isCombatant(p) || source.getEntity() instanceof ServerPlayer) return true;
        } else if (horde.owns(victim) && source.getEntity() instanceof ServerPlayer p) {
            if (!isCombatant(p)) return true;
        }
        return false;
    }

    private record HordeHit(DamageSource source, float before) {}
    private final Map<LivingEntity, HordeHit> hits = new java.util.IdentityHashMap<>();

    void trackHordeHit(LivingEntity victim, DamageSource source) {
        if (!ended && victim.level() == level && source.getEntity() instanceof ServerPlayer player
                && isCombatant(player) && horde.owns(victim) && bossByEntity(victim) == null
                && destructibles.byEntity(victim) == null) {
            hits.put(victim, new HordeHit(source, victim.getHealth()));
        }
    }

    static float effectiveDamage(float before, float after, float applied) {
        if (!Float.isFinite(before) || !Float.isFinite(after) || !Float.isFinite(applied)) return 0;
        return Math.max(0, Math.min(applied, before - Math.max(0, after)));
    }

    void confirmHordeHit(LivingEntity victim, DamageSource source, float amount) {
        var hit = hits.get(victim);
        if (hit == null || hit.source() != source) return;
        hits.remove(victim);
        if (ended || !(source.getEntity() instanceof ServerPlayer player) || !isCombatant(player)) return;
        float applied = effectiveDamage(hit.before(), victim.getHealth(), amount);
        if (applied <= 0) return;
        stats.recordDamage(player.getUUID(), player.getScoreboardName(), applied, false, false);
        frenzy.addDamageCharge(players.get(player.getUUID()), applied, victim.getMaxHealth());
    }

    void clearUnconfirmedHits() {
        if (!hits.isEmpty()) hits.clear();
    }

    private static boolean hasHud(ServerPlayer player) {
        return HuntBossWire.connected(player) && player.connection.hasChannel(HuntWire.HudPayload.TYPE);
    }

    public String objectiveText() {
        return objectiveText(false);
    }

    private String objectiveText(boolean hud) {
        var stage = currentStage();
        if (stage == null) return "已完成";
        if (checkpoint.isVoting()) return "重试投票 " + checkpoint.voteSecondsLeft() + " 秒";
        if (!route.active()) {
            int arrived = present().size();
            if (arrived == 0) return stage.assembly() || stage.confirm() ? "前往集结区" : "前往下一处任务点";
            if (arrived < required()) return "集结 " + arrived + "/" + required();
            if (stage.confirm()) return "确认 " + route.confirmed() + "/" + required() + (hud ? "" : " /cs2hunt ready");
            return "队员已到达";
        }
        return switch (stage.type()) {
            case CLEAR_BREACH -> stage.arrival() != null && remaining(HuntDestructible.Kind.BARRICADE) > 0
                    ? "集中射击 0 号口路障" : (remaining(HuntDestructible.Kind.BARRICADE) > 0 ? "击穿路障 · " : "")
                    + "敌潮剩余 " + horde.remainingWave();
            case HOLD_TIMER -> stage.arrival() != null && inObjective() == 0
                    ? "计时暂停，返回防守区" : "守住防线 " + route.seconds() + " 秒";
            case ESCAPE_RUN -> "撤离 " + inObjective() + "/" + required() + " · " + route.seconds() + " 秒";
            case NEST_PURGE -> "清除母巢 · 剩余 " + remaining(HuntDestructible.Kind.NEST);
            case BOSS_ARENA -> "击败" + map.bosses().get(stage.bossId()).name();
            case BRANCH_CHOICE -> "选择前进分支";
        };
    }

    public void syncHudImmediate() {
        var stage = currentStage();
        if (stage == null || ended) return;
        List<HuntTelegraph> tele = new ArrayList<>();
        for (var b : bosses) {
            for (var t : b.telegraphs()) if (t.visibleOn(difficulty)) tele.add(t);
        }
        horde.collectWarnings(tele, difficulty);
        int timer = route.seconds() > 0 && !checkpoint.isVoting() ? route.seconds() : -1;
        String objective = objectiveText(true);
        String title = formatHudStageTitle(stage.act(), stage.name());
        var memberIds = new HashSet<UUID>();
        for (var p : onlineMembers()) {
            memberIds.add(p.getUUID());
            var ps = players.get(p.getUUID());
            HuntWire.sendHud(p, new HuntWire.HudPayload(
                    true, map.name(), title, objective,
                    graph.indexOfCurrent(), graph.totalStages(),
                    ps.coins, ps.frenzyCharge, ps.frenzyActiveTicks, ps.spec.id,
                    stats.dpsSharePct(p.getUUID()),
                    ps.attackLv, ps.healthLv, ps.handlingLv, ps.logisticsLv,
                    timer, isInSafehouse(p)));
            HuntEffects.telegraphs(this,p,tele);
            if (elapsedTicks % 20 == 0 && HuntBossWire.connected(p) && !p.connection.hasChannel(HuntWire.HudPayload.TYPE)) {
                p.displayClientMessage(Component.literal("§6" + title + " §f" + objectiveText()), true);
            }
        }
        for (var p : observers()) {
            if (!memberIds.contains(p.getUUID())) {
                HuntEffects.telegraphs(this,p,tele);
            }
        }
    }

    public void broadcast(String message) {
        var text = Component.literal(message);
        for (var p : onlineMembers()) p.sendSystemMessage(text);
    }

    public void debugJumpStage(String id) {
        debugMode = true;
        try {
            clearEncounter(null);
            checkpoint.resetVote();
            graph.jumpTo(id);
            route.debugJump(map, id);
            for (var p : onlineMembers()) {
                var ps = players.get(p.getUUID());
                ps.coins = Math.max(ps.coins, 2500);
                ps.revive();
                resetPlayer(p);
            }
            prepare(true);
            if (!ended) broadcast("§e[猎场] 已跳转至" + currentStage().name() + "，本局不计战绩。");
        } catch (RuntimeException | LinkageError e) {
            abort(e);
        }
    }

    public void debugSpawnBoss(String bossId) {
        HuntBossDef def = map.bosses().get(bossId);
        if (def == null) {
            Cs2CoopModels.LOGGER.warn("Unknown hunt boss {}", bossId);
            return;
        }
        for (var stage : map.stages()) {
            if (stage.bossId().equals(bossId) && stage.arena() != null) {
                debugJumpStage(stage.id());
                return;
            }
        }
        debugMode = true;
        try {
            clearBosses();
            var pos = area.hold(map.spawnOffset().add(new HuntMapDef.Vec3i(8, 0, 0)));
            bosses.add(new HuntBoss(level, def, pos, difficulty, startPlayerCount));
            stats.resetBossWindow();
            broadcast("§e[猎场] 已开启" + def.name() + "首领战，本局不计战绩。");
        } catch (RuntimeException | LinkageError e) {
            abort(e);
        }
    }

    private void clearBosses() {
        for (var b : bosses) b.kill();
        bosses.clear();
        defeated.clear();
        rewardedBossSlots.clear();
    }

    public void leave(ServerPlayer p) {
        UUID id = p.getUUID();
        if (players.remove(id) == null) return;
        checkpoint.remove(id);
        savedGear.remove(id);
        shopping.remove(id);
        if (entered.remove(id)) HuntReturn.restore(p);
        if (players.isEmpty()) close("");
        else broadcast("§7[猎场] " + p.getScoreboardName() + " 已离队，剩余 " + players.size() + " 人。");
    }

    private void abort(Throwable failure) {
        Cs2CoopModels.LOGGER.error("[cs2hunt] Aborting {} at {}", map.id(), graph.currentId(), failure);
        close("§c[猎场] 本局已中止，请联系管理员。");
    }

    public void close(String reason) {
        if (ended) return;
        ended = true;
        try {
            clearEncounter(null);
        } catch (RuntimeException | LinkageError failure) {
            Cs2CoopModels.LOGGER.error("[cs2hunt] Encounter cleanup failed", failure);
        } finally {
            try {
                gates.clear();
            } finally {
                area.clear();
            }
        }
        if (!entered.isEmpty()) HuntFairPlayBridge.clearBlood(server);
        for (var p : observers()) {
            HuntWire.sendTelegraphs(p, List.of());
        }
        for (var p : onlineMembers()) {
            if (reason != null && !reason.isEmpty()) p.sendSystemMessage(Component.literal(reason));
            if (entered.remove(p.getUUID())) HuntReturn.restore(p);
        }
        players.clear();
        savedGear.clear();
    }
}
