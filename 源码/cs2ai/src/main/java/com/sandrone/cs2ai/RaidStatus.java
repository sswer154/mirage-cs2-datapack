package com.sandrone.cs2ai;

import java.util.Map;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/** Read-only bridge for the optional lobby/history mod. */
public final class RaidStatus {
    private RaidStatus() {}

    public static String terminal(ServerPlayer p) {
        var provider = TerminalAccess.campaignProvider();
        return provider == null ? "终点站尚未部署" : provider.lobbyStatus(p);
    }

    public static String status(ServerPlayer p) { return RaidLoop.lobbyStatus(p); }

    private static boolean hasData(ServerLevel level) {
        var resources = level.getServer().getResourceManager();
        java.util.function.Predicate<String> available = file -> resources.getResource(
                net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("cs2", "icebreaker/" + file + ".json"))
                .isPresent();
        return available.test("loadout") && available.test("loot") && (available.test("raid_v3") || available.test("raid_v4"));
    }

    public static CompoundTag history(MinecraftServer server, UUID player) {
        var record = RaidRecords.get(server).history(player);
        var best = record.getCompound("Best");
        var times = new CompoundTag();
        for (var key : best.getAllKeys()) times.putString(key, RaidRecords.duration(best.getInt(key)));
        record.put("BestTimes", times);
        return record;
    }

    static String describe(ServerPlayer player, ServerLevel level, RaidWorld world, RaidRules rules,
                           Map<UUID, RaidLoop.Member> squad, boolean closing, boolean eligible) {
        boolean offline = level == null || world == null;
        boolean member = squad.containsKey(player.getUUID());
        String reason = offline ? "地图未就绪" : closing ? "正在结算"
                : rules != null ? (RaidLoop.paused() ? "等待重连" : "突袭进行中")
                : world.active() || world.pending(player.getUUID()) ? "等待存档恢复"
                : !hasData(level) ? "破冰船数据包缺失"
                : !member && player.level() != level ? "需返回主世界"
                : !eligible && !member ? "请先退出其他对局或队伍" : "";
        int ready = (int) squad.values().stream().filter(m -> m.cart.ready).count();
        return summary(squad.size(), ready, member, reason);
    }

    static String summary(int players, int ready, boolean member, String reason) {
        if (!reason.isEmpty()) return players + "/4 · " + reason;
        if (!member && players >= 4) return "4/4 · 队伍已满";
        return players + "/4 · " + (member ? "继续配装" : "可加入")
                + (players == 0 ? " · 等待组队" : " · 已准备 " + ready + "/" + players);
    }
}
