package com.sandrone.cs2ai;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

/** Public cross-mod progression bridge and extensible campaign contract for Terminal. */
public final class TerminalAccess {
    private static volatile CampaignProvider provider;

    private TerminalAccess() {}

    public record SquadMember(UUID id, String name, boolean wantsAlpha1) {}

    public record PreflightResult(boolean ok, List<String> errors, boolean truthRoute,
                                  List<UUID> alpha1Carriers, List<UUID> missingTicketMembers) {}

    public record TerminalRunHandle(UUID runId, List<UUID> members, boolean truthRoute,
                                    List<UUID> alpha1Carriers) {}

    public enum ExtractionEnding { NORMAL_ESCAPE, SAVIOR_TRUTH, FAILED }

    public record SettlementResult(ExtractionEnding ending, List<UUID> extractedMembers,
                                   boolean alpha1Extracted) {}

    /** Extension hook registered by the Terminal campaign module when the new map ships. */
    public interface CampaignProvider {
        String mapId();
        boolean active();
        String lobbyStatus(ServerPlayer viewer);
        boolean openStaging(ServerPlayer viewer);
    }

    public static void registerCampaignProvider(CampaignProvider campaignProvider) {
        provider = campaignProvider;
    }

    public static CampaignProvider campaignProvider() {
        return provider;
    }

