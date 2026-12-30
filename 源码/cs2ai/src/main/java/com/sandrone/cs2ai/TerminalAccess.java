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
        /** Verify the live run, membership, dimension, and that the player is not downed. */
        boolean isStandingMember(ServerPlayer player, UUID runId);
        /** Verify the actual T9 extraction volume in this instance of the map. */
        boolean atExtraction(ServerPlayer player, UUID runId);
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
        if (!TerminalLedger.get(server).retry()) throw new TerminalLedger.Unavailable(null);
    }

    static CompoundTag unavailable() {
        var out = new CompoundTag();
        out.putBoolean("Unavailable", true);
        out.putBoolean("Success", false);
        out.putString("Code", "STORAGE_UNAVAILABLE");
        out.putString("Message", TerminalLedger.UNAVAILABLE);
        return out;
    }

    /** Record a Hard-or-higher clear from tidal_station, rainport, or hunt. */
    public static boolean recordHardPlusClear(MinecraftServer server, UUID playerId, String source) {
        if (server == null || playerId == null || source == null) return false;
        TerminalProgression data;
        try {
            data = TerminalProgression.get(server);
        } catch (TerminalLedger.Unavailable failure) {
            TerminalLedger.deferClear(playerId, source);
            throw failure;
        }
        boolean newly = data.recordHardPlusClear(playerId, source);
        if (!newly) {
            if (data.isDirty()) flush(server);
            return false;
        }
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
        try {
            var ledger = TerminalLedger.get(server);
            return ledger.uncommitted() ? unavailable() : describe(server, playerId, ledger);
        } catch (TerminalLedger.Unavailable failure) {
            return unavailable();
        }
    }

    private static CompoundTag describe(MinecraftServer server, UUID playerId, TerminalLedger ledger) {
        var data = ledger.data;
        var p = data.readProfile(playerId);
        long lifetime = ledger.records.history(playerId).getLong("CollectionPoints");
        var out = new CompoundTag();
        out.putInt("Tickets", p.tickets);
        out.putInt("Reserved", data.reserved(playerId));
        out.putInt("DeferredReturns", p.deferredReturns);
        out.putInt("MaxTickets", TerminalProgression.MAX_TICKETS);
        out.putLong("ExchangePoints", p.legacySynced ? p.exchangePoints : TerminalProgression.credit(p.exchangePoints, Math.max(0L, lifetime)));
        out.putInt("ExchangeCost", exchangeCost(server));
        out.putLong("LifetimePoints", lifetime);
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
        return exchangeTicket(server, playerId, UUID.randomUUID());
    }

    /** Reuse requestId on a retry of the same purchase. */
    public static CompoundTag exchangeTicket(MinecraftServer server, UUID playerId, UUID requestId) {
        if (playerId == null || requestId == null) throw new IllegalArgumentException("Missing account or request");
        int cost = exchangeCost(server);
        TerminalProgression.ExchangeResult result;
        try {
            result = TerminalLedger.get(server).transact(data -> {
                ensureLegacySynced(server, playerId);
                return data.recordExchange(playerId, cost, requestId);
            });
        } catch (TerminalLedger.Unavailable failure) {
            return unavailable();
        }
        var out = new CompoundTag();
        out.putBoolean("Success", result.success());
        out.putUUID("TransactionId", requestId);
        out.putString("Code", result.code().name());
        out.putInt("Tickets", result.tickets());
        out.putInt("MaxTickets", TerminalProgression.MAX_TICKETS);
        out.putLong("ExchangePoints", result.exchangePoints());
        out.putInt("ExchangeCost", result.cost());
        String message = switch (result.code()) {
            case OK -> "兑换成功：港口通行证 " + result.tickets() + "/" + TerminalProgression.MAX_TICKETS
                    + " · 剩余可兑换积分 " + result.exchangePoints();
            case AT_CAP -> "门票已达上限（含对局预扣），未扣除积分";
            case INSUFFICIENT_POINTS -> "可兑换积分不足（需要 " + result.cost() + "，当前 " + result.exchangePoints() + "）";
        };
        out.putString("Message", message);
        return out;
    }

    public static PreflightResult preflightSquad(MinecraftServer server, List<SquadMember> squad) {
        try {
            var ledger = TerminalLedger.get(server);
            if (ledger.uncommitted()) throw new TerminalLedger.Unavailable(null);
            return ledger.data.preflight(squad);
        } catch (TerminalLedger.Unavailable failure) {
            return new PreflightResult(false, List.of(TerminalLedger.UNAVAILABLE), false, List.of(), List.of());
        }
    }

    public static TerminalRunHandle beginTerminalRun(MinecraftServer server, UUID runId, List<SquadMember> squad) {
        var ledger = TerminalLedger.get(server);
        var check = ledger.data.preflight(squad);
        if (!check.ok()) throw new IllegalStateException(String.join("；", check.errors()));
        for (var member : squad) {
            if (!standing(server.getPlayerList().getPlayer(member.id()), runId))
                throw new IllegalStateException(member.name() + " 尚未准备好进入终点站");
        }
        return ledger.transact(data -> data.beginRun(runId, squad));
    }

    private static boolean standing(ServerPlayer player, UUID runId) {
        var campaign = provider;
        return player != null && player.isAlive() && !player.isSpectator() && !player.hasDisconnected()
                && player.server.getPlayerList().getPlayer(player.getUUID()) == player
                && campaign != null && campaign.active() && campaign.isStandingMember(player, runId);
    }

    // Resolve the entire roster before the campaign restores any pre-raid inventory.
    public static SettlementResult settleTerminalRun(MinecraftServer server, UUID runId, boolean extracted) {
        var data = TerminalProgression.get(server);
        var run = data.active(runId);
        var survivors = new java.util.ArrayList<UUID>();
        boolean truth = false;
        if (run != null && extracted) {
            var campaign = provider;
            if (campaign == null || !campaign.active()) throw new IllegalStateException("无法核实终点站撤离区域");
            for (var id : run.members()) {
                var player = server.getPlayerList().getPlayer(id);
                if (!standing(player, runId) || !campaign.atExtraction(player, runId)) continue;
                survivors.add(id);
                if (run.caseSerial() != null && hasAlpha1InInventory(player, runId)) truth = true;
            }
        }
        var result = data.settleRun(runId, extracted, survivors, truth);
        flush(server);
        return result;
    }

    /** Compatibility with the preview API. Neither client-provided assertion is evidence. */
    @Deprecated
    public static SettlementResult settleTerminalRun(MinecraftServer server, UUID runId, boolean extracted,
                                                     List<UUID> ignoredPlayers, boolean ignoredCase) {
        return settleTerminalRun(server, runId, extracted);
    }

    public static boolean abortAndRefundTerminalRun(MinecraftServer server, UUID runId) {
        var report = TerminalProgression.get(server).abortAndRefundRun(runId);
        flush(server);
        if (report == null) return false;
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

    public static ItemStack createAlpha1CaseForRun(MinecraftServer server, UUID runId) {
        return TerminalLedger.get(server).transact(data -> {
            var item = TerminalItems.createAlpha1Case(runId);
            data.issueCase(runId, TerminalItems.serial(item, TerminalItems.ALPHA1_SERIAL));
            return item;
        });
    }

    public static boolean hasAlpha1InInventory(ServerPlayer player, UUID runId) {
        if (!standing(player, runId)) return false;
        var run = TerminalProgression.get(player.server).active(runId);
        return run != null && run.members().contains(player.getUUID()) && run.caseSerial() != null
                && TerminalItems.hasValidAlpha1Case(player.getInventory(), RaidKit.available(player), runId, run.caseSerial());
    }

    static boolean mayPickUpCase(ServerPlayer player, ItemStack stack) {
        var id = TerminalItems.serial(stack, TerminalItems.ALPHA1_RUN);
        try {
            if (id == null || !standing(player, id)) return false;
            var run = TerminalProgression.get(player.server).active(id);
            return run != null && run.members().contains(player.getUUID())
                    && TerminalItems.matchesAlpha1Case(stack, id, run.caseSerial());
        } catch (TerminalLedger.Unavailable failure) {
            return false;
        }
    }

    public static void broadcastAlpha1Drop(Collection<ServerPlayer> team, String fallenName, BlockPos pos) {
        var notice = Component.literal("§d[Alpha-1 罪证箱] §f" + fallenName + " 的遗物箱包含罪证箱 · " + pos.toShortString());
        for (var player : team) player.sendSystemMessage(notice);
    }
}
