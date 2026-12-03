package com.sandrone.cs2fairplay;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.ToDoubleFunction;
import java.util.function.ToLongFunction;
import net.minecraft.ChatFormatting;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.ScoreHolder;
import net.minecraft.world.scores.Scoreboard;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;

/**
 * Tracks per-match bomb statistics for #512 (headshots, first kill/death, multi-kills,
 * clutches 1v1..1v4+, weapon usage distribution, grenade/melee kills, ADR, and team kills)
 * and publishes a snapshot into CommandStorage for cs2shop MatchHistory (#513).
 */
final class BombMatchTracker {
    static final ResourceLocation SNAPSHOT_STORAGE = ResourceLocation.fromNamespaceAndPath("cs2", "match_stats_snapshot");
    private static final Map<MinecraftServer, BombMatchTracker> TRACKERS = new WeakHashMap<>();

    private boolean active;
    private MatchReview.Config reviewConfig;
    private boolean roundActive;
    private boolean firstKillRecorded;
    private int roundStartedT;
    private int roundStartedCT;
    private final Map<UUID, MatchRow> players = new LinkedHashMap<>();
    private final Map<UUID, RoundRow> currentRound = new HashMap<>();

    private BombMatchTracker() {}

    static BombMatchTracker of(MinecraftServer server) {
        return TRACKERS.computeIfAbsent(server, ignored -> new BombMatchTracker());
    }

    static int begin(MinecraftServer server) {
        var tracker = of(server);
        tracker.players.clear();
        tracker.currentRound.clear();
        tracker.active = true;
        tracker.roundActive = false;
        tracker.firstKillRecorded = false;
        tracker.roundStartedT = 0;
        tracker.roundStartedCT = 0;
        tracker.reviewConfig = null;
        server.getCommandStorage().set(SNAPSHOT_STORAGE, new CompoundTag());
        return 1;
    }

    static int abort(MinecraftServer server) {
        InputAuditServer.discardPendingReview();
        var tracker = of(server);
        tracker.players.clear();
        tracker.currentRound.clear();
        tracker.active = false;
        tracker.roundActive = false;
        tracker.firstKillRecorded = false;
        server.getCommandStorage().set(SNAPSHOT_STORAGE, new CompoundTag());
        return 1;
    }