    static int parseExchangeCost(JsonObject loot) {
        if (loot == null || !loot.has("ticketExchangePoints")) return TerminalProgression.DEFAULT_EXCHANGE_COST;
        var el = loot.get("ticketExchangePoints");
        if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isNumber()) {
            return TerminalProgression.DEFAULT_EXCHANGE_COST;
        }
        return Math.max(TerminalProgression.MIN_EXCHANGE_COST, el.getAsInt());
    }

    public static int exchangeCost(MinecraftServer server) {
        var key = ResourceLocation.fromNamespaceAndPath("cs2", "icebreaker/loot.json");
        var resource = server.getResourceManager().getResource(key);
        if (resource.isEmpty()) return TerminalProgression.DEFAULT_EXCHANGE_COST;
        try (var reader = new InputStreamReader(resource.get().open(), StandardCharsets.UTF_8)) {
            return parseExchangeCost(JsonParser.parseReader(reader).getAsJsonObject());
        } catch (Exception error) {
            LogUtils.getLogger().warn("[cs2terminal] fallback to default ticketExchangePoints", error);
            return TerminalProgression.DEFAULT_EXCHANGE_COST;
        }
    }

    static void ensureLegacySynced(MinecraftServer server, UUID playerId) {
        long legacy = RaidRecords.get(server).history(playerId).getLong("CollectionPoints");
        TerminalProgression.get(server).syncLegacyPoints(playerId, legacy);
    }

    static void flush(MinecraftServer server) {
        try {
            server.overworld().getDataStorage().save();
        } catch (RuntimeException error) {
            LogUtils.getLogger().warn("[cs2terminal] deferred SavedData save", error);
        }
    }

    /** Record a Hard-or-higher clear from tidal_station, rainport, or hunt. */
    public static boolean recordHardPlusClear(MinecraftServer server, UUID playerId, String source) {
        if (server == null || playerId == null || source == null) return false;
        ensureLegacySynced(server, playerId);
        var data = TerminalProgression.get(server);
        boolean newly = data.recordHardPlusClear(playerId, source);
        if (!newly) return false;
        flush(server);
        var player = server.getPlayerList().getPlayer(playerId);
        if (player != null) {
            var p = data.readProfile(playerId);
            String label = switch (TerminalProgression.normalizeSource(source)) {
                case "tidal" -> "潮汐研究站";
                case "rainport" -> "雨夜临港";
                case "hunt" -> "僵尸猎场";
                default -> source;
            };
            if (p.alpha1Unlocked()) {
                player.sendSystemMessage(Component.literal(
                        "§d§l[终点站] §f已完成 " + label + "（困难及以上），Alpha-1 罪证箱已解锁（3/3）！"));
            } else {
                player.sendSystemMessage(Component.literal(
                        "§b[终点站] §f已记录 " + label + " 困难及以上通关 · Alpha-1 解锁进度 " + p.clearedCount() + "/3"));
            }
        }
        return true;
    }

    public static boolean isAlpha1Unlocked(MinecraftServer server, UUID playerId) {
        return TerminalProgression.get(server).alpha1Unlocked(playerId);
    }

    public static CompoundTag summary(MinecraftServer server, UUID playerId) {
        ensureLegacySynced(server, playerId);
        var data = TerminalProgression.get(server);
        var p = data.readProfile(playerId);
        var out = new CompoundTag();
        out.putInt("Tickets", p.tickets);
        out.putInt("MaxTickets", TerminalProgression.MAX_TICKETS);
        out.putLong("ExchangePoints", p.exchangePoints);
        out.putInt("ExchangeCost", exchangeCost(server));
        out.putLong("LifetimePoints", RaidRecords.get(server).history(playerId).getLong("CollectionPoints"));
        out.putBoolean("TidalCleared", p.tidalCleared);
        out.putBoolean("RainportCleared", p.rainportCleared);
        out.putBoolean("HuntCleared", p.huntCleared);
        out.putInt("ClearedCount", p.clearedCount());
        out.putBoolean("Alpha1Unlocked", p.alpha1Unlocked());
        out.putInt("NormalClears", p.normalClears);
        out.putInt("TruthClears", p.truthClears);
        out.putInt("TerminalRuns", p.terminalRuns);
        out.putBoolean("TerminalMapReady", provider != null);
        out.putInt("PendingEscrows", data.pendingEscrowCount());
        return out;
    }

    public static CompoundTag exchangeTicket(MinecraftServer server, UUID playerId) {
        ensureLegacySynced(server, playerId);
        int cost = exchangeCost(server);
        var result = TerminalProgression.get(server).recordExchange(playerId, cost);
        var out = new CompoundTag();
        out.putBoolean("Success", result.success());
        out.putString("Code", result.code().name());
        out.putInt("Tickets", result.tickets());
        out.putInt("MaxTickets", TerminalProgression.MAX_TICKETS);
        out.putLong("ExchangePoints", result.exchangePoints());
        out.putInt("ExchangeCost", result.cost());
        String message = switch (result.code()) {
            case OK -> "兑换成功：港口通行证 " + result.tickets() + "/" + TerminalProgression.MAX_TICKETS
                    + " · 剩余可兑换积分 " + result.exchangePoints();
            case AT_CAP -> "门票已达上限（" + TerminalProgression.MAX_TICKETS + "/" + TerminalProgression.MAX_TICKETS + "），未扣除积分";
            case INSUFFICIENT_POINTS -> "可兑换积分不足（需要 " + result.cost() + "，当前 " + result.exchangePoints() + "）";
        };
        out.putString("Message", message);
        if (result.success()) flush(server);
        return out;
    }

    public static PreflightResult preflightSquad(MinecraftServer server, List<SquadMember> squad) {
        return TerminalProgression.get(server).preflight(squad);
    }

    public static TerminalRunHandle beginTerminalRun(MinecraftServer server, UUID runId, List<SquadMember> squad) {
        var handle = TerminalProgression.get(server).beginRun(runId, squad);
        flush(server);
        return handle;
    }

    public static SettlementResult settleTerminalRun(MinecraftServer server, UUID runId, boolean extracted,
                                                     List<UUID> aliveExtractedMembers, boolean alpha1CarriedOut) {
        var result = TerminalProgression.get(server).settleRun(runId, extracted, aliveExtractedMembers, alpha1CarriedOut);
        flush(server);
        return result;
    }

    public static boolean abortAndRefundTerminalRun(MinecraftServer server, UUID runId) {
        var report = TerminalProgression.get(server).abortAndRefundRun(runId);
        if (report == null) return false;
        flush(server);
        for (var id : report.refundedMembers()) {
            var player = server.getPlayerList().getPlayer(id);
            if (player != null) {
                int count = TerminalProgression.get(server).tickets(id);
                player.sendSystemMessage(Component.literal("§e[终点站] 对局异常终止，已自动退还 1 张港口通行证（当前 "
                        + count + "/" + TerminalProgression.MAX_TICKETS + "）"));
            }
        }
        return true;
    }

    public static ItemStack createAlpha1CaseForRun(UUID runId) {
        return TerminalItems.createAlpha1Case(runId);
    }

    public static boolean hasAlpha1InInventory(ServerPlayer player, UUID runId) {
        return TerminalItems.hasValidAlpha1Case(player.getInventory(), player.getInventory().getContainerSize(), runId);
    }

    public static void broadcastAlpha1Drop(Collection<ServerPlayer> team, String fallenName, BlockPos pos) {
        var notice = Component.literal("§d[Alpha-1 罪证箱] §f" + fallenName + " 的遗物箱包含罪证箱 · " + pos.toShortString());
        for (var player : team) player.sendSystemMessage(notice);
    }
}
