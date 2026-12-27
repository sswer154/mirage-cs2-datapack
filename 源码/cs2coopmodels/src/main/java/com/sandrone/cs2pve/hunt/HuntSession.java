package com.sandrone.cs2pve.hunt;

import com.sandrone.cs2coopmodels.Cs2CoopModels;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;

/** Full lifecycle coordinator for one active Hunt / Zombie Scenario match. */
public final class HuntSession {
    public static final String MEMBER_TAG = "cs2_hunt_member";
    public static final String DOWN_TAG = "cs2_hunt_down";
    public static final String ENTRY_INV_KEY = "cs2hunt:entry_inventory";
    private static final int DOWN_BLEED_TICKS = 400; // 20s

    public final MinecraftServer server;
    public final ServerLevel level;
    public final HuntMapDef map;
    public final HuntDifficulty difficulty;
    public final HuntMapDef.Vec3i anchor;
    public final HuntStageGraph graph;
    public final HuntDestructibleManager destructibles = new HuntDestructibleManager();
    public final HuntTrapManager traps = new HuntTrapManager();
    public final HuntHordeDirector horde = new HuntHordeDirector();
    public final HuntFrenzy frenzy = new HuntFrenzy();
    public final HuntCheckpoint checkpoint = new HuntCheckpoint();
    public final HuntStats stats = new HuntStats();

    private final Map<UUID, HuntPlayerState> players = new LinkedHashMap<>();
    private final List<HuntBoss> bosses = new ArrayList<>();
    private final int startPlayerCount;
    private int elapsedTicks;
    private int stageTicks;
    private int stageTimerRemaining;
    private int hudSyncTick;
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
        this.startPlayerCount = Math.max(1, squad.size());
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

    public List<ServerPlayer> onlineMembers() {
        List<ServerPlayer> list = new ArrayList<>();
        for (UUID id : players.keySet()) {
            ServerPlayer p = server.getPlayerList().getPlayer(id);
            if (p != null) list.add(p);
        }
        return list;
    }

    public List<ServerPlayer> livingMembers() {
        List<ServerPlayer> list = new ArrayList<>();
        for (ServerPlayer p : onlineMembers()) {
            HuntPlayerState st = players.get(p.getUUID());
            if (st != null && !st.downed && !st.eliminated && !p.isSpectator() && p.isAlive()) {
                list.add(p);
            }
        }
        return list;
    }

    public boolean begin() {
        List<ServerPlayer> squad = onlineMembers();
        if (squad.isEmpty()) return false;
        // Preflight inventories first before mutating any player
        for (ServerPlayer p : squad) {
            if (!HuntFairPlayBridge.preflightInventory(p)) {
                broadcast("§c[猎场] 无法开局：" + p.getScoreboardName() + " 的背包快照预检失败。");
                return false;
            }
        }
        HuntMapDef.Vec3i sp = map.spawnOffset().resolve(map.anchorOrigin(), anchor);
        for (ServerPlayer p : squad) {
            p.getPersistentData().putBoolean(ENTRY_INV_KEY, true);
            p.addTag(MEMBER_TAG);
            p.removeTag(DOWN_TAG);
            if (!HuntFairPlayBridge.saveInventory(p)) {
                Cs2CoopModels.LOGGER.error("[cs2hunt] saveInventory failed for {}", p.getUUID());
            }
            p.setGameMode(GameType.ADVENTURE);
            p.teleportTo(level, sp.x() + 0.5, sp.y(), sp.z() + 0.5, p.getYRot(), p.getXRot());
            p.setHealth(p.getMaxHealth());
            p.getFoodData().setFoodLevel(20);
            HuntShop.giveStarterLoadout(p);
            HuntPlayerState ps = players.get(p.getUUID());
            HuntFairPlayBridge.syncGunModifier(p, ps);
        }
        enterStage(graph.current(), false);
        broadcast("§6§l[猎场] §f" + map.name() + "（" + difficulty.label + "）开战！按 §eV§f 释放狂热大招。");
        return true;
    }

