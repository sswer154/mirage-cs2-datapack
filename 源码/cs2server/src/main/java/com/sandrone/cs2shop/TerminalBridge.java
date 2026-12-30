package com.sandrone.cs2shop;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;

/** Optional reflection bridge for displaying Terminal ticket and Alpha-1 unlock progress. */
final class TerminalBridge {
    private TerminalBridge() {}

    static String lobbyStatus(net.minecraft.server.level.ServerPlayer player) {
        try {
            var status = (String) Class.forName("com.sandrone.cs2ai.RaidStatus")
                    .getMethod("terminal", net.minecraft.server.level.ServerPlayer.class).invoke(null, player);
            var tickets = compactLobbyLine(summary(player.server, player.getUUID()));
            return tickets.isEmpty() ? status : status + " · " + tickets;
        } catch (ReflectiveOperationException | LinkageError missing) {
            return "终点站暂不可用";
        }
    }

    static CompoundTag summary(MinecraftServer server, UUID playerId) {
        if (server == null || playerId == null) return null;
        try {
            return (CompoundTag) Class.forName("com.sandrone.cs2ai.TerminalAccess")
                    .getMethod("summary", MinecraftServer.class, UUID.class).invoke(null, server, playerId);
        } catch (ReflectiveOperationException | LinkageError unavailable) {
            return null;
        }
    }

    static CompoundTag exchangeTicket(MinecraftServer server, UUID playerId) {
        if (server == null || playerId == null) return null;
        try {
            return (CompoundTag) Class.forName("com.sandrone.cs2ai.TerminalAccess")
                    .getMethod("exchangeTicket", MinecraftServer.class, UUID.class).invoke(null, server, playerId);
        } catch (ReflectiveOperationException | LinkageError unavailable) {
            return null;
        }
    }

    static List<String> statusLore(CompoundTag data) {
        if (data == null || data.getBoolean("Unavailable")) return List.of("通行证信息暂不可用");
        var lines = new ArrayList<String>();
        lines.add("港口通行证 " + data.getInt("Tickets") + "/" + data.getInt("MaxTickets"));
        if (data.getInt("Reserved") > 0) lines.add("本局已预扣 1 张，结算前保留退款名额");
        lines.add("可兑换藏品积分 " + data.getLong("ExchangePoints") + " / 单价 " + data.getInt("ExchangeCost"));
        String t = data.getBoolean("TidalCleared") ? "✓" : "○";
        String r = data.getBoolean("RainportCleared") ? "✓" : "○";
        String h = data.getBoolean("HuntCleared") ? "✓" : "○";
        lines.add("Alpha-1 罪证箱 " + data.getInt("ClearedCount") + "/3 · "
                + t + " 潮汐  " + r + " 雨港  " + h + " 猎场");
        lines.add("终点站：出击 " + data.getInt("TerminalRuns")
                + " · 普通 " + data.getInt("NormalClears")
                + " · 救世主 " + data.getInt("TruthClears"));
        lines.add(data.getBoolean("TerminalMapReady") ? "终点站战役已就绪" : "战役暂未开放");
        return lines;
    }

    static String compactLobbyLine(CompoundTag data) {
        if (data == null || data.getBoolean("Unavailable")) return "";
        return "门票 " + data.getInt("Tickets") + "/" + data.getInt("MaxTickets")
                + " · Alpha-1 " + data.getInt("ClearedCount") + "/3";
    }
}
