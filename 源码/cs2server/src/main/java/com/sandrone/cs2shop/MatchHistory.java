package com.sandrone.cs2shop;

import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.commands.arguments.CompoundTagArgument;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.scores.ScoreHolder;
import net.minecraft.world.scores.Scoreboard;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/** Career totals and the currently open competitive match, stored with the world. */
final class MatchHistory extends SavedData {
    private static final Factory<MatchHistory> FACTORY = new Factory<>(MatchHistory::new, MatchHistory::load, DataFixTypes.LEVEL);
    private static final ResourceLocation SNAPSHOT_STORAGE = ResourceLocation.fromNamespaceAndPath("cs2", "match_stats_snapshot");
    private static final ScoreHolder SOLO = ScoreHolder.forNameOnly("#solo");
    private static final ScoreHolder WINNER = ScoreHolder.forNameOnly("#winner");
    private final Map<UUID, EnumMap<Mode, Totals>> totals = new HashMap<>();
    private final Map<UUID, Participant> participants = new HashMap<>();
    private final Map<UUID, LastMatch> lastBombMatches = new HashMap<>();
    private final Map<UUID, List<Recent>> recent = new HashMap<>();
    private static final int RECENT_LIMIT = 20;
    private boolean active;

    static void register(RegisterCommandsEvent event) {
        var query = Commands.literal("mode").then(Commands.literal("all")
                .executes(ctx -> show(ctx.getSource().getPlayerOrException(), null))
                .then(Commands.argument("page", IntegerArgumentType.integer(1, 5))
                        .executes(ctx -> showAt(ctx.getSource().getPlayerOrException(), null,
                                IntegerArgumentType.getInteger(ctx, "page")))));
        var record = Commands.literal("record").requires(source -> source.hasPermission(2));
        for (var mode : Mode.values()) {
            query.then(Commands.literal(mode.id).executes(ctx -> show(ctx.getSource().getPlayerOrException(), mode))
                    .then(Commands.argument("page", IntegerArgumentType.integer(1, 5))
                            .executes(ctx -> showAt(ctx.getSource().getPlayerOrException(), mode,
                                    IntegerArgumentType.getInteger(ctx, "page")))));
            if (mode == Mode.BOMB) continue;
            record.then(Commands.literal(mode.id).then(Commands.argument("player", UuidArgument.uuid())
                    .then(Commands.argument("kills", IntegerArgumentType.integer(0))
                            .then(Commands.argument("deaths", IntegerArgumentType.integer(0))
                                    .then(Commands.argument("top_kills", BoolArgumentType.bool())
                                            .executes(ctx -> recordCommand(ctx, mode, WeaponHistory.EMPTY, new CompoundTag()))
                                            .then(Commands.argument("weapon_stats", CompoundTagArgument.compoundTag())
                                                    .executes(ctx -> {
                                                        var row = new CompoundTag();
                                                        var payload = CompoundTagArgument.getCompoundTag(ctx, "weapon_stats").copy();
                                                        var details = payload.getCompound("$Match");
                                                        payload.remove("$Match");
                                                        row.put("WeaponStats", payload);
                                                        return recordCommand(ctx, mode, WeaponHistory.load(row), details);
                                                    })))))));
        }
        event.getDispatcher().register(Commands.literal("cs2history")
                .executes(ctx -> {
                    var player = ctx.getSource().getPlayerOrException();
                    HistoryPage.resetTarget(player);
                    return show(player, HistoryPage.current(player));
                })
                .then(query)
                .then(Commands.literal("raid").executes(ctx -> HistoryPage.raid(ctx.getSource().getPlayerOrException(), 0))
                        .then(Commands.argument("page", IntegerArgumentType.integer(0, 99))
                                .executes(ctx -> HistoryPage.raid(ctx.getSource().getPlayerOrException(),
                                        IntegerArgumentType.getInteger(ctx, "page")))))
                .then(Commands.literal("raid_exchange")
                        .executes(ctx -> exchangeRaidTicket(ctx.getSource().getPlayerOrException(), 0))
                        .then(Commands.argument("page", IntegerArgumentType.integer(0, 99))
                                .executes(ctx -> exchangeRaidTicket(ctx.getSource().getPlayerOrException(),
                                        IntegerArgumentType.getInteger(ctx, "page")))))
                .then(record)
                .then(Commands.literal("player").requires(source -> source.hasPermission(2))
                        .then(Commands.argument("name", StringArgumentType.greedyString())
                                .executes(ctx -> openPlayer(ctx.getSource().getPlayerOrException(),
                                        StringArgumentType.getString(ctx, "name")))))
                .then(Commands.literal("matchweapons")
                        .then(Commands.argument("index", IntegerArgumentType.integer(0, RECENT_LIMIT - 1))
                                .executes(ctx -> HistoryPage.openMatchWeapons(ctx.getSource().getPlayerOrException(),
                                        IntegerArgumentType.getInteger(ctx, "index")))))
                .then(Commands.literal("allweapons").executes(ctx -> HistoryPage.openWeapons(ctx.getSource().getPlayerOrException())))
                .then(Commands.literal("weaponpage")
                        .then(Commands.argument("page", IntegerArgumentType.integer(0, 9))
                                .executes(ctx -> HistoryPage.openWeaponPage(ctx.getSource().getPlayerOrException(),
                                        IntegerArgumentType.getInteger(ctx, "page")))))
                .then(Commands.literal("recentpage")
                        .then(Commands.argument("page", IntegerArgumentType.integer(0, 9))
                                .executes(ctx -> HistoryPage.openRecent(ctx.getSource().getPlayerOrException(),
                                        IntegerArgumentType.getInteger(ctx, "page")))))
                .then(Commands.literal("match")
                        .then(Commands.argument("index", IntegerArgumentType.integer(0, RECENT_LIMIT - 1))
                                .executes(ctx -> HistoryPage.openMatch(ctx.getSource().getPlayerOrException(),
                                        IntegerArgumentType.getInteger(ctx, "index")))))
                .then(Commands.literal("page")
                        .then(Commands.argument("page", IntegerArgumentType.integer(1, 5))
                                .executes(ctx -> showPage(ctx.getSource().getPlayerOrException(),
                                        IntegerArgumentType.getInteger(ctx, "page")))))
                .then(Commands.literal("begin").requires(source -> source.hasPermission(2))
                        .executes(ctx -> begin(ctx.getSource().getServer())))
                .then(Commands.literal("round_start").requires(source -> source.hasPermission(2))
                        .executes(ctx -> roundStart(ctx.getSource().getServer())))
                .then(Commands.literal("round_end").requires(source -> source.hasPermission(2))
                        .executes(ctx -> roundEnd(ctx.getSource().getServer())))
                .then(Commands.literal("leave").requires(source -> source.hasPermission(2))
                        .executes(ctx -> leave(ctx.getSource().getPlayerOrException())))
                .then(Commands.literal("finish").requires(source -> source.hasPermission(2))
                        .executes(ctx -> finish(ctx.getSource().getServer())))
                .then(Commands.literal("abort").requires(source -> source.hasPermission(2))
                        .executes(ctx -> get(ctx.getSource().getServer()).reset(false))));
    }

