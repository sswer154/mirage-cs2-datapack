package com.sandrone.cs2fairplay;

import net.minecraft.commands.Commands;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

/** Stores the original inventory in the same player data as the current inventory. */
public final class MatchInventory {
    enum RestoreResult { RESTORED, NO_SAVED, FAILED }

    private static final DeferredRegister<AttachmentType<?>> ATTACHMENTS =
            DeferredRegister.create(NeoForgeRegistries.Keys.ATTACHMENT_TYPES, MatchState.SAVED_NAMESPACE);
    private static final DeferredHolder<AttachmentType<?>, AttachmentType<CompoundTag>> SAVED =
            ATTACHMENTS.register("match_inventory", () -> AttachmentType.builder(() -> new CompoundTag())
                    .serialize(CompoundTag.CODEC).copyOnDeath().build());

    private MatchInventory() {
    }

    static void register(IEventBus modBus) {
        ATTACHMENTS.register(modBus);
        NeoForge.EVENT_BUS.addListener(MatchInventory::registerCommands);
    }

    private static void registerCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("cs2inventory")
                .requires(source -> source.hasPermission(2))
                .then(Commands.literal("save").executes(context ->
                        save(context.getSource().getPlayerOrException())))
                .then(Commands.literal("can_raid").executes(context -> {
                    var player = context.getSource().getPlayerOrException();
                    return !hasSaved(player) && !Deathmatch.hasPendingReturn(player) ? 1 : 0;
                }))
                .then(Commands.literal("has_saved").executes(context ->
                        hasSharedSnapshot(context.getSource().getPlayerOrException()) ? 1 : 0))
                .then(Commands.literal("sync").executes(context ->
                        sync(context.getSource().getPlayerOrException())))
                .then(Commands.literal("restore").executes(context ->
                        restore(context.getSource().getPlayerOrException()))));
    }

    // Only the exact pre-upgrade format may omit the menu and hidden items.
    static boolean legacy(CompoundTag snapshot) {
        return snapshot.size() == 2 && snapshot.contains("Items") && snapshot.contains("Selected");
    }

    private static InventorySnapshot.Contents prepare(ServerPlayer player, CompoundTag snapshot)
            throws ReflectiveOperationException {
        return InventorySnapshot.prepare(player, snapshot, legacy(snapshot));
    }

    // Preflight the entire deathmatch roster before changing teams or consuming the lobby.
    static boolean preflight(ServerPlayer player) {
        if (ChallengeMode.hasReturn(player) || ModeOwnership.raid(player) || ModeOwnership.hunt(player)) return false;
        try {
            if (player.hasData(SAVED)) prepare(player, player.getData(SAVED));
            else {
                var snapshot = new CompoundTag();
                InventorySnapshot.captureItems(player, snapshot);
                prepare(player, snapshot);
            }
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            report(player, failure);
            return false;
        }
    }

    static int save(ServerPlayer player) {
        if (ChallengeMode.hasReturn(player) || ModeOwnership.raid(player) || ModeOwnership.hunt(player)) return 0;
        if (player.hasData(SAVED)) return preflight(player) ? 1 : 0;
        try {
            var snapshot = new CompoundTag();
            InventorySnapshot.captureItems(player, snapshot);
            var contents = prepare(player, snapshot);
            player.setData(SAVED, snapshot);
            if (!player.hasData(SAVED) || !snapshot.equals(player.getData(SAVED)))
                throw new IllegalStateException("入队背包保存失败");
            // The bomb datapack and Deathmatch clear ordinary slots after accepting entry.
            // Saving by itself must not empty the visible inventory.
            InventorySnapshot.isolateMenuAndSlots(player, contents.slots());
            return 1;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            report(player, failure);
            return 0;
        }
    }

    static boolean hasSaved(ServerPlayer player) {
        return player.hasData(SAVED) || ChallengeMode.hasReturn(player);
    }

    // Bomb rejoin runs even in the deathmatch lobby, before cs2_dm is set. Only the
    // owning mode may consume a deathmatch / challenge record during that window.
    private static boolean hasSharedSnapshot(ServerPlayer player) {
        return player.hasData(SAVED) && !ChallengeMode.hasReturn(player) && !ModeOwnership.raid(player)
                && !ModeOwnership.hunt(player) && !Deathmatch.hasPendingReturn(player);
    }

    static CompoundTag legacyChallengeInventory(ServerPlayer player) {
        return player.hasData(SAVED) ? player.getData(SAVED) : null;
    }

    static void finishLegacyChallenge(ServerPlayer player) {
        player.removeData(SAVED);
    }

    static boolean recoverUnassigned(ServerPlayer player) {
        return !ModeOwnership.raid(player) && !ModeOwnership.hunt(player) && ActivityTeams.compatible(player)
                && !Deathmatch.hasPendingReturn(player) && (!hasSaved(player) || restore(player) == 1);
    }

    static int restore(ServerPlayer player) {
        return hasSharedSnapshot(player) && restoreResult(player) == RestoreResult.RESTORED ? 1 : 0;
    }

    static RestoreResult restoreResult(ServerPlayer player) {
        if (ChallengeMode.hasReturn(player) || ModeOwnership.raid(player) || ModeOwnership.hunt(player)) return RestoreResult.FAILED;
        if (!player.hasData(SAVED)) return RestoreResult.NO_SAVED;
        // Vanilla saves neither the cursor nor the crafting area. Keep the attachment for next login.
        if (!player.isAlive() || player.hasDisconnected() || !player.server.isRunning()) return RestoreResult.FAILED;
        var snapshot = player.getData(SAVED);
        try {
            var contents = prepare(player, snapshot);
            GameType mode = legacy(snapshot) ? Deathmatch.originalMode(player) : GameType.byId(snapshot.getInt("mode"));
            // The cast command is a transition into spectator mode, not an exit to the lobby.
            if (player.getTeam() != null && "cs2_cast".equals(player.getTeam().getName())) mode = GameType.SPECTATOR;
            InventorySnapshot.clear(player, contents.slots());
            InventorySnapshot.setMode(player, mode);
            InventorySnapshot.write(player, contents, snapshot);
            player.removeData(SAVED);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            report(player, failure);
            return RestoreResult.FAILED;
        }
        player.sendSystemMessage(Component.literal("已返还入队前的背包物品。"));
        return RestoreResult.RESTORED;
    }

    private static boolean freeForHunt(ServerPlayer player) {
        // The attachment is shared with Bomb and Deathmatch. Never adopt another match's snapshot.
        return player != null && player.isAlive() && !player.hasDisconnected()
                && !player.hasData(SAVED) && !ChallengeMode.hasReturn(player)
                && !ModeOwnership.raid(player) && !ModeOwnership.rainport(player) && !ModeOwnership.hunt(player)
                && !Deathmatch.hasPendingReturn(player) && ActivityTeams.compatible(player);
    }

    public static boolean preflightExternal(ServerPlayer player) {
        if (!freeForHunt(player)) return false;
        try {
            var snapshot = new CompoundTag();
            InventorySnapshot.captureItems(player, snapshot);
            prepare(player, snapshot);
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            report(player, failure);
            return false;
        }
    }

    public static boolean saveExternal(ServerPlayer player) {
        if (!freeForHunt(player)) return false;
        try {
            var snapshot = new CompoundTag();
            InventorySnapshot.captureItems(player, snapshot);
            var contents = prepare(player, snapshot);
            player.setData(SAVED, snapshot);
            if (!player.hasData(SAVED) || !snapshot.equals(player.getData(SAVED)))
                throw new IllegalStateException("猎场入队背包保存失败");
            InventorySnapshot.isolateMenuAndSlots(player, contents.slots());
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            report(player, failure);
            if (player.hasData(SAVED)) restoreInternal(player);
            return false;
        }
    }

    public static boolean restoreExternal(ServerPlayer player) {
        if (player == null || !ModeOwnership.hunt(player) || ChallengeMode.hasReturn(player)
                || ModeOwnership.raid(player) || ModeOwnership.rainport(player)
                || Deathmatch.hasPendingReturn(player)) return false;
        return restoreInternal(player) == RestoreResult.RESTORED;
    }

    private static RestoreResult restoreInternal(ServerPlayer player) {
        if (!player.hasData(SAVED)) return RestoreResult.NO_SAVED;
        // Vanilla saves neither the cursor nor the crafting area. Keep the attachment for next login.
        if (!player.isAlive() || player.hasDisconnected() || !player.server.isRunning()) return RestoreResult.FAILED;
        var snapshot = player.getData(SAVED);
        try {
            var contents = prepare(player, snapshot);
            GameType mode = legacy(snapshot) ? Deathmatch.originalMode(player) : GameType.byId(snapshot.getInt("mode"));
            // The cast command is a transition into spectator mode, not an exit to the lobby.
            if (player.getTeam() != null && "cs2_cast".equals(player.getTeam().getName())) mode = GameType.SPECTATOR;
            InventorySnapshot.clear(player, contents.slots());
            InventorySnapshot.setMode(player, mode);
            InventorySnapshot.write(player, contents, snapshot);
            player.removeData(SAVED);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            report(player, failure);
            return RestoreResult.FAILED;
        }
        player.sendSystemMessage(Component.literal("已返还入队前的背包物品。"));
        return RestoreResult.RESTORED;
    }

    static int sync(ServerPlayer player) {
        InventorySnapshot.sync(player);
        return 1;
    }

    private static void report(ServerPlayer player, Throwable failure) {
        Cs2FairPlay.LOGGER.error("Cannot save or restore CS2 inventory for {}", player.getUUID(), failure);
        String text = player.hasData(SAVED)
                ? "背包核对失败，原始记录已保留。请联系管理员，修复后重新登录或退出队伍重试。"
                : !InventorySnapshot.safeMenu(player) ? "请先关闭工作台等外部容器，再加入队伍。"
                : "无法完整保存背包，请联系管理员检查背包模组与日志。";
        player.sendSystemMessage(Component.literal(text));
    }
}
