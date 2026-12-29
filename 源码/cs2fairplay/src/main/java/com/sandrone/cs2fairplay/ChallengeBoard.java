package com.sandrone.cs2fairplay;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/** One personal best per roster, per mode and map. Stored with the world. */
final class ChallengeBoard {
    enum Edition { CURRENT, PREVIOUS, LEGACY }

    enum Result {
        VICTORY, DEFEAT, ABORTED;

        static Result teamLost(boolean nobodyOnline, boolean missingSurvivor) {
            return nobodyOnline || missingSurvivor ? ABORTED : DEFEAT;
        }

        boolean qualifies(boolean ranked, boolean endless, int completed) {
            return ranked && completed > 0 && (this == VICTORY || this == DEFEAT && endless);
        }
    }

    static boolean mapReady(String active, String selected) {
        return !active.isBlank() && !active.equals("未选择") && (selected.isEmpty() || selected.equals(active));
    }

    private static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("cs2", "challenge_records");
    static String week(LocalDate day) {
        return day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).toString();
    }
    static String week() { return week(LocalDate.now(ZoneId.of("Asia/Shanghai"))); }
    static String lockedMap(MinecraftServer server, String week) {
        return server.getCommandStorage().get(ID).getString("week/" + week);
    }
    static void lock(MinecraftServer server, String week, String map) {
        var data = server.getCommandStorage().get(ID).copy();
        data.putString("week/" + week, map);
        server.getCommandStorage().set(ID, data);
    }
    record Score(String ids, String players, int cleared, int ticks, int defeated, int total) {
        Score(String ids, String players, int cleared, int ticks) {
            this(ids, players, cleared, ticks, 0, 0);
        }

        // Compare exact fractions. No wave in progress (e.g. during rest) is zero progress.
        int compareProgress(Score other) {
            return Long.compare((long) other.defeated * Math.max(1, total),
                    (long) defeated * Math.max(1, other.total));
        }

        CompoundTag save() {
            var tag = new CompoundTag();
            tag.putString("ids", ids);
            tag.putString("players", players);
            tag.putInt("waves", cleared);
            tag.putInt("ticks", ticks);
            if (total > 0) {
                tag.putInt("defeated", defeated);
                tag.putInt("total", total);
            }
            return tag;
        }
    }
    private static final Comparator<Score> PERFORMANCE = Comparator.comparingInt(Score::cleared).reversed()
            .thenComparing(Score::compareProgress).thenComparingInt(Score::ticks);
    static final Comparator<Score> ORDER = PERFORMANCE.thenComparing(Score::ids);
    static List<Score> ranked(List<Score> scores, Score score) {
        var sorted = new ArrayList<>(scores);
        sorted.add(score);
        sorted.sort(ORDER);
        var seen = new HashSet<String>();
        return sorted.stream().filter(s -> seen.add(s.ids())).limit(10).toList();
    }

    // V1 stored the time of defeat and no progress. Its times cannot be converted to clear times.
    static String legacyKey(String map, boolean team) {
        return "endless/" + map + "/" + (team ? "team" : "solo");
    }

    static String key(String map, String mode, String week, boolean team) {
        return key(map, mode, ChallengeDifficulty.NORMAL, week, team);
    }

    static String key(String map, String mode, ChallengeDifficulty difficulty, String week, boolean team) {
        // Normal retains the original coop_1 keys so existing records remain intact.
        // Weekly always locks to HARD, using its own difficulty-scoped key.
        var effective = difficulty.effectiveForMode(mode.equals("weekly"));
        if (effective == ChallengeDifficulty.NORMAL) {
            return "coop_1/" + previousKey(map, mode, week, team);
        }
        if (mode.equals("endless")) {
            return "coop_1/endless_v2/" + map + "/" + effective.id() + "/" + (team ? "team" : "solo");
        }
        return "coop_1/" + mode + "/" + map + "/" + effective.id() + "/" + (team ? "team" : "solo")
                + (mode.equals("weekly") ? "/" + week : "");
    }

    static String previousKey(String map, String mode, String week, boolean team) {
        if (mode.equals("endless")) return "endless_v2/" + map + "/" + (team ? "team" : "solo");
        return mode + "/" + map + "/" + (team ? "team" : "solo") + (mode.equals("weekly") ? "/" + week : "");
    }
    static List<Score> read(CompoundTag data, String key) {
        var rows = new ArrayList<Score>();
        var list = data.getList(key, Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            var t = list.getCompound(i);
            rows.add(new Score(t.getString("ids"), t.getString("players"), t.getInt("waves"), t.getInt("ticks"),
                    t.getInt("defeated"), t.getInt("total")));
        }
        return rows;
    }

    private String key, ids, names;
    private int started, lastClear;
    private boolean endless;
    private Set<UUID> defeated;

    void start(String map, String mode, String week, List<ServerPlayer> players, int now) {
        start(map, mode, ChallengeDifficulty.NORMAL, week, players, now);
    }

    void start(String map, String mode, ChallengeDifficulty difficulty, String week, List<ServerPlayer> players, int now) {
        key = key(map, mode, difficulty, week, players.size() > 1);
        ids = String.join(",", players.stream().map(p -> p.getUUID().toString()).sorted().toList());
        names = String.join("、", players.stream().map(ServerPlayer::getScoreboardName).toList());
        started = lastClear = now;
        endless = mode.equals("endless");
        defeated = null;
    }

    void beginWave() {
        if (endless) defeated = new HashSet<>();
    }

    void defeated(UUID enemy) {
        if (defeated != null) defeated.add(enemy);
    }

    void cleared(int now) {
        lastClear = now;
        defeated = null;
    }

    Score score(int cleared, int now, int enemyCount) {
        if (!endless) return new Score(ids, names, cleared, now - started);
        if (defeated == null) return new Score(ids, names, cleared, lastClear - started);
        // Include all scheduled reinforcements, even if the team fell before they spawned.
        return new Score(ids, names, cleared, lastClear - started, defeated.size(), enemyCount);
    }

    void record(MinecraftServer server, int cleared, int now, int enemyCount) {
        if (cleared < 1) return;
        var data = server.getCommandStorage().get(ID).copy();
        store(data, key, score(cleared, now, enemyCount));
        server.getCommandStorage().set(ID, data);
    }

    static void store(CompoundTag data, String key, Score result) {
        var list = new ListTag();
        for (var score : ranked(read(data, key), result)) list.add(score.save());
        data.put(key, list);
    }

    static List<String> formatRows(List<Score> rows, boolean endlessV2) {
        var lines = new ArrayList<String>();
        int rank = 0;
        for (int i = 0; i < rows.size(); i++) {
            var score = rows.get(i);
            if (!endlessV2 || i == 0 || PERFORMANCE.compare(rows.get(i - 1), score) != 0) rank = i + 1;
            if (endlessV2) {
                String progress = score.total() > 0 ? score.defeated() + "/" + score.total() : "0%";
                lines.add(String.format(Locale.ROOT, "%d. %s · %d 波 · 下波 %s · 清波 %.2f 秒",
                        rank, score.players(), score.cleared(), progress, score.ticks() / 20.0));
            } else {
                lines.add(String.format(Locale.ROOT, "%d. %s · %d 波 · %.1f 秒",
                        rank, score.players(), score.cleared(), score.ticks() / 20.0));
            }
        }
        return lines;
    }

    static String displayMap(MinecraftServer server, String key) {
        var data = server.getCommandStorage().get(ResourceLocation.fromNamespaceAndPath("cs2", "map"));
        String name = data.getString("lobby_map_name");
        if (key.equals(data.getString("lobby_points_map")) && !name.isBlank()) return name;
        return key.equals(data.getString("active")) ? "当前地图" : "本周地图";
    }

    static int show(CommandSourceStack source, String map, String mode, boolean team, Edition edition) {
        return show(source, map, mode, mode.equals("weekly") ? ChallengeDifficulty.HARD : ChallengeDifficulty.NORMAL,
                team, edition);
    }

    static int show(CommandSourceStack source, String map, String mode, ChallengeDifficulty difficulty,
                    boolean team, Edition edition) {
        String week = week();
        String locked = lockedMap(source.getServer(), week);
        if (mode.equals("weekly") && !locked.isEmpty()) map = locked;
        boolean endless = mode.equals("endless");
        var effective = difficulty.effectiveForMode(mode.equals("weekly"));
        String boardKey = switch (edition) {
            case CURRENT -> key(map, mode, effective, week, team);
            case PREVIOUS -> previousKey(map, mode, week, team);
            case LEGACY -> legacyKey(map, team);
        };
        var rows = read(source.getServer().getCommandStorage().get(ID), boardKey);
        String diffTag = edition == Edition.CURRENT ? " · " + effective.label() : "";
        String label = switch (mode) {
            case "survival" -> "生存";
            case "campaign" -> "战役";
            case "weekly" -> "每周挑战";
            case "endless" -> "无尽";
            default -> "合作挑战";
        };
        String title = label + switch (edition) {
            case CURRENT -> diffTag;
            case PREVIOUS -> endless ? " · 历史榜（清波用时）" : " · 历史榜";
            case LEGACY -> " · 历史榜（结算耗时）";
        };
        source.sendSystemMessage(Component.literal("§6" + displayMap(source.getServer(), map) + " · " + title + (mode.equals("weekly") ? " " + week : "")
                + (team ? " · 团队榜" : " · 单人榜") + (rows.isEmpty() ? " · 暂无记录" : "")));
        for (var line : formatRows(rows, endless && edition != Edition.LEGACY)) source.sendSystemMessage(Component.literal(line));
        return rows.size();
    }
}