    private static int recordCommand(CommandContext<CommandSourceStack> ctx, Mode mode,
                                     WeaponHistory weapons, CompoundTag details) {
        var id = UuidArgument.getUuid(ctx, "player");
        var total = Totals.basic(1, IntegerArgumentType.getInteger(ctx, "kills"),
                IntegerArgumentType.getInteger(ctx, "deaths"), 0, 0,
                BoolArgumentType.getBool(ctx, "top_kills") ? 1 : 0, weapons);
        var row = total.save(id, mode);
        for (String key : List.of("HeadshotKills", "GrenadeKills", "MeleeKills", "TeamKills", "TotalDamage", "BotKills")) {
            if (details.contains(key)) row.put(key, details.get(key).copy());
        }
        if (mode.isDeathmatch()) row.putBoolean("SeparateKills", details.getBoolean("SeparateKills"));
        switch (details.getString("Outcome")) {
            case "win" -> row.putLong("MatchWins", 1);
            case "loss" -> row.putLong("MatchLosses", 1);
            case "draw" -> row.putLong("MatchDraws", 1);
        }
        String preset = details.contains("Preset") ? details.getString("Preset") : "标准";
        get(ctx.getSource().getServer()).record(id, mode, Totals.load(row), preset,
                !details.contains("Standard") || details.getBoolean("Standard"), details);
        return 1;
    }

    /** Exposed for HistoryPage (#513) to inspect the player's latest bomb match snapshot. */
    static LastMatch lastBombMatch(MinecraftServer server, UUID player) {
        return get(server).lastBombMatches.getOrDefault(player, LastMatch.EMPTY);
    }

    private static int show(ServerPlayer player, Mode mode) {
        return HistoryPage.open(player, totalsOf(player, HistoryPage.target(player).uuid()), mode, 1);
    }

    private static int showPage(ServerPlayer player, int page) {
        return HistoryPage.open(player, totalsOf(player, HistoryPage.target(player).uuid()),
                HistoryPage.current(player), page);
    }

    private static int showAt(ServerPlayer player, Mode mode, int page) {
        return HistoryPage.open(player, totalsOf(player, HistoryPage.target(player).uuid()), mode, page);
    }

    static Map<Mode, Totals> totalsOf(ServerPlayer viewer, UUID target) {
        return get(viewer.server).totals.getOrDefault(target, new EnumMap<>(Mode.class));
    }

    static CompoundTag raidHistory(MinecraftServer server, UUID target) {
        try {
            return (CompoundTag) Class.forName("com.sandrone.cs2ai.RaidStatus")
                    .getMethod("history", MinecraftServer.class, UUID.class).invoke(null, server, target);
        } catch (ReflectiveOperationException | LinkageError unavailable) {
            return null;
        }
    }

    private static int exchangeRaidTicket(ServerPlayer player, int page) {
        var result = TerminalBridge.exchangeTicket(player.server, player.getUUID());
        if (result == null) {
            player.sendSystemMessage(net.minecraft.network.chat.Component.literal("§c[终点站] 兑换暂不可用，请稍后重试"));
        } else {
            String color = result.getBoolean("Success") ? "§a" : "§c";
            player.sendSystemMessage(net.minecraft.network.chat.Component.literal(
                    color + "[终点站] " + result.getString("Message")));
        }
        int opened = HistoryPage.raid(player, page);
        return result != null && result.getBoolean("Success") ? opened : 0;
    }