    public void debugJumpStage(String stageId) {
        debugMode = true;
        graph.jumpTo(stageId);
        // Grant sensible mid-game upgrades & coins in debug mode
        for (ServerPlayer p : onlineMembers()) {
            HuntPlayerState ps = players.get(p.getUUID());
            ps.coins = Math.max(ps.coins, 2500);
            HuntFairPlayBridge.syncGunModifier(p, ps);
        }
        enterStage(graph.current(), true);
        broadcast("§d[调试] 已跳转至阶段：" + stageId);
    }

    public void debugSpawnBoss(String bossId) {
        debugMode = true;
        HuntBossDef def = map.bosses().get(bossId);
        if (def == null) {
            broadcast("§c[调试] 未知 Boss：" + bossId);
            return;
        }
        clearBosses();
        HuntMapDef.Vec3i sp = map.spawnOffset().resolve(map.anchorOrigin(), anchor);
        HuntBoss boss = new HuntBoss(level, def, new BlockPos(sp.x() + 8, sp.y(), sp.z()),
                difficulty, startPlayerCount);
        bosses.add(boss);
        stats.resetBossWindow();
        broadcast("§d[调试] 已单开 Boss 战：" + def.name());
    }

    private void enterStage(HuntMapDef.StageDef stage, boolean teleportSquad) {
        if (stage == null) {
            finishVictory();
            return;
        }
        clearBosses();
        destructibles.clearAllAndRestoreBlocks(level);
        horde.clearAll();
        stageTicks = 0;
        stageTimerRemaining = stage.durationSeconds() * 20;
        traps.loadStage(map, stage, map.anchorOrigin(), anchor);

        if (stage.isCheckpoint() || checkpoint.stageId().isEmpty()) {
            int bonus = difficulty.checkpointCoinBonus(startPlayerCount, stage.checkpointCoins());
            for (ServerPlayer p : onlineMembers()) {
                HuntPlayerState ps = players.get(p.getUUID());
                if (ps != null) {
                    if (bonus > 0) ps.coins += bonus;
                    if (ps.eliminated || ps.downed || p.isSpectator()) {
                        revivePlayer(p, null);
                    }
                    HuntShop.applyHealthAttribute(p, ps, false);
                    p.setHealth(p.getMaxHealth());
                    HuntTaCZBridge.refillAmmo(p, HuntUpgrades.ammoRefillMultiplier(ps.logisticsLv), 60);
                }
            }
            checkpoint.save(stage.id(), players);
            HuntFairPlayBridge.clearBlood(server);
            if (bonus > 0) broadcast("§a[检查点] 已激活！全员回复/复活，获得 +" + bonus + " 金币。");
        }

        if (teleportSquad) {
            HuntMapDef.Vec3i tp = stage.teleportOffset().resolve(map.anchorOrigin(), anchor);
            for (ServerPlayer p : onlineMembers()) {
                p.teleportTo(level, tp.x() + 0.5, tp.y(), tp.z() + 0.5, p.getYRot(), p.getXRot());
            }
        }

        float objScale = difficulty.objectiveHpScale(startPlayerCount);
        for (String dId : stage.destructibleIds()) {
            HuntMapDef.DestructibleDef d = map.destructible(dId);
            if (d == null) continue;
            boolean initVuln = d.kind() != HuntDestructible.Kind.BOSS_PILLAR;
            destructibles.spawn(level, d, map.anchorOrigin(), anchor, objScale, initVuln);
        }

        if (stage.type() == HuntMapDef.StageType.BOSS_ARENA && !stage.bossId().isEmpty()) {
            HuntBossDef bDef = map.bosses().get(stage.bossId());
            if (bDef != null) {
                HuntMapDef.Vec3i bp = stage.objectivePos().resolve(map.anchorOrigin(), anchor);
                HuntBoss b = new HuntBoss(level, bDef, new BlockPos(bp.x(), bp.y(), bp.z()),
                        difficulty, startPlayerCount);
                bosses.add(b);
                stats.resetBossWindow();
                if (!bDef.twinId().isEmpty() && map.bosses().containsKey(bDef.twinId())) {
                    HuntBoss twin = new HuntBoss(level, map.bosses().get(bDef.twinId()),
                            new BlockPos(bp.x() + 5, bp.y(), bp.z()), difficulty, startPlayerCount);
                    bosses.add(twin);
                }
                broadcast("§4§l[Boss 战] " + bDef.name() + " 登场！");
            }
        }

        horde.loadStage(stage, difficulty, startPlayerCount, server.getTickCount());
        broadcast("§e[阶段 " + graph.indexOfCurrent() + "/" + graph.totalStages() + "] §f" + stage.name());
        syncHudImmediate();
    }