    static int roundStart(MinecraftServer server) {
        var tracker = of(server);
        if (!tracker.active) {
            tracker.active = true;
        }
        tracker.currentRound.clear();
        tracker.roundActive = true;
        tracker.firstKillRecorded = false;
        tracker.roundStartedT = 0;
        tracker.roundStartedCT = 0;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!isInMatch(server, player)) continue;
            int team = team(server, player);
            if (team != 1 && team != 2) continue;
            if (score(server, player.getScoreboardName(), "cs2_alive") == 1) {
                if (team == 1) tracker.roundStartedT++;
                else tracker.roundStartedCT++;
                tracker.ensurePlayer(player);
                var row = new RoundRow(team);
                row.lifeStart = server.getTickCount();
                if (!player.isSpectator()) row.weapons.recordStartingLoadout(player);
                tracker.currentRound.put(player.getUUID(), row);
            }
        }
        return 1;
    }

    static int roundRollback(MinecraftServer server) {
        var tracker = of(server);
        tracker.currentRound.clear();
        tracker.roundActive = false;
        tracker.firstKillRecorded = false;
        return 1;
    }

    static int roundEnd(MinecraftServer server) {
        var tracker = of(server);
        if (!tracker.roundActive) return 0;
        int winner = score(server, "#winner", "cs2_counts");
        tracker.commitCurrentRound(server, winner, true);
        return 1;
    }

    static WeaponStats weaponStatsForUse(ServerPlayer player) {
        var server = player.getServer();
        if (server == null || !MatchFairPlay.formal(server) || !isInMatch(server, player)) return null;
        int state = score(server, "#state", "cs2_state");
        if (state != 3 && state != 4) return null;
        int team = team(server, player);
        if (team != 1 && team != 2) return null;
        var tracker = of(server);
        return tracker.roundActive ? tracker.trackWeapons(player, team) : null;
    }

    private WeaponStats trackWeapons(ServerPlayer player, int team) {
        ensurePlayer(player);
        return currentRound.computeIfAbsent(player.getUUID(), id -> new RoundRow(team)).weapons;
    }

    static void onLivingDamagePost(LivingDamageEvent.Post event) {
        Deathmatch.recordBotHit(event.getEntity(), event.getSource());
        if (!(event.getEntity() instanceof ServerPlayer victim) || event.getNewDamage() <= 0.0F) {
            return;
        }
        MinecraftServer server = victim.getServer();
        if (server == null) return;
        DamageSource source = event.getSource();
        TaczHitAttribution.Hit gunHit = TaczHitAttribution.peek(victim, source);
        Entity attackerEntity = gunHit != null ? gunHit.attacker()
                : (source.getEntity() != null ? source.getEntity() : source.getDirectEntity());
        if (!(attackerEntity instanceof ServerPlayer attacker) || attacker == victim) return;
        if (Deathmatch.recordWeaponHit(attacker, victim, source, gunHit, event.getNewDamage())) return;
        int state = score(server, "#state", "cs2_state");
        if ((state != 3 && state != 4) || !isInMatch(server, victim) || !isInMatch(server, attacker)) return;
        int attackerTeam = team(server, attacker);
        int victimTeam = team(server, victim);
        if ((attackerTeam != 1 && attackerTeam != 2) || (victimTeam != 1 && victimTeam != 2)
                || attackerTeam == victimTeam) {
            return;
        }

        var tracker = of(server);
        if (!tracker.active) tracker.active = true;
        if (!tracker.roundActive) tracker.roundActive = true;
        tracker.ensurePlayer(attacker);
        RoundRow rd = tracker.currentRound.computeIfAbsent(attacker.getUUID(), id -> new RoundRow(attackerTeam));
        rd.damage += event.getNewDamage();

        rd.weapons.hit(source, gunHit, event.getNewDamage());
        if (gunHit != null) {
            InputAuditServer.onShootDamageSettled(attacker, victim, gunHit.bullet().getId(),
                    gunHit.gunId().toString(), event.getNewDamage(), gunHit.headshot());
            if (gunHit.countForStats()) {
                InputAuditServer.confirmedGunHit(attacker, victim, event.getNewDamage());
            }
        }
    }

    static void endLife(MinecraftServer server, ServerPlayer player) {
        var tracker = of(server);
        var row = tracker.currentRound.get(player.getUUID());
        if (row != null && row.lifeStart >= 0 && row.lifeEnd < 0) row.lifeEnd = server.getTickCount();
    }

    static void recordEnemyKill(MinecraftServer server, ServerPlayer killer, ServerPlayer victim,
                                int killerTeam, int victimTeam, boolean grenade, boolean melee, boolean headshot,
                                DamageSource source, TaczHitAttribution.Hit gunHit) {
        var tracker = of(server);
        if (!tracker.active) tracker.active = true;
        if (!tracker.roundActive) tracker.roundActive = true;
        tracker.ensurePlayer(killer);
        tracker.ensurePlayer(victim);
        RoundRow killerRow = tracker.currentRound.computeIfAbsent(killer.getUUID(), id -> new RoundRow(killerTeam));
        RoundRow victimRow = tracker.currentRound.computeIfAbsent(victim.getUUID(), id -> new RoundRow(victimTeam));
        killerRow.kills++;
        killerRow.longestKill = Math.max(killerRow.longestKill, killer.distanceTo(victim));
        killerRow.weapons.kill(source, gunHit);
        if (grenade) killerRow.grenadeKills++;
        if (melee) killerRow.meleeKills++;
        if (headshot) killerRow.headshotKills++;
        if (!tracker.firstKillRecorded) {
            tracker.firstKillRecorded = true;
            killerRow.firstKills++;
            victimRow.firstDeaths++;
        }
        tracker.checkClutches(server, victim, victimTeam);
    }

    static void recordTeamKill(MinecraftServer server, ServerPlayer killer, ServerPlayer victim, int team) {
        var tracker = of(server);
        if (!tracker.active) tracker.active = true;
        if (!tracker.roundActive) tracker.roundActive = true;
        tracker.ensurePlayer(killer);
        tracker.ensurePlayer(victim);
        RoundRow killerRow = tracker.currentRound.computeIfAbsent(killer.getUUID(), id -> new RoundRow(team));
        killerRow.teamKills++;
        killerRow.tkVictims.merge(victim.getScoreboardName(), 1L, Long::sum);
        tracker.checkClutches(server, victim, team);
    }

    static void recordOtherDeath(MinecraftServer server, ServerPlayer victim, int victimTeam) {
        var tracker = of(server);
        if (!tracker.active || !tracker.roundActive) return;
        tracker.checkClutches(server, victim, victimTeam);
    }

    static int announceAndExport(MinecraftServer server) {
        var tracker = of(server);
        if (tracker.roundActive) {
            tracker.commitCurrentRound(server, 0, false);
        }
        var board = server.getScoreboard();
        var inMatch = board.getObjective("cs2_inmatch");
        // Ensure all online/scoreboard match participants have entries and up-to-date kills/deaths.
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (isInMatch(server, player)) {
                tracker.ensurePlayer(player);
            }
        }
        List<MatchRow> participants = new ArrayList<>();
        for (MatchRow row : tracker.players.values()) {
            // Keep kills synced with scoreboard in case tracker started mid-match.
            int sbKills = score(server, row.name, "cs2_kills");
            if (sbKills > row.kills) row.kills = sbKills;
            int sbGrenade = score(server, row.name, "cs2_grenade_kills");
            if (sbGrenade > row.grenadeKills) row.grenadeKills = sbGrenade;
            int sbMelee = score(server, row.name, "cs2_melee_kills");
            if (sbMelee > row.meleeKills) row.meleeKills = sbMelee;
            int sbHeadshot = score(server, row.name, "cs2_headshot_kills");
            if (sbHeadshot > row.headshotKills) row.headshotKills = sbHeadshot;
            int sbPlants = score(server, row.name, "cs2_plants");
            if (sbPlants > row.plants) row.plants = sbPlants;
            int sbDefuses = score(server, row.name, "cs2_defuses");
            if (sbDefuses > row.defuses) row.defuses = sbDefuses;
            row.clutchDefuses = score(server, row.name, "cs2_clutch_defuse");
            if (inMatch == null || score(server, row.name, "cs2_inmatch") == 1 || row.roundsPlayed > 0 || row.kills > 0) {
                participants.add(row);
            }
        }

        // Compute all titles (ties all displayed per #512; 0 omitted; topKills min 3).
        TitleResult topKills = pickMaxLong(participants, r -> r.kills, 3);
        TitleResult topGrenade = pickMaxLong(participants, r -> r.grenadeKills, 1);
        TitleResult topMelee = pickMaxLong(participants, r -> r.meleeKills, 1);
        TitleResult topHeadshot = pickMaxLong(participants, r -> r.headshotKills, 1);
        TitleResult topFirstKill = pickMaxLong(participants, r -> r.firstKills, 1);
        TitleResult topMultiKill = pickMaxLong(participants, MatchRow::multiKillsTotal, 1);
        TitleResult topClutch = pickMaxLong(participants, MatchRow::clutchWinsTotal, 1);
        AdrTitleResult topAdr = pickMaxAdr(participants);
        TitleResult topTk = pickMaxLong(participants, r -> r.teamKills, 1);
        TitleResult topSniper = pickMaxLong(participants, r -> Math.round(r.longestKill), 51);
        boolean bombMode = "bomb".equals(lobbyMode(server));
        TitleResult topPlant = bombMode ? pickMaxLong(participants, r -> r.plants, 1) : new TitleResult(0, List.of(), Set.of());
        TitleResult topDefuse = bombMode ? pickMaxLong(participants, r -> r.defuses, 1) : new TitleResult(0, List.of(), Set.of());
        java.util.Map<UUID, Integer> titleCounts = new HashMap<>();
        for (var ids : List.of(topKills.ids(), topGrenade.ids(), topMelee.ids(), topHeadshot.ids(),
                topFirstKill.ids(), topMultiKill.ids(), topClutch.ids(), topAdr.ids(), topTk.ids(), topSniper.ids())) {
            for (UUID id : ids) titleCounts.merge(id, 1, Integer::sum);
        }
        AllRounderResult allRounder = pickMostTitles(participants, titleCounts);

        // Broadcast announcements.
        if (topKills.winners().isEmpty()) {
            broadcast(server, board, Component.literal("本场没有产生 1st（需至少 3 杀）。").withStyle(ChatFormatting.GRAY));
        } else {
            broadcastTitle(server, board, "1st：", topKills.winners(), topKills.value() + " 杀");
        }
        if (!topGrenade.winners().isEmpty()) {
            broadcastTitle(server, board, "最佳掷弹兵：", topGrenade.winners(), topGrenade.value() + " 杀");
        }
        if (!topMelee.winners().isEmpty()) {
            broadcastTitle(server, board, "刀锋战士：", topMelee.winners(), topMelee.value() + " 杀");
        }
        if (!topHeadshot.winners().isEmpty()) {
            broadcastTitle(server, board, "猎头者：", topHeadshot.winners(), "爆头 " + topHeadshot.value() + " 个");
        }
        if (!topFirstKill.winners().isEmpty()) {
            broadcastTitle(server, board, "先声夺人：", topFirstKill.winners(), topFirstKill.value() + " 次");
        }
        if (!topMultiKill.winners().isEmpty()) {
            broadcastTitle(server, board, "陆战英豪：", topMultiKill.winners(), topMultiKill.value() + " 次");
        }
        if (!topClutch.winners().isEmpty()) {
            broadcastTitle(server, board, "残局大师：", topClutch.winners(), topClutch.value() + " 胜");
        }
        if (!topAdr.winners().isEmpty()) {
            broadcastTitle(server, board, "橘雪莉奖：", topAdr.winners(),
                    String.format(Locale.ROOT, "%.1f ADR", topAdr.adr()));
        }
        if (!topTk.winners().isEmpty()) {
            broadcastTitle(server, board, "队友杀手：", topTk.winners(), topTk.value() + " 次");
        }
        if (!topSniper.winners().isEmpty()) {
            broadcastTitle(server, board, "神射手：", topSniper.winners(), topSniper.value() + " 米击杀");
        }
        if (!topPlant.winners().isEmpty()) {
            broadcastTitle(server, board, "爆炸物专家：", topPlant.winners(), topPlant.value() + " 次");
        }
        if (!topDefuse.winners().isEmpty()) {
            broadcastTitle(server, board, "拆弹专家：", topDefuse.winners(), topDefuse.value() + " 次");
        }
        if (bombMode) {
            var heroes = participants.stream().filter(row -> row.clutchDefuses > 0)
                    .sorted(Comparator.comparingLong((MatchRow row) -> row.clutchDefuses).reversed()
                            .thenComparing(row -> row.name, String.CASE_INSENSITIVE_ORDER))
                    .map(row -> row.name + " " + row.clutchDefuses + " 次").toList();
            if (!heroes.isEmpty()) broadcast(server, board,
                    Component.literal("救火英雄 · " + String.join("、", heroes)).withStyle(ChatFormatting.GOLD));
        }
        if (!allRounder.winners().isEmpty()) {
            broadcastTitle(server, board, "全能战士：", allRounder.winners(), "共 " + allRounder.rankSum() + " 个称号");
        }

        // Export snapshot into CommandStorage for cs2shop MatchHistory.finish().
        CompoundTag snapshot = new CompoundTag();
        ListTag list = new ListTag();
        for (MatchRow row : participants) {
            CompoundTag tag = row.toTag();
            tag.putBoolean("TopKills", topKills.ids().contains(row.uuid));
            tag.putBoolean("TopGrenade", topGrenade.ids().contains(row.uuid));
            tag.putBoolean("TopMelee", topMelee.ids().contains(row.uuid));
            tag.putBoolean("TopHeadshot", topHeadshot.ids().contains(row.uuid));
            tag.putBoolean("TopFirstKill", topFirstKill.ids().contains(row.uuid));
            tag.putBoolean("TopMultiKill", topMultiKill.ids().contains(row.uuid));
            tag.putBoolean("TopClutch", topClutch.ids().contains(row.uuid));
            tag.putBoolean("TopAdr", topAdr.ids().contains(row.uuid));
            tag.putBoolean("TopTk", topTk.ids().contains(row.uuid));
            tag.putBoolean("TopSniper", topSniper.ids().contains(row.uuid));
            tag.putBoolean("TopPlant", topPlant.ids().contains(row.uuid));
            tag.putBoolean("TopDefuse", topDefuse.ids().contains(row.uuid));
            tag.putBoolean("AllRounder", allRounder.ids().contains(row.uuid));
            list.add(tag);
        }
        snapshot.put("Players", list);
        server.getCommandStorage().set(SNAPSHOT_STORAGE, snapshot);

        if (tracker.active && score(server, "#state", "cs2_state") == 7
                && score(server, "#solo", "cs2_counts") == 0) tracker.writeReview(server, participants);
        tracker.active = false;
        return topKills.winners().size();
    }

    static void sampleReview(MinecraftServer server) {
        int tick = server.getTickCount();
        if (tick % OccludedTracking.INTERVAL != 0 || !MatchFairPlay.formal(server)) return;
        var tracker = TRACKERS.get(server);
        if (tracker == null || !tracker.active || !tracker.roundActive) return;
        if (!reviewCombat(server)) return;
        var config = tracker.reviewConfig();
        if (!config.enabled()) return;
        var players = server.getPlayerList().getPlayers().stream()
                .filter(MatchFairPlay::participant)
                .filter(player -> player.isAlive() && !player.isSpectator()
                        && score(server, player.getScoreboardName(), "cs2_alive") == 1)
                .toList();
        for (var player : players) {
            var row = tracker.currentRound.get(player.getUUID());
            if (row == null) continue;
            var episode = row.occludedTracking.sample(player, players, tick, config);
            if (episode != null) {
                var target = server.getPlayerList().getPlayer(episode.target());
                if (target != null) {
                    InputAuditServer.onOccludedEpisode(server, player, target, episode, config);
                }
            }
        }
    }

    static boolean reviewCombat(MinecraftServer server) {
        int phase = score(server, "#state", "cs2_state");
        return (phase == 3 || phase == 4) && score(server, "#paused", "cs2_counts") != 1;
    }

    private MatchReview.Config reviewConfig() {
        if (reviewConfig == null) reviewConfig = MatchReview.loadConfig();
        return reviewConfig;
    }

    private void writeReview(MinecraftServer server, List<MatchRow> participants) {
        try {
            var match = InputAuditServer.takeReviewMatch(server);
            var config = reviewConfig();
            var findings = new ArrayList<MatchReview.Subject>();
            for (var row : participants) {
                if (!config.enabled() || row.occludedTracking.size() < config.minEpisodes()) continue;
                var files = new ArrayList<String>();
                String playerId = AuditCompare.filePlayerId(row.name);
                for (String suffix : List.of(".server.tsv", ".client.tsv", ".review.txt")) {
                    var path = AuditCompare.file(match.path, row.uuid, playerId, suffix);
                    if (java.nio.file.Files.isRegularFile(path) || (match.upload && !suffix.equals(".server.tsv"))) {
                        files.add(path.getFileName().toString());
                    }
                }
                findings.add(new MatchReview.Subject(row.uuid, row.name, "occluded_target_tracking",
                        List.copyOf(row.occludedTracking), List.copyOf(files)));
            }
            MatchReview.write(match.path, match.start, config, findings, match.evidenceFiles());
            match.timeline.write(match.path, match.start);
            match.screening.write(match.path, match.start, config);
        } catch (java.io.IOException error) {
            Cs2FairPlay.LOGGER.warn("Could not prepare CS2 match review directory", error);
        }
    }

    private void commitCurrentRound(MinecraftServer server, int winner, boolean countRound) {
        for (var entry : currentRound.entrySet()) {
            UUID uuid = entry.getKey();
            RoundRow rd = entry.getValue();
            MatchRow row = players.get(uuid);
            if (row == null) continue;
            if (countRound) row.roundsPlayed++;
            if (rd.lifeStart >= 0) {
                int life = Math.max(0, (rd.lifeEnd < 0 ? server.getTickCount() : rd.lifeEnd) - rd.lifeStart);
                row.lives++;
                row.aliveTicks += life;
                row.longestLife = Math.max(row.longestLife, life);
            }
            row.kills += rd.kills;
            row.grenadeKills += rd.grenadeKills;
            row.meleeKills += rd.meleeKills;
            row.headshotKills += rd.headshotKills;
            row.firstKills += rd.firstKills;
            row.firstDeaths += rd.firstDeaths;
            row.totalDamage += rd.damage;
            row.longestKill = Math.max(row.longestKill, rd.longestKill);
            row.weapons.add(rd.weapons);
            for (var episode : rd.occludedTracking.evidence()) {
                if (row.occludedTracking.size() == OccludedTracking.MAX_EVIDENCE) break;
                row.occludedTracking.add(episode);
            }
            row.teamKills += rd.teamKills;
            rd.tkVictims.forEach((victim, count) -> row.tkVictims.merge(victim, count, Long::sum));
            if (rd.kills == 2) row.multi2k++;
            else if (rd.kills == 3) row.multi3k++;
            else if (rd.kills == 4) row.multi4k++;
            else if (rd.kills >= 5) row.ace++;
            if (rd.clutchTier >= 1 && rd.clutchTier <= 4) {
                int idx = rd.clutchTier - 1;
                row.clutchAttempts[idx]++;
                if (countRound && winner == rd.clutchTeam) {
                    ServerPlayer online = server.getPlayerList().getPlayer(uuid);
                    boolean survived = online != null
                            ? (online.isAlive() && !online.isSpectator() && score(server, online.getScoreboardName(), "cs2_alive") == 1)
                            : score(server, row.name, "cs2_alive") == 1;
                    if (survived) {
                        row.clutchWins[idx]++;
                    }
                }
            }
        }
        currentRound.clear();
        roundActive = false;
        firstKillRecorded = false;
    }

    private void checkClutches(MinecraftServer server, ServerPlayer dyingPlayer, int dyingTeam) {
        List<ServerPlayer> livingT = new ArrayList<>();
        List<ServerPlayer> livingCT = new ArrayList<>();
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            if (p == dyingPlayer || !p.isAlive() || p.isSpectator() || !isInMatch(server, p)) continue;
            if (score(server, p.getScoreboardName(), "cs2_alive") != 1) continue;
            int t = team(server, p);
            if (t == 1) livingT.add(p);
            else if (t == 2) livingCT.add(p);
        }
        if (livingT.size() == 1 && !livingCT.isEmpty() && (roundStartedT >= 2 || dyingTeam == 1)) {
            markClutch(livingT.getFirst(), 1, livingCT.size());
        }
        if (livingCT.size() == 1 && !livingT.isEmpty() && (roundStartedCT >= 2 || dyingTeam == 2)) {
            markClutch(livingCT.getFirst(), 2, livingT.size());
        }
    }

    private void markClutch(ServerPlayer survivor, int survivorTeam, int enemiesRemaining) {
        ensurePlayer(survivor);
        RoundRow rd = currentRound.computeIfAbsent(survivor.getUUID(), id -> new RoundRow(survivorTeam));
        if (rd.clutchTier == 0 && enemiesRemaining >= 1) {
            rd.clutchTier = Math.min(4, enemiesRemaining);
            rd.clutchTeam = survivorTeam;
        }
    }

    private MatchRow ensurePlayer(ServerPlayer player) {
        return players.compute(player.getUUID(), (id, existing) -> {
            if (existing == null) return new MatchRow(id, player.getScoreboardName());
            existing.name = player.getScoreboardName();
            return existing;
        });
    }

    private static TitleResult pickMaxLong(List<MatchRow> rows, ToLongFunction<MatchRow> extractor, long minVal) {
        long best = minVal - 1;
        List<MatchRow> winners = new ArrayList<>();
        for (MatchRow row : rows) {
            long v = extractor.applyAsLong(row);
            if (v < minVal || v < best) continue;
            if (v > best) {
                best = v;
                winners.clear();
            }
            winners.add(row);
        }
        winners.sort(Comparator.comparing(r -> r.name));
        Set<UUID> ids = new HashSet<>();
        List<String> names = new ArrayList<>();
        for (MatchRow row : winners) {
            ids.add(row.uuid);
            names.add(row.name);
        }
        return new TitleResult(best, names, ids);
    }

    private static AdrTitleResult pickMaxAdr(List<MatchRow> rows) {
        double best = 0.0;
        List<MatchRow> winners = new ArrayList<>();
        for (MatchRow row : rows) {
            double adr = row.adr();
            if (adr <= 0.0) continue;
            // Compare at 0.1 ADR display precision to avoid floating-point mismatch on ties.
            double rounded = Math.round(adr * 10.0) / 10.0;
            if (rounded > best + 1e-6) {
                best = rounded;
                winners.clear();
                winners.add(row);
            } else if (Math.abs(rounded - best) <= 1e-6) {
                winners.add(row);
            }
        }
        winners.sort(Comparator.comparing(r -> r.name));
        Set<UUID> ids = new HashSet<>();
        List<String> names = new ArrayList<>();
        for (MatchRow row : winners) {
            ids.add(row.uuid);
            names.add(row.name);
        }
        return new AdrTitleResult(best, names, ids);
    }

    private static AllRounderResult pickMostTitles(List<MatchRow> rows, java.util.Map<UUID, Integer> counts) {
        int best = 2;
        List<MatchRow> winners = new ArrayList<>();
        for (MatchRow row : rows) {
            int count = counts.getOrDefault(row.uuid, 0);
            if (count < 3) continue;
            if (count > best) {
                best = count;
                winners.clear();
                winners.add(row);
            } else if (count == best) {
                winners.add(row);
            }
        }
        if (winners.isEmpty()) return new AllRounderResult(0, List.of(), Set.of());
        winners.sort(Comparator.comparing(r -> r.name));
        Set<UUID> ids = new HashSet<>();
        List<String> names = new ArrayList<>();
        for (MatchRow row : winners) {
            ids.add(row.uuid);
            names.add(row.name);
        }
        return new AllRounderResult(best, names, ids);
    }

    @Deprecated
    private static AllRounderResult pickAllRounder(List<MatchRow> rows) {
        List<MatchRow> eligible = rows.stream()
                .filter(r -> r.roundsPlayed > 0 && (r.kills > 0 || r.firstKills > 0 || r.clutchWinsTotal() > 0 || r.totalDamage > 0.0))
                .toList();
        if (eligible.isEmpty()) {
            return new AllRounderResult(0, List.of(), Set.of());
        }
        Map<UUID, Integer> rankKills = competitionRanks(eligible, r -> (double) r.kills);
        Map<UUID, Integer> rankFirst = competitionRanks(eligible, r -> (double) r.firstKills);
        Map<UUID, Integer> rankClutch = competitionRanks(eligible, r -> (double) r.clutchWinsTotal());
        Map<UUID, Integer> rankAdr = competitionRanks(eligible, r -> Math.round(r.adr() * 10.0) / 10.0);

        int bestSum = Integer.MAX_VALUE;
        List<MatchRow> winners = new ArrayList<>();
        for (MatchRow row : eligible) {
            int sum = rankKills.get(row.uuid) + rankFirst.get(row.uuid)
                    + rankClutch.get(row.uuid) + rankAdr.get(row.uuid);
            if (sum < bestSum) {
                bestSum = sum;
                winners.clear();
                winners.add(row);
            } else if (sum == bestSum) {
                winners.add(row);
            }
        }
        winners.sort(Comparator.comparing(r -> r.name));
        Set<UUID> ids = new HashSet<>();
        List<String> names = new ArrayList<>();
        for (MatchRow row : winners) {
            ids.add(row.uuid);
            names.add(row.name);
        }
        return new AllRounderResult(bestSum, names, ids);
    }

    private static Map<UUID, Integer> competitionRanks(List<MatchRow> rows, ToDoubleFunction<MatchRow> metric) {
        List<MatchRow> sorted = new ArrayList<>(rows);
        sorted.sort((a, b) -> Double.compare(metric.applyAsDouble(b), metric.applyAsDouble(a)));
        Map<UUID, Integer> ranks = new HashMap<>();
        int rank = 1;
        for (int i = 0; i < sorted.size(); i++) {
            if (i > 0 && Math.abs(metric.applyAsDouble(sorted.get(i)) - metric.applyAsDouble(sorted.get(i - 1))) > 1e-6) {
                rank = i + 1;
            }
            ranks.put(sorted.get(i).uuid, rank);
        }
        return ranks;
    }

    private static void broadcastTitle(MinecraftServer server, Scoreboard board, String title,
                                       List<String> leaders, String suffix) {
        var message = Component.literal(title).withStyle(ChatFormatting.GOLD);
        for (int i = 0; i < leaders.size(); i++) {
            if (i != 0) message.append(Component.literal("、").withStyle(ChatFormatting.GRAY));
            String name = leaders.get(i);
            var player = server.getPlayerList().getPlayerByName(name);
            message.append(player == null ? Component.literal(name).withStyle(ChatFormatting.YELLOW) : player.getDisplayName());
        }
        message.append(Component.literal("  " + suffix).withStyle(ChatFormatting.GOLD));
        broadcast(server, board, message);
    }

    private static void broadcast(MinecraftServer server, Scoreboard board, Component message) {
        var inMatch = board.getObjective("cs2_inmatch");
        for (var player : server.getPlayerList().getPlayers()) {
            var score = inMatch == null ? null : board.getPlayerScoreInfo(player, inMatch);
            boolean caster = player.getTeam() != null && "cs2_cast".equals(player.getTeam().getName());
            if ((score != null && score.value() == 1) || caster) {
                player.sendSystemMessage(message);
            }
        }
    }

    private static boolean isInMatch(MinecraftServer server, ServerPlayer player) {
        return score(server, player.getScoreboardName(), "cs2_inmatch") == 1;
    }

    private static int team(MinecraftServer server, ServerPlayer player) {
        return score(server, player.getScoreboardName(), "cs2_team");
    }

    private static String lobbyMode(MinecraftServer server) {
        var storage = server.getCommandStorage().get(net.minecraft.resources.ResourceLocation
                .fromNamespaceAndPath("cs2", "lobby"));
        if (storage == null || !storage.contains("mode")) return "bomb";
        return storage.getString("mode");
    }

    private static int score(MinecraftServer server, String holderName, String objectiveName) {
        Scoreboard scoreboard = server.getScoreboard();
        Objective objective = scoreboard.getObjective(objectiveName);
        if (objective == null) return 0;
        var info = scoreboard.getPlayerScoreInfo(ScoreHolder.forNameOnly(holderName), objective);
        return info == null ? 0 : info.value();
    }

    private record TitleResult(long value, List<String> winners, Set<UUID> ids) {}
    private record AdrTitleResult(double adr, List<String> winners, Set<UUID> ids) {}
    private record AllRounderResult(int rankSum, List<String> winners, Set<UUID> ids) {}

    private static final class RoundRow {
        final int team;
        int lifeStart = -1;
        int lifeEnd = -1;
        final OccludedTracking occludedTracking = new OccludedTracking();
        int kills;
        int grenadeKills;
        int meleeKills;
        int headshotKills;
        int firstKills;
        int firstDeaths;
        double damage;
        double longestKill;
        final WeaponStats weapons = new WeaponStats();
        int teamKills;
        final Map<String, Long> tkVictims = new HashMap<>();
        int clutchTier;
        int clutchTeam;

        RoundRow(int team) {
            this.team = team;
        }
    }

    private static final class MatchRow {
        final UUID uuid;
        final List<OccludedTracking.Episode> occludedTracking = new ArrayList<>();
        String name;
        long roundsPlayed;
        int lives;
        int aliveTicks;
        int longestLife;
        long kills;
        long grenadeKills;
        long meleeKills;
        long headshotKills;
        long firstKills;
        long firstDeaths;
        long multi2k;
        long multi3k;
        long multi4k;
        long ace;
        final long[] clutchAttempts = new long[4];
        final long[] clutchWins = new long[4];
        double totalDamage;
        double longestKill;
        final WeaponStats weapons = new WeaponStats();
        long teamKills;
        long plants;
        long defuses;
        long clutchDefuses;
        final Map<String, Long> tkVictims = new HashMap<>();

        MatchRow(UUID uuid, String name) {
            this.uuid = uuid;
            this.name = name;
        }

        long multiKillsTotal() {
            return multi2k + multi3k + multi4k + ace;
        }

        long clutchWinsTotal() {
            return clutchWins[0] + clutchWins[1] + clutchWins[2] + clutchWins[3];
        }

        double adr() {
            return roundsPlayed > 0 ? totalDamage / roundsPlayed : 0.0;
        }

        CompoundTag toTag() {
            CompoundTag tag = new CompoundTag();
            tag.putUUID("Player", uuid);
            tag.putString("Name", name);
            tag.putLong("RoundsPlayed", roundsPlayed);
            tag.putInt("Respawns", Math.max(0, lives - 1));
            tag.putInt("AliveSeconds", aliveTicks / 20);
            tag.putInt("LongestLife", longestLife / 20);
            tag.putLong("Kills", kills);
            tag.putLong("GrenadeKills", grenadeKills);
            tag.putLong("MeleeKills", meleeKills);
            tag.putLong("HeadshotKills", headshotKills);
            tag.putLong("FirstKills", firstKills);
            tag.putLong("FirstDeaths", firstDeaths);
            tag.putLong("Multi2k", multi2k);
            tag.putLong("Multi3k", multi3k);
            tag.putLong("Multi4k", multi4k);
            tag.putLong("Ace", ace);
            tag.putLong("Clutch1v1Attempts", clutchAttempts[0]);
            tag.putLong("Clutch1v1Wins", clutchWins[0]);
            tag.putLong("Clutch1v2Attempts", clutchAttempts[1]);
            tag.putLong("Clutch1v2Wins", clutchWins[1]);
            tag.putLong("Clutch1v3Attempts", clutchAttempts[2]);
            tag.putLong("Clutch1v3Wins", clutchWins[2]);
            tag.putLong("Clutch1v4PlusAttempts", clutchAttempts[3]);
            tag.putLong("Clutch1v4PlusWins", clutchWins[3]);
            tag.putDouble("TotalDamage", totalDamage);
            tag.putDouble("LongestKill", longestKill);
            tag.put("WeaponStats", weapons.save());
            tag.putLong("TeamKills", teamKills);
            tag.putLong("Plants", plants);
            tag.putLong("Defuses", defuses);
            tag.putLong("ClutchDefuses", clutchDefuses);
            CompoundTag victims = new CompoundTag();
            tkVictims.forEach(victims::putLong);
            tag.put("TkVictims", victims);
            return tag;
        }
    }
}