    private static int openPlayer(ServerPlayer player, String name) {
        var server = player.getServer();
        // 支持 /execute as <player> 后接选择器：@s/@p/@r 都指向当前执行者
        if (name.startsWith("@")) {
            HistoryPage.setTarget(player, player.getUUID(), player.getGameProfile().getName());
            return show(player, HistoryPage.current(player));
        }
        var online = server.getPlayerList().getPlayerByName(name);
        if (online != null) {
            HistoryPage.setTarget(player, online.getUUID(), online.getGameProfile().getName());
            return show(player, HistoryPage.current(player));
        }
        var cached = server.getProfileCache().get(name);
        if (cached.isPresent()) {
            HistoryPage.setTarget(player, cached.get().getId(), cached.get().getName());
            return show(player, HistoryPage.current(player));
        }
        player.sendSystemMessage(net.minecraft.network.chat.Component.literal("找不到玩家 " + name + " 的战绩。")
                .withStyle(net.minecraft.ChatFormatting.RED));
        return 0;
    }

    private void record(UUID player, Mode mode, Totals result, String preset, boolean standard, CompoundTag details) {
        totals.computeIfAbsent(player, id -> new EnumMap<>(Mode.class)).merge(mode, result, Totals::plus);
        var list = recent.computeIfAbsent(player, id -> new ArrayList<>());
        list.add(0, new Recent(mode, System.currentTimeMillis(), result, preset, standard, details.copy()));
        if (list.size() > RECENT_LIMIT) list.subList(RECENT_LIMIT, list.size()).clear();
        setDirty();
    }

    static List<Recent> recentMatches(MinecraftServer server, UUID player) {
        return get(server).recent.getOrDefault(player, List.of());
    }

    record Recent(Mode mode, long time, Totals totals, String preset, boolean standard, CompoundTag details) {}