    public void tick() {
        if (ended) return;
        elapsedTicks++;
        stageTicks++;
        List<ServerPlayer> online = onlineMembers();
        if (online.isEmpty()) {
            close("全员离线，猎场结束。");
            return;
        }

        if (checkpoint.isVoting()) {
            var outcome = checkpoint.tickVote(difficulty, online.size());
            if (outcome == HuntCheckpoint.VoteOutcome.RETRY) {
                retryFromCheckpoint();
            } else if (outcome == HuntCheckpoint.VoteOutcome.QUIT) {
                close("§c[猎场] 团灭，已退出对局。");
            }
            return;
        }

        // Tick frenzy & downed bleed timers
        HuntBoss primaryBoss = bosses.isEmpty() ? null : bosses.get(0);
        for (ServerPlayer p : online) {
            HuntPlayerState ps = players.get(p.getUUID());
            if (ps == null) continue;
            frenzy.tick(level, p, ps, online, primaryBoss);
            if (ps.downed && !ps.eliminated) {
                ps.downRemainingTicks--;
                // Check nearby standing teammate rescue (within 2.8 blocks)
                for (ServerPlayer mate : livingMembers()) {
                    if (mate.distanceToSqr(p) <= 2.8 * 2.8) {
                        revivePlayer(p, mate);
                        break;
                    }
                }
                if (ps.downed && ps.downRemainingTicks <= 0) {
                    eliminatePlayer(p, ps);
                }
            }
        }

        List<ServerPlayer> living = livingMembers();
        if (living.isEmpty() && !debugMode) {
            checkpoint.beginWipeVote(difficulty);
            broadcast("§c§l[猎场] 小队团灭！输入 §e/cs2hunt vote retry§c 从检查点重试，或 §e/cs2hunt vote quit§c 结束（"
                    + checkpoint.voteSecondsLeft() + "s）。");
            return;
        }

        HuntMapDef.StageDef stage = graph.current();
        if (stage == null) return;

        traps.tick(level, living);
        destructibles.syncBarViewers(online);
        horde.tick(level, stage, difficulty, living, map.anchorOrigin(), anchor,
                server.getTickCount(), startPlayerCount);

        // Nest periodic spawning
        int now = server.getTickCount();
        for (var obj : destructibles.all()) {
            if (obj.def.kind() == HuntDestructible.Kind.NEST && !obj.state.isDestroyed() && now >= obj.nextSpawnTick) {
                String poolId = obj.def.spawnPool().isEmpty() ? "walker" : obj.def.spawnPool().get(0);
                horde.enqueue(poolId, 2);
                obj.nextSpawnTick = now + obj.def.spawnIntervalTicks();
            }
        }

        // Boss tick + twin sync
        for (HuntBoss b : bosses) {
            b.syncBar(online);
            b.tick(level, difficulty, living, this);
        }
        if (bosses.size() >= 2) {
            bosses.get(0).tickTwinLink(bosses.get(1), this);
            bosses.get(1).tickTwinLink(bosses.get(0), this);
        }

        // Check stage completion
        checkStageCompletion(stage, living);

        // Periodic HUD + Telegraph broadcast (4 Hz / every 5 ticks)
        hudSyncTick++;
        if (hudSyncTick >= 5) {
            hudSyncTick = 0;
            syncHudAndTelegraphs(online, stage);
        }
    }

