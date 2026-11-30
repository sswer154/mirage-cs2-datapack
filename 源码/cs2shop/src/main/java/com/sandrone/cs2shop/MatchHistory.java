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
                                                        BoolArgumentType.getBool(ctx, "top_kills") ? 1 : 0));
                                        return 1;
                                    }))))));
        }
        event.getDispatcher().register(Commands.literal("cs2history")
                .executes(ctx -> {
                    var player = ctx.getSource().getPlayerOrException();
                    return show(player, HistoryPage.current(player));
                })
                .then(query)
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
        var inMatch = board.getObjective("cs2_inmatch");
        int best = inMatch == null ? 0 : board.listPlayerScores(inMatch).stream()
                .filter(entry -> entry.value() == 1 && !entry.owner().startsWith("#"))
                .mapToInt(entry -> score(board, ScoreHolder.forNameOnly(entry.owner()), "cs2_kills"))
                .max().orElse(0);
        for (var result : data.participants.entrySet()) {
            var entry = result.getValue();
            var name = ScoreHolder.forNameOnly(entry.name);
            boolean top = best > 0 && score(board, name, "cs2_inmatch") == 1
                    && score(board, name, "cs2_kills") == best;
            entry.close(board);
            var match = new Totals(1, entry.kills, entry.deaths, entry.roundWins, entry.roundLosses, top ? 1 : 0);
            data.record(result.getKey(), Mode.BOMB, match);
        }
        int recorded = data.participants.size();
        data.reset(false);
        server.overworld().getDataStorage().save();
        return recorded;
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

    record Totals(long matches, long kills, long deaths, long roundWins, long roundLosses, long topKills) {
        static final Totals EMPTY = new Totals(0, 0, 0, 0, 0, 0);

        Totals plus(Totals other) {
            return new Totals(matches + other.matches, kills + other.kills, deaths + other.deaths,
                    roundWins + other.roundWins, roundLosses + other.roundLosses, topKills + other.topKills);
        }

        static Totals load(CompoundTag row) {
            return new Totals(row.getLong("Matches"), row.getLong("Kills"), row.getLong("Deaths"),
                    row.getLong("RoundWins"), row.getLong("RoundLosses"), row.getLong("TopKills"));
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
            return row;
        }
    }

    private static final class Participant {
        private String name = "";
        private boolean playing;
        private int roundTeam;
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