    private static MatchHistory get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(FACTORY, "cs2_match_history");
    }

    private static int begin(MinecraftServer server) {
        return get(server).reset(score(server.getScoreboard(), SOLO, "cs2_counts") == 0);
    }

    private int reset(boolean active) {
        this.active = active;
        participants.clear();
        setDirty();
        return 1;
    }

    private static int roundStart(MinecraftServer server) {
        var data = get(server);
        if (!data.active) return 0;
        var board = server.getScoreboard();
        data.participants.values().forEach(entry -> entry.roundTeam = 0);
        for (var player : server.getPlayerList().getPlayers()) {
            int team = score(board, player, "cs2_team");
            if (score(board, player, "cs2_inmatch") != 1 || team < 1 || team > 2) continue;
            var entry = data.participants.computeIfAbsent(player.getUUID(), id -> new Participant());
            if (!entry.playing) {
                entry.name = player.getScoreboardName();
                entry.startKills = score(board, player, "cs2_kills");
                entry.startDeaths = score(board, player, "cs2_deaths");
                entry.playing = true;
            }
            entry.roundTeam = team;
            entry.lastSide = team;
        }
        data.setDirty();
        return 1;
    }

    private static int roundEnd(MinecraftServer server) {
        var data = get(server);
        if (!data.active) return 0;
        int winner = score(server.getScoreboard(), WINNER, "cs2_counts");
        for (var entry : data.participants.values()) {
            if (entry.roundTeam == 0) continue;
            if (winner == entry.roundTeam) {
                entry.roundWins++;
            } else if (winner == 1 || winner == 2) {
                entry.roundLosses++;
            }
            entry.roundTeam = 0;
        }
        data.setDirty();
        return 1;
    }

    private static int leave(ServerPlayer player) {
        var data = get(player.server);
        var entry = data.participants.get(player.getUUID());
        if (!data.active || entry == null || !entry.playing) return 0;
        entry.close(player.server.getScoreboard());
        data.setDirty();
        return 1;
    }

    private static int finish(MinecraftServer server) {
        // 训练模式只用于练习，不写入正式战绩。
        if (score(server.getScoreboard(), SOLO, "cs2_counts") != 0) return 0;
        var data = get(server);
        if (!data.active) return 0;
        var board = server.getScoreboard();
        Map<UUID, CompoundTag> snapshotByPlayer = readSnapshot(server);
        var scoreT = board.getObjective("cs2_score_t");
        var scoreCT = board.getObjective("cs2_score_ct");
        var scoreForT = scoreT == null ? null : board.getPlayerScoreInfo(ScoreHolder.forNameOnly("#t"), scoreT);
        var scoreForCT = scoreCT == null ? null : board.getPlayerScoreInfo(ScoreHolder.forNameOnly("#ct"), scoreCT);
        int matchWinner = scoreForT == null || scoreForCT == null ? -1
                : scoreForT.value() > scoreForCT.value() ? 1
                : scoreForCT.value() > scoreForT.value() ? 2 : 0;
        var inMatch = board.getObjective("cs2_inmatch");
        int fallbackBestKills = inMatch == null ? 0 : board.listPlayerScores(inMatch).stream()
                .filter(entry -> entry.value() == 1 && !entry.owner().startsWith("#"))
                .mapToInt(entry -> score(board, ScoreHolder.forNameOnly(entry.owner()), "cs2_kills"))
                .max().orElse(0);

        for (var result : data.participants.entrySet()) {
            UUID playerId = result.getKey();
            var entry = result.getValue();
            var holder = ScoreHolder.forNameOnly(entry.name);
            int side = score(board, holder, "cs2_inmatch") == 1 ? score(board, holder, "cs2_team") : 0;
            int finalSide = side == 1 || side == 2 ? side : entry.lastSide;
            entry.close(board);
            CompoundTag snap = snapshotByPlayer.get(playerId);
            boolean topKills = snap != null ? snap.getBoolean("TopKills")
                    : (fallbackBestKills >= 3 && score(board, holder, "cs2_inmatch") == 1
                    && score(board, holder, "cs2_kills") == fallbackBestKills);

            long grenadeKills = snap != null ? snap.getLong("GrenadeKills") : 0L;
            long meleeKills = snap != null ? snap.getLong("MeleeKills") : 0L;
            long headshotKills = snap != null ? snap.getLong("HeadshotKills") : 0L;
            long firstKills = snap != null ? snap.getLong("FirstKills") : 0L;
            long firstDeaths = snap != null ? snap.getLong("FirstDeaths") : 0L;
            long multi2k = snap != null ? snap.getLong("Multi2k") : 0L;
            long multi3k = snap != null ? snap.getLong("Multi3k") : 0L;
            long multi4k = snap != null ? snap.getLong("Multi4k") : 0L;
            long ace = snap != null ? snap.getLong("Ace") : 0L;
            long c1a = snap != null ? snap.getLong("Clutch1v1Attempts") : 0L;
            long c1w = snap != null ? snap.getLong("Clutch1v1Wins") : 0L;
            long c2a = snap != null ? snap.getLong("Clutch1v2Attempts") : 0L;
            long c2w = snap != null ? snap.getLong("Clutch1v2Wins") : 0L;
            long c3a = snap != null ? snap.getLong("Clutch1v3Attempts") : 0L;
            long c3w = snap != null ? snap.getLong("Clutch1v3Wins") : 0L;
            long c4a = snap != null ? snap.getLong("Clutch1v4PlusAttempts") : 0L;
            long c4w = snap != null ? snap.getLong("Clutch1v4PlusWins") : 0L;
            double totalDamage = snap != null ? snap.getDouble("TotalDamage") : 0.0;
            long roundsPlayed = snap != null && snap.getLong("RoundsPlayed") > 0
                    ? snap.getLong("RoundsPlayed") : (entry.roundWins + entry.roundLosses);
            long teamKills = snap != null ? snap.getLong("TeamKills") : 0L;
            WeaponHistory weapons = snap != null ? WeaponHistory.load(snap) : WeaponHistory.EMPTY;
            Map<String, Long> tkVictims = snap != null ? readLongMap(snap.getCompound("TkVictims")) : Map.of();

            boolean topGrenade = snap != null && snap.getBoolean("TopGrenade");
            boolean topMelee = snap != null && snap.getBoolean("TopMelee");
            boolean topHeadshot = snap != null && snap.getBoolean("TopHeadshot");
            boolean topFirstKill = snap != null && snap.getBoolean("TopFirstKill");
            boolean topMultiKill = snap != null && snap.getBoolean("TopMultiKill");
            boolean topClutch = snap != null && snap.getBoolean("TopClutch");
            boolean topAdr = snap != null && snap.getBoolean("TopAdr");
            boolean topTk = snap != null && snap.getBoolean("TopTk");
            boolean allRounder = snap != null && snap.getBoolean("AllRounder");
            boolean topSniper = snap != null && snap.getBoolean("TopSniper");
            boolean topPlant = snap != null && snap.getBoolean("TopPlant");
            boolean topDefuse = snap != null && snap.getBoolean("TopDefuse");
            long clutchDefuses = snap == null ? 0 : snap.getLong("ClutchDefuses");

            var resultStats = new LastMatch(
                    entry.kills, entry.deaths, entry.roundWins, entry.roundLosses,
                    grenadeKills, meleeKills, headshotKills, firstKills, firstDeaths,
                    multi2k, multi3k, multi4k, ace,
                    c1a, c1w, c2a, c2w, c3a, c3w, c4a, c4w,
                    totalDamage, roundsPlayed, teamKills, weapons, tkVictims,
                    topKills, topGrenade, topMelee, topHeadshot, topFirstKill,
                    topMultiKill, topClutch, topAdr, topTk, allRounder, topSniper, topPlant, topDefuse, clutchDefuses);
            var match = resultStats.settle(matchWinner, finalSide, snap == null ? 0 : snap.getLong("BotKills"));
            Mode recordedMode = Mode.read(LobbyMenu.mode(server).id);
            var details = new CompoundTag();
            if (snap != null) for (String key : List.of("Respawns", "AliveSeconds", "LongestLife")) {
                if (snap.contains(key)) details.put(key, snap.get(key).copy());
            }
            data.record(playerId, recordedMode, match, LobbyRules.name(server), LobbyRules.standard(server), details);
            if (recordedMode == Mode.BOMB) data.lastBombMatches.put(playerId, resultStats);
        }
        int recorded = data.participants.size();
        data.reset(false);
        server.overworld().getDataStorage().save();
        return recorded;
    }

    private static Map<UUID, CompoundTag> readSnapshot(MinecraftServer server) {
        CompoundTag root = server.getCommandStorage().get(SNAPSHOT_STORAGE);
        Map<UUID, CompoundTag> map = new HashMap<>();
        if (root == null || !root.contains("Players", Tag.TAG_LIST)) return map;
        for (Tag tag : root.getList("Players", Tag.TAG_COMPOUND)) {
            CompoundTag row = (CompoundTag) tag;
            if (row.hasUUID("Player")) {
                map.put(row.getUUID("Player"), row);
            }
        }
        return map;
    }

    private static Map<String, Long> readLongMap(CompoundTag tag) {
        if (tag == null || tag.isEmpty()) return Map.of();
        Map<String, Long> out = new LinkedHashMap<>();
        for (String key : tag.getAllKeys()) {
            long val = tag.getLong(key);
            if (val > 0) out.put(key, val);
        }
        return Collections.unmodifiableMap(out);
    }

    private static CompoundTag writeLongMap(Map<String, Long> map) {
        CompoundTag tag = new CompoundTag();
        map.forEach((k, v) -> {
            if (v != null && v > 0) tag.putLong(k, v);
        });
        return tag;
    }

    private static Map<String, Long> mergeMaps(Map<String, Long> a, Map<String, Long> b) {
        if (a.isEmpty()) return b;
        if (b.isEmpty()) return a;
        Map<String, Long> merged = new LinkedHashMap<>(a);
        b.forEach((k, v) -> merged.merge(k, v, Long::sum));
        return Collections.unmodifiableMap(merged);
    }

    private static int score(Scoreboard board, ScoreHolder holder, String name) {
        var objective = board.getObjective(name);
        if (objective == null) return 0;
        var score = board.getPlayerScoreInfo(holder, objective);
        return score == null ? 0 : score.value();
    }

    private static MatchHistory load(CompoundTag root, HolderLookup.Provider registries) {
        var data = new MatchHistory();
        data.active = root.getBoolean("Active");
        for (Tag tag : root.getList("Totals", Tag.TAG_COMPOUND)) {
            var row = (CompoundTag) tag;
            var mode = row.contains("Mode") ? Mode.read(row.getString("Mode")) : Mode.BOMB;
            if (row.hasUUID("Player") && mode != null) {
                data.totals.computeIfAbsent(row.getUUID("Player"), id -> new EnumMap<>(Mode.class))
                        .merge(mode, Totals.load(row), Totals::plus);
            }
        }
        for (Tag tag : root.getList("Participants", Tag.TAG_COMPOUND)) {
            var row = (CompoundTag) tag;
            if (row.hasUUID("Player")) data.participants.put(row.getUUID("Player"), Participant.load(row));
        }
        for (Tag tag : root.getList("RecentMatches", Tag.TAG_COMPOUND)) {
            var row = (CompoundTag) tag;
            if (row.hasUUID("Player")) {
                var mode = Mode.read(row.getString("Mode"));
                if (mode != null) {
                    data.recent.computeIfAbsent(row.getUUID("Player"), id -> new ArrayList<>())
                            .add(new Recent(mode, row.getLong("Time"), Totals.load(row),
                                    row.contains("RulesPreset") ? row.getString("RulesPreset") : "标准",
                                    !row.contains("RulesStandard") || row.getBoolean("RulesStandard"), row.getCompound("ModeDetails")));
                }
            }
        }
        for (Tag tag : root.getList("LastBombMatches", Tag.TAG_COMPOUND)) {
            var row = (CompoundTag) tag;
            if (row.hasUUID("Player")) data.lastBombMatches.put(row.getUUID("Player"), LastMatch.load(row));
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag root, HolderLookup.Provider registries) {
        root.putBoolean("Active", active);
        var savedTotals = new ListTag();
        totals.forEach((id, entries) -> entries.forEach((mode, value) -> savedTotals.add(value.save(id, mode))));
        root.put("Totals", savedTotals);
        var savedParticipants = new ListTag();
        participants.forEach((id, value) -> savedParticipants.add(value.save(id)));
        root.put("Participants", savedParticipants);
        var savedLast = new ListTag();
        lastBombMatches.forEach((id, value) -> savedLast.add(value.save(id)));
        root.put("LastBombMatches", savedLast);
        var savedRecent = new ListTag();
        recent.forEach((id, list) -> {
            for (var entry : list) {
                var row = entry.totals().save(id, entry.mode());
                row.putLong("Time", entry.time());
                row.putString("RulesPreset", entry.preset());
                row.putBoolean("RulesStandard", entry.standard());
                row.put("ModeDetails", entry.details().copy());
                savedRecent.add(row);
            }
        });
        root.put("RecentMatches", savedRecent);
        return root;
    }

    enum Mode {
        BOMB("bomb", "爆破"), TEAM_DEATHMATCH("team_deathmatch", "团队死斗"),
        DEATHMATCH("deathmatch", "个人死斗"), CHALLENGE("challenge", "合作 PvE");

        final String id;
        final String label;

        Mode(String id, String label) {
            this.id = id;
            this.label = label;
        }

        boolean isDeathmatch() {
            return this == TEAM_DEATHMATCH || this == DEATHMATCH;
        }

        boolean isCompetitive() {
            return this != CHALLENGE;
        }

        static Mode read(String id) {
            for (var mode : values()) {
                if (mode.id.equals(id)) return mode;
            }
            return null;
        }
    }

    record Totals(
            long matches, long kills, long deaths, long roundWins, long roundLosses, long topKills,
            long grenadeKills, long meleeKills, long headshotKills, long firstKills, long firstDeaths,
            long multi2k, long multi3k, long multi4k, long ace,
            long clutch1v1Attempts, long clutch1v1Wins,
            long clutch1v2Attempts, long clutch1v2Wins,
            long clutch1v3Attempts, long clutch1v3Wins,
            long clutch1v4PlusAttempts, long clutch1v4PlusWins,
            double totalDamage, long roundsPlayed, long teamKills,
            WeaponHistory weapons, Map<String, Long> tkVictims,
            long topGrenade, long topMelee, long topHeadshot,
            long topFirstKill, long topMultiKill, long topClutch,
            long topAdr, long topTk, long allRounder, long topSniper, long topPlant, long topDefuse,
            long matchWins, long matchLosses, long matchDraws, long clutchDefuses, long botKills) {

        static final Totals EMPTY = basic(0, 0, 0, 0, 0, 0);

        static Totals basic(long matches, long kills, long deaths, long roundWins, long roundLosses, long topKills) {
            return basic(matches, kills, deaths, roundWins, roundLosses, topKills, WeaponHistory.EMPTY);
        }

        static Totals basic(long matches, long kills, long deaths, long roundWins, long roundLosses, long topKills,
                            WeaponHistory weapons) {
            return new Totals(matches, kills, deaths, roundWins, roundLosses, topKills,
                    0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
                    0.0, 0, 0, weapons, Map.of(), 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
        }

        long multiKillsTotal() {
            return multi2k + multi3k + multi4k + ace;
        }

        long clutchAttemptsTotal() {
            return clutch1v1Attempts + clutch1v2Attempts + clutch1v3Attempts + clutch1v4PlusAttempts;
        }

        long clutchWinsTotal() {
            return clutch1v1Wins + clutch1v2Wins + clutch1v3Wins + clutch1v4PlusWins;
        }

        double adr() {
            long denom = roundsPlayed > 0 ? roundsPlayed : (roundWins + roundLosses);
            return denom > 0 ? totalDamage / denom : 0.0;
        }

        Totals plus(Totals other) {
            return new Totals(
                    matches + other.matches, kills + other.kills, deaths + other.deaths,
                    roundWins + other.roundWins, roundLosses + other.roundLosses, topKills + other.topKills,
                    grenadeKills + other.grenadeKills, meleeKills + other.meleeKills, headshotKills + other.headshotKills,
                    firstKills + other.firstKills, firstDeaths + other.firstDeaths,
                    multi2k + other.multi2k, multi3k + other.multi3k, multi4k + other.multi4k, ace + other.ace,
                    clutch1v1Attempts + other.clutch1v1Attempts, clutch1v1Wins + other.clutch1v1Wins,
                    clutch1v2Attempts + other.clutch1v2Attempts, clutch1v2Wins + other.clutch1v2Wins,
                    clutch1v3Attempts + other.clutch1v3Attempts, clutch1v3Wins + other.clutch1v3Wins,
                    clutch1v4PlusAttempts + other.clutch1v4PlusAttempts, clutch1v4PlusWins + other.clutch1v4PlusWins,
                    totalDamage + other.totalDamage, roundsPlayed + other.roundsPlayed, teamKills + other.teamKills,
                    weapons.plus(other.weapons), mergeMaps(tkVictims, other.tkVictims),
                    topGrenade + other.topGrenade, topMelee + other.topMelee, topHeadshot + other.topHeadshot,
                    topFirstKill + other.topFirstKill, topMultiKill + other.topMultiKill, topClutch + other.topClutch,
                    topAdr + other.topAdr, topTk + other.topTk, allRounder + other.allRounder,
                    topSniper + other.topSniper, topPlant + other.topPlant, topDefuse + other.topDefuse,
                    matchWins + other.matchWins, matchLosses + other.matchLosses, matchDraws + other.matchDraws,
                    clutchDefuses + other.clutchDefuses, botKills + other.botKills);
        }

        static Totals load(CompoundTag row) {
            long kills = row.getLong("Kills");
            Mode mode = Mode.read(row.getString("Mode"));
            // Older deathmatch rows counted BotKills in Kills on both per-match and aggregate records.
            if (mode != null && mode.isDeathmatch() && !row.getBoolean("SeparateKills")) {
                kills = Math.max(0, kills - row.getLong("BotKills"));
            }
            return new Totals(
                    row.getLong("Matches"), kills, row.getLong("Deaths"),
                    row.getLong("RoundWins"), row.getLong("RoundLosses"), row.getLong("TopKills"),
                    row.getLong("GrenadeKills"), row.getLong("MeleeKills"), row.getLong("HeadshotKills"),
                    row.getLong("FirstKills"), row.getLong("FirstDeaths"),
                    row.getLong("Multi2k"), row.getLong("Multi3k"), row.getLong("Multi4k"), row.getLong("Ace"),
                    row.getLong("Clutch1v1Attempts"), row.getLong("Clutch1v1Wins"),
                    row.getLong("Clutch1v2Attempts"), row.getLong("Clutch1v2Wins"),
                    row.getLong("Clutch1v3Attempts"), row.getLong("Clutch1v3Wins"),
                    row.getLong("Clutch1v4PlusAttempts"), row.getLong("Clutch1v4PlusWins"),
                    row.getDouble("TotalDamage"), row.getLong("RoundsPlayed"), row.getLong("TeamKills"),
                    WeaponHistory.load(row), readLongMap(row.getCompound("TkVictims")),
                    row.getLong("TopGrenade"), row.getLong("TopMelee"), row.getLong("TopHeadshot"),
                    row.getLong("TopFirstKill"), row.getLong("TopMultiKill"), row.getLong("TopClutch"),
                    row.getLong("TopAdr"), row.getLong("TopTk"), row.getLong("AllRounder"),
                    row.getLong("TopSniper"), row.getLong("TopPlant"), row.getLong("TopDefuse"),
                    row.getLong("MatchWins"), row.getLong("MatchLosses"), row.getLong("MatchDraws"),
                    row.getLong("ClutchDefuses"), row.getLong("BotKills"));
        }

        CompoundTag save(UUID player, Mode mode) {
            var row = new CompoundTag();
            row.putUUID("Player", player);
            row.putString("Mode", mode.id);
            if (mode.isDeathmatch()) row.putBoolean("SeparateKills", true);
            row.putLong("Matches", matches);
            row.putLong("Kills", kills);
            row.putLong("Deaths", deaths);
            row.putLong("RoundWins", roundWins);
            row.putLong("RoundLosses", roundLosses);
            row.putLong("TopKills", topKills);
            row.putLong("GrenadeKills", grenadeKills);
            row.putLong("MeleeKills", meleeKills);
            row.putLong("HeadshotKills", headshotKills);
            row.putLong("FirstKills", firstKills);
            row.putLong("FirstDeaths", firstDeaths);
            row.putLong("Multi2k", multi2k);
            row.putLong("Multi3k", multi3k);
            row.putLong("Multi4k", multi4k);
            row.putLong("Ace", ace);
            row.putLong("Clutch1v1Attempts", clutch1v1Attempts);
            row.putLong("Clutch1v1Wins", clutch1v1Wins);
            row.putLong("Clutch1v2Attempts", clutch1v2Attempts);
            row.putLong("Clutch1v2Wins", clutch1v2Wins);
            row.putLong("Clutch1v3Attempts", clutch1v3Attempts);
            row.putLong("Clutch1v3Wins", clutch1v3Wins);
            row.putLong("Clutch1v4PlusAttempts", clutch1v4PlusAttempts);
            row.putLong("Clutch1v4PlusWins", clutch1v4PlusWins);
            row.putDouble("TotalDamage", totalDamage);
            row.putLong("RoundsPlayed", roundsPlayed);
            row.putLong("TeamKills", teamKills);
            row.put("WeaponStats", weapons.save());
            row.put("TkVictims", writeLongMap(tkVictims));
            row.putLong("TopGrenade", topGrenade);
            row.putLong("TopMelee", topMelee);
            row.putLong("TopHeadshot", topHeadshot);
            row.putLong("TopFirstKill", topFirstKill);
            row.putLong("TopMultiKill", topMultiKill);
            row.putLong("TopClutch", topClutch);
            row.putLong("TopAdr", topAdr);
            row.putLong("TopTk", topTk);
            row.putLong("AllRounder", allRounder);
            row.putLong("TopSniper", topSniper);
            row.putLong("TopPlant", topPlant);
            row.putLong("TopDefuse", topDefuse);
            row.putLong("MatchWins", matchWins);
            row.putLong("MatchLosses", matchLosses);
            row.putLong("MatchDraws", matchDraws);
            row.putLong("ClutchDefuses", clutchDefuses);
            row.putLong("BotKills", botKills);
            return row;
        }
    }

    record LastMatch(
            long kills, long deaths, long roundWins, long roundLosses,
            long grenadeKills, long meleeKills, long headshotKills, long firstKills, long firstDeaths,
            long multi2k, long multi3k, long multi4k, long ace,
            long clutch1v1Attempts, long clutch1v1Wins,
            long clutch1v2Attempts, long clutch1v2Wins,
            long clutch1v3Attempts, long clutch1v3Wins,
            long clutch1v4PlusAttempts, long clutch1v4PlusWins,
            double totalDamage, long roundsPlayed, long teamKills,
            WeaponHistory weapons, Map<String, Long> tkVictims,
            boolean topKills, boolean topGrenade, boolean topMelee, boolean topHeadshot,
            boolean topFirstKill, boolean topMultiKill, boolean topClutch,
            boolean topAdr, boolean topTk, boolean allRounder, boolean topSniper,
            boolean topPlant, boolean topDefuse, long clutchDefuses) {

        static final LastMatch EMPTY = new LastMatch(
                0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
                0, 0, 0, 0, 0, 0, 0, 0, 0.0, 0, 0, WeaponHistory.EMPTY, Map.of(),
                false, false, false, false, false, false, false, false, false, false, false, false, false, 0);

        double adr() {
            long denom = roundsPlayed > 0 ? roundsPlayed : (roundWins + roundLosses);
            return denom > 0 ? totalDamage / denom : 0.0;
        }

        Totals settle(int matchWinner, int finalSide, long botKills) {
            return new Totals(
                    1, kills, deaths, roundWins, roundLosses, topKills ? 1 : 0,
                    grenadeKills, meleeKills, headshotKills, firstKills, firstDeaths,
                    multi2k, multi3k, multi4k, ace,
                    clutch1v1Attempts, clutch1v1Wins, clutch1v2Attempts, clutch1v2Wins,
                    clutch1v3Attempts, clutch1v3Wins, clutch1v4PlusAttempts, clutch1v4PlusWins,
                    totalDamage, roundsPlayed, teamKills, weapons, tkVictims,
                    topGrenade ? 1 : 0, topMelee ? 1 : 0, topHeadshot ? 1 : 0,
                    topFirstKill ? 1 : 0, topMultiKill ? 1 : 0, topClutch ? 1 : 0,
                    topAdr ? 1 : 0, topTk ? 1 : 0, allRounder ? 1 : 0, topSniper ? 1 : 0,
                    topPlant ? 1 : 0, topDefuse ? 1 : 0,
                    matchWinner > 0 && finalSide == matchWinner ? 1 : 0,
                    matchWinner > 0 && finalSide > 0 && finalSide != matchWinner ? 1 : 0,
                    matchWinner == 0 && finalSide > 0 ? 1 : 0,
                    clutchDefuses, botKills);
        }

        static LastMatch load(CompoundTag row) {
            return new LastMatch(
                    row.getLong("Kills"), row.getLong("Deaths"), row.getLong("RoundWins"), row.getLong("RoundLosses"),
                    row.getLong("GrenadeKills"), row.getLong("MeleeKills"), row.getLong("HeadshotKills"),
                    row.getLong("FirstKills"), row.getLong("FirstDeaths"),
                    row.getLong("Multi2k"), row.getLong("Multi3k"), row.getLong("Multi4k"), row.getLong("Ace"),
                    row.getLong("Clutch1v1Attempts"), row.getLong("Clutch1v1Wins"),
                    row.getLong("Clutch1v2Attempts"), row.getLong("Clutch1v2Wins"),
                    row.getLong("Clutch1v3Attempts"), row.getLong("Clutch1v3Wins"),
                    row.getLong("Clutch1v4PlusAttempts"), row.getLong("Clutch1v4PlusWins"),
                    row.getDouble("TotalDamage"), row.getLong("RoundsPlayed"), row.getLong("TeamKills"),
                    WeaponHistory.load(row), readLongMap(row.getCompound("TkVictims")),
                    row.getBoolean("TopKills"), row.getBoolean("TopGrenade"), row.getBoolean("TopMelee"),
                    row.getBoolean("TopHeadshot"), row.getBoolean("TopFirstKill"), row.getBoolean("TopMultiKill"),
                    row.getBoolean("TopClutch"), row.getBoolean("TopAdr"), row.getBoolean("TopTk"),
                    row.getBoolean("AllRounder"), row.getBoolean("TopSniper"),
                    row.getBoolean("TopPlant"), row.getBoolean("TopDefuse"), row.getLong("ClutchDefuses"));
        }

        CompoundTag save(UUID player) {
            var row = new CompoundTag();
            row.putUUID("Player", player);
            row.putLong("Kills", kills);
            row.putLong("Deaths", deaths);
            row.putLong("RoundWins", roundWins);
            row.putLong("RoundLosses", roundLosses);
            row.putLong("GrenadeKills", grenadeKills);
            row.putLong("MeleeKills", meleeKills);
            row.putLong("HeadshotKills", headshotKills);
            row.putLong("FirstKills", firstKills);
            row.putLong("FirstDeaths", firstDeaths);
            row.putLong("Multi2k", multi2k);
            row.putLong("Multi3k", multi3k);
            row.putLong("Multi4k", multi4k);
            row.putLong("Ace", ace);
            row.putLong("Clutch1v1Attempts", clutch1v1Attempts);
            row.putLong("Clutch1v1Wins", clutch1v1Wins);
            row.putLong("Clutch1v2Attempts", clutch1v2Attempts);
            row.putLong("Clutch1v2Wins", clutch1v2Wins);
            row.putLong("Clutch1v3Attempts", clutch1v3Attempts);
            row.putLong("Clutch1v3Wins", clutch1v3Wins);
            row.putLong("Clutch1v4PlusAttempts", clutch1v4PlusAttempts);
            row.putLong("Clutch1v4PlusWins", clutch1v4PlusWins);
            row.putDouble("TotalDamage", totalDamage);
            row.putLong("RoundsPlayed", roundsPlayed);
            row.putLong("TeamKills", teamKills);
            row.put("WeaponStats", weapons.save());
            row.put("TkVictims", writeLongMap(tkVictims));
            row.putBoolean("TopKills", topKills);
            row.putBoolean("TopGrenade", topGrenade);
            row.putBoolean("TopMelee", topMelee);
            row.putBoolean("TopHeadshot", topHeadshot);
            row.putBoolean("TopFirstKill", topFirstKill);
            row.putBoolean("TopMultiKill", topMultiKill);
            row.putBoolean("TopClutch", topClutch);
            row.putBoolean("TopAdr", topAdr);
            row.putBoolean("TopTk", topTk);
            row.putBoolean("AllRounder", allRounder);
            row.putBoolean("TopSniper", topSniper);
            row.putBoolean("TopPlant", topPlant);
            row.putBoolean("TopDefuse", topDefuse);
            row.putLong("ClutchDefuses", clutchDefuses);
            return row;
        }
    }

    private static final class Participant {
        private String name = "";
        private boolean playing;
        private int roundTeam;
        private int lastSide;
        private int startKills;
        private int startDeaths;
        private long kills;
        private long deaths;
        private long roundWins;
        private long roundLosses;

        void close(Scoreboard board) {
            if (!playing) return;
            var holder = ScoreHolder.forNameOnly(name);
            kills += Math.max(0L, (long) score(board, holder, "cs2_kills") - startKills);
            deaths += Math.max(0L, (long) score(board, holder, "cs2_deaths") - startDeaths);
            playing = false;
        }

        static Participant load(CompoundTag row) {
            var entry = new Participant();
            entry.name = row.getString("Name");
            entry.playing = row.getBoolean("Playing");
            entry.roundTeam = row.getInt("RoundTeam");
            entry.lastSide = row.contains("LastSide") ? row.getInt("LastSide") : entry.roundTeam;
            entry.startKills = row.getInt("StartKills");
            entry.startDeaths = row.getInt("StartDeaths");
            entry.kills = row.getLong("Kills");
            entry.deaths = row.getLong("Deaths");
            entry.roundWins = row.getLong("RoundWins");
            entry.roundLosses = row.getLong("RoundLosses");
            return entry;
        }

        CompoundTag save(UUID player) {
            var row = new CompoundTag();
            row.putUUID("Player", player);
            row.putString("Name", name);
            row.putBoolean("Playing", playing);
            row.putInt("RoundTeam", roundTeam);
            row.putInt("LastSide", lastSide);
            row.putInt("StartKills", startKills);
            row.putInt("StartDeaths", startDeaths);
            row.putLong("Kills", kills);
            row.putLong("Deaths", deaths);
            row.putLong("RoundWins", roundWins);
            row.putLong("RoundLosses", roundLosses);
            return row;
        }
    }
}