    private void checkStageCompletion(HuntMapDef.StageDef stage, List<ServerPlayer> living) {
        switch (stage.type()) {
            case CLEAR_BREACH -> {
                boolean barriersCleared = destructibles.all().stream()
                        .filter(o -> o.def.kind() == HuntDestructible.Kind.BARRICADE)
                        .allMatch(o -> o.state.isDestroyed());
                if (barriersCleared && (stage.waveBudget() == 0 || horde.remainingTotal() == 0)) {
                    enterStage(graph.advance(null), false);
                }
            }
            case NEST_PURGE -> {
                boolean nestsCleared = destructibles.all().stream()
                        .filter(o -> o.def.kind() == HuntDestructible.Kind.NEST)
                        .allMatch(o -> o.state.isDestroyed());
                if (nestsCleared) enterStage(graph.advance(null), false);
            }
            case HOLD_TIMER -> {
                if (stageTimerRemaining > 0) {
                    stageTimerRemaining--;
                    if (stageTimerRemaining == 0) enterStage(graph.advance(null), false);
                }
            }
            case ESCAPE_RUN -> {
                if (stageTimerRemaining > 0) stageTimerRemaining--;
                else if (stageTicks % 20 == 0) {
                    for (ServerPlayer p : living) {
                        p.hurt(level.damageSources().magic(), 2.0f * difficulty.damageMultiplier);
                    }
                }
                HuntMapDef.Vec3i target = stage.objectivePos().resolve(map.anchorOrigin(), anchor);
                double rSq = stage.objectiveRadius() * stage.objectiveRadius();
                boolean reached = living.stream().anyMatch(p ->
                        p.position().distanceToSqr(target.x() + 0.5, target.y(), target.z() + 0.5) <= rSq);
                if (reached) enterStage(graph.advance(null), false);
            }
            case BOSS_ARENA -> {
                if (!bosses.isEmpty() && bosses.stream().noneMatch(HuntBoss::isAlive)) {
                    enterStage(graph.advance(null), false);
                }
            }
            case BRANCH_CHOICE -> {
                // Default advances after timer unless a branch was selected via command
                if (stageTimerRemaining > 0) {
                    stageTimerRemaining--;
                    if (stageTimerRemaining == 0) enterStage(graph.advance(null), false);
                }
            }
        }
    }

    public boolean isInSafehouse(ServerPlayer player) {
        if (debugMode) return true;
        for (var sh : map.safehouses()) {
            HuntMapDef.Vec3i sp = sh.pos().resolve(map.anchorOrigin(), anchor);
            double rSq = sh.radius() * sh.radius();
            if (player.position().distanceToSqr(sp.x() + 0.5, sp.y(), sp.z() + 0.5) <= rSq) {
                return true;
            }
        }
        return false;
    }

    public void rewardSquadCoins(int amount) {
        if (amount <= 0) return;
        for (HuntPlayerState ps : players.values()) ps.coins += amount;
    }

    public void rewardSquadFrenzy(int amount) {
        if (amount <= 0) return;
        for (HuntPlayerState ps : players.values()) ps.addFrenzyCharge(amount);
    }

    public void onBossDefeated(HuntBoss boss) {
        HuntStats.Entry mvp = stats.bossMvp();
        String mvpMsg = mvp == null ? "" : " | Boss MVP: §e" + mvp.name + "§f（"
                + String.format("%.1f%%", stats.bossWindowSharePct(mvp.uuid)) + "）";
        broadcast("§6§l[Boss 击破] §a" + boss.def().name() + " 已被消灭！" + mvpMsg);
        rewardSquadCoins(600);
    }

    public void onPillarBroken(String pillarId) {
        for (HuntBoss b : bosses) b.onPillarBroken(pillarId, this);
    }

    public void handleMobKill(ServerPlayer killer, LivingEntity victim, boolean headshot) {
        HuntPlayerState ps = players.get(killer.getUUID());
        if (ps == null) return;
        String arch = HuntHordeDirector.archetypeOf(victim);
        HuntConfig.EnemyDef def = HuntLoader.enemies().getOrDefault(arch,
                HuntConfig.EnemyDef.defaults().get("walker"));
        int coins = def.coinReward() + (headshot ? 10 : 0);
        ps.coins += coins;
        stats.recordKill(killer.getUUID(), killer.getScoreboardName(), headshot);
        frenzy.onKill(killer, ps, headshot);
        horde.onMobDeath(victim.getUUID());
    }

    public void handlePlayerLethalDamage(ServerPlayer player) {
        HuntPlayerState ps = players.get(player.getUUID());
        if (ps == null || ps.downed || ps.eliminated) return;
        ps.downed = true;
        ps.downRemainingTicks = DOWN_BLEED_TICKS;
        player.addTag(DOWN_TAG);
        player.setHealth(1.0f);
        stats.recordDown(player.getUUID(), player.getScoreboardName());
        broadcast("§c[倒地] " + player.getScoreboardName() + " 倒地！靠近 2.8 格即可救援（20s）");
    }

