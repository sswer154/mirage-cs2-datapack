package com.sandrone.cs2shop;

import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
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
    private static final ScoreHolder SOLO = ScoreHolder.forNameOnly("#solo");
    private static final ScoreHolder WINNER = ScoreHolder.forNameOnly("#winner");
    private final Map<UUID, EnumMap<Mode, Totals>> totals = new HashMap<>();
    private final Map<UUID, Participant> participants = new HashMap<>();
    private final Map<UUID, LastMatch> lastBombMatches = new HashMap<>();
    private boolean active;

    static void register(RegisterCommandsEvent event) {
        var query = Commands.literal("mode").then(Commands.literal("all")
                .executes(ctx -> show(ctx.getSource().getPlayerOrException(), null)));
        var record = Commands.literal("record").requires(source -> source.hasPermission(2));
        for (var mode : Mode.values()) {
            query.then(Commands.literal(mode.id).executes(ctx -> show(ctx.getSource().getPlayerOrException(), mode)));
            if (mode == Mode.BOMB) continue;
            record.then(Commands.literal(mode.id).then(Commands.argument("player", UuidArgument.uuid())
                    .then(Commands.argument("kills", IntegerArgumentType.integer(0))
                            .then(Commands.argument("deaths", IntegerArgumentType.integer(0))
                                    .then(Commands.argument("top_kills", BoolArgumentType.bool()).executes(ctx -> {
                                        get(ctx.getSource().getServer()).record(UuidArgument.getUuid(ctx, "player"), mode,
                                                new Totals(1, IntegerArgumentType.getInteger(ctx, "kills"),
                                                        IntegerArgumentType.getInteger(ctx, "deaths"), 0, 0,
                                                        BoolArgumentType.getBool(ctx, "top_kills") ? 1 : 0,
                                                        0, 0, 0, 0, 0, 0));
                                        return 1;
                                    }))))));
        }
        var detail = Commands.literal("detail");
        for (var category : DetailCategory.values()) {
            detail.then(Commands.literal(category.id).executes(ctx ->
                    showDetail(ctx.getSource().getPlayerOrException(), category)));
        }
        event.getDispatcher().register(Commands.literal("cs2history")
                .executes(ctx -> {
                    var player = ctx.getSource().getPlayerOrException();
                    return show(player, HistoryPage.current(player));
                })
                .then(query)
                .then(detail)
                .then(record)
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

    private static int show(ServerPlayer player, Mode mode) {
        return HistoryPage.open(player, get(player.server).totals.getOrDefault(player.getUUID(), new EnumMap<>(Mode.class)), mode);
    }

    private static int showDetail(ServerPlayer player, DetailCategory category) {
        var data = get(player.server);
        var byMode = data.totals.getOrDefault(player.getUUID(), new EnumMap<>(Mode.class));
        var last = data.lastBombMatches.getOrDefault(player.getUUID(), LastMatch.EMPTY);
        return HistoryPage.openDetail(player, byMode, last, category);
    }

    private void record(UUID player, Mode mode, Totals result) {
        totals.computeIfAbsent(player, id -> new EnumMap<>(Mode.class)).merge(mode, result, Totals::plus);
        setDirty();
    }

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
                entry.startGrenadeKills = score(board, player, "cs2_grenade_kills");
                entry.startMeleeKills = score(board, player, "cs2_melee_kills");
                entry.startHeadshotKills = score(board, player, "cs2_headshot_kills");
                entry.playing = true;
            }
            entry.roundTeam = team;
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
        var data = get(server);
        if (!data.active) return 0;
        var board = server.getScoreboard();
        int winner = score(board, WINNER, "cs2_counts");
        var topKills = selectTitleWinners(board, "cs2_kills", 3, winner);
        var topGrenade = selectTitleWinners(board, "cs2_grenade_kills", 1, winner);
        var topMelee = selectTitleWinners(board, "cs2_melee_kills", 1, winner);
        var topHeadshot = selectTitleWinners(board, "cs2_headshot_kills", 1, winner);
        for (var result : data.participants.entrySet()) {
            var entry = result.getValue();
            boolean gotTopKills = topKills.contains(entry.name);
            boolean gotTopGrenade = topGrenade.contains(entry.name);
            boolean gotTopMelee = topMelee.contains(entry.name);
            boolean gotTopHeadshot = topHeadshot.contains(entry.name);
            entry.close(board);
            var match = new Totals(1, entry.kills, entry.deaths, entry.roundWins, entry.roundLosses,
                    gotTopKills ? 1 : 0, entry.grenadeKills, entry.meleeKills, entry.headshotKills,
                    gotTopGrenade ? 1 : 0, gotTopMelee ? 1 : 0, gotTopHeadshot ? 1 : 0);
            data.record(result.getKey(), Mode.BOMB, match);
            data.lastBombMatches.put(result.getKey(), new LastMatch(entry.kills, entry.grenadeKills,
                    entry.meleeKills, entry.headshotKills, gotTopKills, gotTopGrenade, gotTopMelee,
                    gotTopHeadshot, entry.roundWins, entry.roundLosses));
        }
        int recorded = data.participants.size();
        data.reset(false);
        server.overworld().getDataStorage().save();
        return recorded;
    }

    private static java.util.Set<String> selectTitleWinners(Scoreboard board, String objectiveName, int minCount, int winner) {
        var inMatch = board.getObjective("cs2_inmatch");
        if (inMatch == null) return java.util.Set.of();
        int best = minCount - 1;
        var leaders = new java.util.HashSet<String>();
        for (var entry : board.listPlayerScores(inMatch)) {
            if (entry.value() != 1 || entry.owner().startsWith("#")) continue;
            int value = score(board, ScoreHolder.forNameOnly(entry.owner()), objectiveName);
            if (value < minCount || value < best) continue;
            if (value > best) {
                best = value;
                leaders.clear();
            }
            leaders.add(entry.owner());
        }
        if (leaders.size() > 1) {
            if (winner != 1 && winner != 2) return java.util.Set.of();
            leaders.removeIf(name -> score(board, ScoreHolder.forNameOnly(name), "cs2_team") != winner);
        }
        return leaders;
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

        static Mode read(String id) {
            for (var mode : values()) {
                if (mode.id.equals(id)) return mode;
            }
            return null;
        }
    }

    enum DetailCategory {
        TOP_KILLS("top_kills", "击杀王"),
        GRENADE("grenade", "最佳掷弹兵"),
        MELEE("melee", "近战之王"),
        HEADSHOT("headshot", "枪王之王");

        final String id;
        final String label;

        DetailCategory(String id, String label) {
            this.id = id;
            this.label = label;
        }
    }

    record LastMatch(long kills, long grenadeKills, long meleeKills, long headshotKills,
                     boolean topKills, boolean topGrenade, boolean topMelee, boolean topHeadshot,
                     long roundWins, long roundLosses) {
        static final LastMatch EMPTY = new LastMatch(0, 0, 0, 0, false, false, false, false, 0, 0);

        static LastMatch load(CompoundTag row) {
            return new LastMatch(row.getLong("Kills"), row.getLong("GrenadeKills"),
                    row.getLong("MeleeKills"), row.getLong("HeadshotKills"),
                    row.getBoolean("TopKills"), row.getBoolean("TopGrenade"),
                    row.getBoolean("TopMelee"), row.getBoolean("TopHeadshot"),
                    row.getLong("RoundWins"), row.getLong("RoundLosses"));
        }

        CompoundTag save(UUID player) {
            var row = new CompoundTag();
            row.putUUID("Player", player);
            row.putLong("Kills", kills);
            row.putLong("GrenadeKills", grenadeKills);
            row.putLong("MeleeKills", meleeKills);
            row.putLong("HeadshotKills", headshotKills);
            row.putBoolean("TopKills", topKills);
            row.putBoolean("TopGrenade", topGrenade);
            row.putBoolean("TopMelee", topMelee);
            row.putBoolean("TopHeadshot", topHeadshot);
            row.putLong("RoundWins", roundWins);
            row.putLong("RoundLosses", roundLosses);
            return row;
        }
    }

    record Totals(long matches, long kills, long deaths, long roundWins, long roundLosses, long topKills,
                  long grenadeKills, long meleeKills, long headshotKills,
                  long topGrenade, long topMelee, long topHeadshot) {
        static final Totals EMPTY = new Totals(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);

        Totals plus(Totals other) {
            return new Totals(matches + other.matches, kills + other.kills, deaths + other.deaths,
                    roundWins + other.roundWins, roundLosses + other.roundLosses, topKills + other.topKills,
                    grenadeKills + other.grenadeKills, meleeKills + other.meleeKills,
                    headshotKills + other.headshotKills, topGrenade + other.topGrenade,
                    topMelee + other.topMelee, topHeadshot + other.topHeadshot);
        }

        static Totals load(CompoundTag row) {
            return new Totals(row.getLong("Matches"), row.getLong("Kills"), row.getLong("Deaths"),
                    row.getLong("RoundWins"), row.getLong("RoundLosses"), row.getLong("TopKills"),
                    row.getLong("GrenadeKills"), row.getLong("MeleeKills"), row.getLong("HeadshotKills"),
                    row.getLong("TopGrenade"), row.getLong("TopMelee"), row.getLong("TopHeadshot"));
        }

        CompoundTag save(UUID player, Mode mode) {
            var row = new CompoundTag();
            row.putUUID("Player", player);
            row.putString("Mode", mode.id);
            row.putLong("Matches", matches);
            row.putLong("Kills", kills);
            row.putLong("Deaths", deaths);
            row.putLong("RoundWins", roundWins);
            row.putLong("RoundLosses", roundLosses);
            row.putLong("TopKills", topKills);
            row.putLong("GrenadeKills", grenadeKills);
            row.putLong("MeleeKills", meleeKills);
            row.putLong("HeadshotKills", headshotKills);
            row.putLong("TopGrenade", topGrenade);
            row.putLong("TopMelee", topMelee);
            row.putLong("TopHeadshot", topHeadshot);
            return row;
        }
    }

    private static final class Participant {
        private String name = "";
        private boolean playing;
        private int roundTeam;
        private int startKills;
        private int startDeaths;
        private int startGrenadeKills;
        private int startMeleeKills;
        private int startHeadshotKills;
        private long kills;
        private long deaths;
        private long grenadeKills;
        private long meleeKills;
        private long headshotKills;
        private long roundWins;
        private long roundLosses;

        void close(Scoreboard board) {
            if (!playing) return;
            var holder = ScoreHolder.forNameOnly(name);
            kills += Math.max(0L, (long) score(board, holder, "cs2_kills") - startKills);
            deaths += Math.max(0L, (long) score(board, holder, "cs2_deaths") - startDeaths);
            grenadeKills += Math.max(0L, (long) score(board, holder, "cs2_grenade_kills") - startGrenadeKills);
            meleeKills += Math.max(0L, (long) score(board, holder, "cs2_melee_kills") - startMeleeKills);
            headshotKills += Math.max(0L, (long) score(board, holder, "cs2_headshot_kills") - startHeadshotKills);
            playing = false;
        }

        static Participant load(CompoundTag row) {
            var entry = new Participant();
            entry.name = row.getString("Name");
            entry.playing = row.getBoolean("Playing");
            entry.roundTeam = row.getInt("RoundTeam");
            entry.startKills = row.getInt("StartKills");
            entry.startDeaths = row.getInt("StartDeaths");
            entry.startGrenadeKills = row.getInt("StartGrenadeKills");
            entry.startMeleeKills = row.getInt("StartMeleeKills");
            entry.startHeadshotKills = row.getInt("StartHeadshotKills");
            entry.kills = row.getLong("Kills");
            entry.deaths = row.getLong("Deaths");
            entry.grenadeKills = row.getLong("GrenadeKills");
            entry.meleeKills = row.getLong("MeleeKills");
            entry.headshotKills = row.getLong("HeadshotKills");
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
            row.putInt("StartKills", startKills);
            row.putInt("StartDeaths", startDeaths);
            row.putInt("StartGrenadeKills", startGrenadeKills);
            row.putInt("StartMeleeKills", startMeleeKills);
            row.putInt("StartHeadshotKills", startHeadshotKills);
            row.putLong("Kills", kills);
            row.putLong("Deaths", deaths);
            row.putLong("GrenadeKills", grenadeKills);
            row.putLong("MeleeKills", meleeKills);
            row.putLong("HeadshotKills", headshotKills);
            row.putLong("RoundWins", roundWins);
            row.putLong("RoundLosses", roundLosses);
            return row;
        }
    }
}
