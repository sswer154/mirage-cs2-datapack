package com.sandrone.cs2fairplay;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;
import java.util.function.ToLongFunction;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

enum MatchAward {
    KILLS("1st", 3, "%d 杀"),
    GRENADE("最佳掷弹兵", 1, "%d 杀"),
    MELEE("刀锋战士", 1, "%d 杀"),
    HEADSHOT("猎头者", 1, "爆头 %d 个"),
    FIRST_KILL("先声夺人", 1, "%d 次"),
    MULTIKILL("陆战英豪", 1, "%d 次"),
    TEAM_KILL("队友杀手", 1, "%d 次"),
    SNIPER("神射手", 51, "%d 米击杀");

    final String label;
    final long minimum;
    private final String suffix;

    MatchAward(String label, long minimum, String suffix) {
        this.label = label;
        this.minimum = minimum;
        this.suffix = suffix;
    }

    String suffix(long value) {
        return String.format(Locale.ROOT, suffix, value);
    }

    record Leaders<T>(long value, List<T> entries) {}

    static <T> Leaders<T> leaders(List<T> rows, ToLongFunction<T> metric, long minimum) {
        long best = minimum - 1;
        var winners = new ArrayList<T>();
        for (var row : rows) {
            long value = metric.applyAsLong(row);
            if (value < minimum || value < best) continue;
            if (value > best) {
                best = value;
                winners.clear();
            }
            winners.add(row);
        }
        return new Leaders<>(best, winners);
    }

    static Component message(MinecraftServer server, String title, List<String> names, String suffix) {
        var message = Component.literal(title).withStyle(ChatFormatting.GOLD);
        for (int i = 0; i < names.size(); i++) {
            if (i != 0) message.append(Component.literal("、").withStyle(ChatFormatting.GRAY));
            String name = names.get(i);
            var player = server.getPlayerList().getPlayerByName(name);
            message.append(player == null ? Component.literal(name).withStyle(ChatFormatting.YELLOW) : player.getDisplayName());
        }
        if (!suffix.isEmpty()) message.append(Component.literal("  " + suffix).withStyle(ChatFormatting.GOLD));
        return message;
    }

    static void broadcast(MinecraftServer server, Predicate<ServerPlayer> participant, Component message) {
        for (var player : server.getPlayerList().getPlayers()) {
            if (participant.test(player) || player.getTeam() != null && "cs2_cast".equals(player.getTeam().getName())) {
                player.sendSystemMessage(message);
            }
        }
    }
}