    public void revivePlayer(ServerPlayer target, ServerPlayer rescuer) {
        HuntPlayerState ps = players.get(target.getUUID());
        if (ps == null) return;
        ps.downed = false;
        ps.downRemainingTicks = 0;
        ps.eliminated = false;
        target.removeTag(DOWN_TAG);
        target.setGameMode(GameType.ADVENTURE);
        target.setHealth(Math.max(8f, target.getMaxHealth() * 0.5f));
        if (rescuer != null) {
            stats.recordRevive(rescuer.getUUID(), rescuer.getScoreboardName());
            broadcast("§a[救援] " + rescuer.getScoreboardName() + " 拉起了 " + target.getScoreboardName());
        }
    }

    private void eliminatePlayer(ServerPlayer p, HuntPlayerState ps) {
        ps.downed = false;
        ps.eliminated = true;
        p.removeTag(DOWN_TAG);
        p.setGameMode(GameType.SPECTATOR);
        broadcast("§7[阵亡] " + p.getScoreboardName() + " 失血阵亡，已进入观战（下个检查点自动复活）。");
    }

    private void retryFromCheckpoint() {
        String cpStage = checkpoint.stageId().isEmpty() ? map.stages().get(0).id() : checkpoint.stageId();
        for (ServerPlayer p : onlineMembers()) {
            HuntPlayerState ps = players.get(p.getUUID());
            if (ps != null) {
                ps.restore(checkpoint.snapshotOf(p.getUUID()));
                p.removeTag(DOWN_TAG);
                p.setGameMode(GameType.ADVENTURE);
                HuntShop.applyHealthAttribute(p, ps, false);
                p.setHealth(p.getMaxHealth());
                HuntFairPlayBridge.syncGunModifier(p, ps);
            }
        }
        graph.jumpTo(cpStage);
        enterStage(graph.current(), true);
        broadcast("§e[检查点重试] 已回溯至「" + cpStage + "」（已重试 " + checkpoint.retriesUsed() + " 次）。");
    }

    private void finishVictory() {
        HuntGrading.Result grade = HuntGrading.evaluate(
                difficulty, elapsedSeconds(), map.parSeconds(),
                checkpoint.retriesUsed(), stats.totalDowns());
        List<HuntStats.Entry> ranked = stats.ranked();
        String mvpName = ranked.isEmpty() ? "" : ranked.get(0).name;
        HuntRecords.recordClear(map.id(), difficulty, grade, mvpName);
        broadcast("§6§l[通关] §f" + map.name() + "（" + difficulty.label + "） 评级：§e§l" + grade.rank().label
                + " §f| 分数 " + grade.score() + " | 耗时 " + grade.elapsedSeconds() + "s");
        for (int i = 0; i < Math.min(4, ranked.size()); i++) {
            HuntStats.Entry e = ranked.get(i);
            broadcast("  §7#" + (i + 1) + " §f" + e.name
                    + " §e" + String.format("%.1f%%", stats.dpsSharePct(e.uuid))
                    + " §7| 击杀 " + e.kills + " | 拆障 " + Math.round(e.objectiveDamage) + " | 救援 " + e.revives);
        }
        close("§a[猎场] 本局结算完毕，已返回原背包。");
    }

    public boolean activateFrenzy(ServerPlayer player) {
        HuntPlayerState ps = players.get(player.getUUID());
        return frenzy.activate(level, player, ps, onlineMembers(), this);
    }

    public void chooseBranch(String branchStageId) {
        HuntMapDef.StageDef cur = graph.current();
        if (cur == null || cur.type() != HuntMapDef.StageType.BRANCH_CHOICE) return;
        if (cur.next().contains(branchStageId)) {
            enterStage(graph.advance(branchStageId), false);
        }
    }

    public HuntBoss bossByEntity(LivingEntity entity) {
        for (HuntBoss b : bosses) {
            if (b.entity() == entity) return b;
        }
        return null;
    }

