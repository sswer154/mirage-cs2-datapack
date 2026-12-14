package com.sandrone.cs2fairplay;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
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
    record Score(String ids, String players, int cleared, int ticks) {
        CompoundTag save() {
            var tag = new CompoundTag();
            tag.putString("ids", ids);
            tag.putString("players", players);
            tag.putInt("waves", cleared);
            tag.putInt("ticks", ticks);
            return tag;
        }
    }
    static final Comparator<Score> ORDER = Comparator.comparingInt(Score::cleared).reversed()
            .thenComparingInt(Score::ticks).thenComparing(Score::ids);
    static List<Score> ranked(List<Score> scores, Score score) {
        var sorted = new ArrayList<>(scores);
        sorted.add(score);
        sorted.sort(ORDER);
        var seen = new java.util.HashSet<String>();
        return sorted.stream().filter(s -> seen.add(s.ids())).limit(10).toList();
    }
    static String key(String map, String mode, String week, boolean team) {
        return mode + "/" + map + "/" + (team ? "team" : "solo") + (mode.equals("weekly") ? "/" + week : "");
    }
    private static List<Score> read(CompoundTag data, String key) {
        var rows = new ArrayList<Score>();
        var list = data.getList(key, Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            var t = list.getCompound(i);
            rows.add(new Score(t.getString("ids"), t.getString("players"), t.getInt("waves"), t.getInt("ticks")));
        }
        return rows;
    }

    private String key, ids, names;
    private int started;
    void start(String map, String mode, String week, List<ServerPlayer> players, int now) {
        key = key(map, mode, week, players.size() > 1);
        ids = String.join(",", players.stream().map(p -> p.getUUID().toString()).sorted().toList());
        names = String.join("、", players.stream().map(ServerPlayer::getScoreboardName).toList());
        started = now;
    }

    void record(MinecraftServer server, int cleared, int now) {
        if (cleared < 1) return;
        var data = server.getCommandStorage().get(ID).copy();
        var list = new ListTag();
        for (var score : ranked(read(data, key), new Score(ids, names, cleared, now - started))) list.add(score.save());
        data.put(key, list);
        server.getCommandStorage().set(ID, data);
    }

    static int show(CommandSourceStack source, String map, String mode, boolean team) {
        String week = week();
        String locked = lockedMap(source.getServer(), week);
        if (mode.equals("weekly") && !locked.isEmpty()) map = locked;
        var rows = read(source.getServer().getCommandStorage().get(ID), key(map, mode, week, team));
        source.sendSystemMessage(Component.literal("§6" + map + " · " + mode + (mode.equals("weekly") ? " " + week : "")
                + (team ? " · 团队榜" : " · 单人榜") + (rows.isEmpty() ? " · 暂无记录" : "")));
        int index = 0;
        for (var score : rows)
            source.sendSystemMessage(Component.literal(String.format(Locale.ROOT, "%d. %s · %d 波 · %.1f 秒",
                    ++index, score.players(), score.cleared(), score.ticks() / 20.0)));
        return rows.size();
    }
}