    public boolean handleIncomingDamage(LivingEntity victim, DamageSource source, float amount) {
        HuntDestructibleManager.ActiveObjective obj = destructibles.byEntity(victim);
        if (obj != null) {
            destructibles.handleDamage(level, obj, source, amount, this);
            return true;
        }
        HuntBoss boss = bossByEntity(victim);
        if (boss != null) {
            return boss.onIncomingDamage(level, source, amount, this);
        }
        if (victim instanceof ServerPlayer sp && players.containsKey(sp.getUUID())) {
            HuntPlayerState ps = players.get(sp.getUUID());
            if (ps != null && ps.downed) return true;
            if (sp.getHealth() - amount <= 0f) {
                handlePlayerLethalDamage(sp);
                return true;
            }
        } else if (HuntHordeDirector.isHuntMob(victim) && source.getEntity() instanceof ServerPlayer sp) {
            stats.recordDamage(sp.getUUID(), sp.getScoreboardName(), amount, false, false);
            HuntPlayerState ps = players.get(sp.getUUID());
            frenzy.addDamageCharge(ps, amount, victim.getMaxHealth());
        }
        return false;
    }

    public void syncHudImmediate() {
        HuntMapDef.StageDef stage = graph.current();
        if (stage != null) syncHudAndTelegraphs(onlineMembers(), stage);
    }

    private void syncHudAndTelegraphs(List<ServerPlayer> online, HuntMapDef.StageDef stage) {
        List<HuntTelegraph> tele = new ArrayList<>();
        for (HuntBoss b : bosses) {
            for (HuntTelegraph t : b.telegraphs()) {
                if (t.visibleOn(difficulty)) tele.add(t);
            }
        }
        int timerSec = stageTimerRemaining > 0 ? Math.ceilDiv(stageTimerRemaining, 20) : -1;
        String objective = switch (stage.type()) {
            case CLEAR_BREACH -> "摧毁路障并清理敌潮";
            case HOLD_TIMER -> "守点坚持 " + Math.max(0, timerSec) + "s";
            case ESCAPE_RUN -> "限时撤离至目标点 " + Math.max(0, timerSec) + "s";
            case NEST_PURGE -> "清除剩余母巢";
            case BOSS_ARENA -> "击败 Boss";
            case BRANCH_CHOICE -> "选择前进分支";
        };
        for (ServerPlayer p : online) {
            HuntPlayerState ps = players.get(p.getUUID());
            if (ps == null) continue;
            HuntWire.sendHud(p, new HuntWire.HudPayload(
                    true, map.name(), stage.name(), objective,
                    graph.indexOfCurrent(), graph.totalStages(),
                    ps.coins, ps.frenzyCharge, ps.frenzyActiveTicks, ps.spec.id,
                    stats.dpsSharePct(p.getUUID()),
                    ps.attackLv, ps.healthLv, ps.handlingLv, ps.logisticsLv,
                    timerSec, isInSafehouse(p)));
            HuntWire.sendTelegraphs(p, tele);
        }
    }

    public void broadcast(String message) {
        Component c = Component.literal(message);
        for (ServerPlayer p : onlineMembers()) p.sendSystemMessage(c);
    }

    private void clearBosses() {
        for (HuntBoss b : bosses) b.kill();
        bosses.clear();
    }

    public void close(String reason) {
        if (ended) return;
        ended = true;
        clearBosses();
        horde.clearAll();
        traps.clear();
        destructibles.clearAllAndRestoreBlocks(level);
        HuntFairPlayBridge.clearBlood(server);
        for (ServerPlayer p : onlineMembers()) {
            if (reason != null && !reason.isEmpty()) p.sendSystemMessage(Component.literal(reason));
            HuntFairPlayBridge.clearGunModifier(p);
            var maxHp = p.getAttribute(Attributes.MAX_HEALTH);
            if (maxHp != null) maxHp.setBaseValue(20.0);
            p.setHealth(Math.min(p.getHealth(), 20.0f));
            HuntWire.sendHud(p, HuntWire.HudPayload.CLEAR);
            HuntWire.sendTelegraphs(p, List.of());
            boolean ok = HuntFairPlayBridge.restoreInventory(p);
            p.removeTag(MEMBER_TAG);
            p.removeTag(DOWN_TAG);
            if (ok) p.getPersistentData().remove(ENTRY_INV_KEY);
        }
    }
}
