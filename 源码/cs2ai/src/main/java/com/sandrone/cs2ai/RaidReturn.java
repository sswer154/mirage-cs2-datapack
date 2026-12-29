package com.sandrone.cs2ai;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.Objects;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.storage.LevelResource;

/** A receipt in the same NBT as the inventory makes journal removal retryable. */
public final class RaidReturn {
    static final String TICKET = "returnId";
    static final String RECEIPT = "cs2ai:raid_return";
    private static final String MENU = "cs2ai:raid_return_menu";
    private static final WeakHashMap<ServerPlayer, UUID> menus = new WeakHashMap<>();
    private static final ThreadLocal<Proof> saving = new ThreadLocal<>();
    private final ServerPlayer player;
    private final UUID ticket;

    public interface Saver {
        void cs2ai$saveReturningPlayer(ServerPlayer player);
    }

    RaidReturn(ServerPlayer player, UUID ticket) {
        this.player = player;
        this.ticket = ticket;
    }

    static boolean received(CompoundTag data, UUID ticket) {
        var persisted = data.getCompound(Player.PERSISTED_NBT_TAG);
        return persisted.hasUUID(RECEIPT) && ticket.equals(persisted.getUUID(RECEIPT));
    }

    void apply(CompoundTag original) {
        var data = player.getPersistentData();
        // A previous attempt may have returned everything but failed to retire
        // the journal. Never replace newer progress with that original snapshot.
        if (received(data, ticket)) return;
        RaidWorldPlayer.restore(player, original);
        var persisted = data.getCompound(Player.PERSISTED_NBT_TAG);
        persisted.putUUID(RECEIPT, ticket);
        data.put(Player.PERSISTED_NBT_TAG, persisted);
        menus.put(player, ticket);
        beforeSave(player);
    }

    // InventoryFree persists locked slots separately. Compare with the live
    // return, including any later progress when retrying a committed receipt.
    record Proof(UUID player, UUID ticket, ListTag items, int selected, Tag menu, CompoundTag slots) {
        boolean matches(CompoundTag root) {
            var data = root.getCompound("NeoForgeData");
            if (!root.hasUUID("UUID") || !player.equals(root.getUUID("UUID")) || !received(data, ticket)
                    || !root.contains("SelectedItemSlot", Tag.TAG_INT) || root.getInt("SelectedItemSlot") != selected
                    || !items.equals(root.get("Inventory")) || !Objects.equals(menu, data.get(MENU))) return false;
            if (!slots.contains("Locked")) return true;
            var attachments = root.getCompound("neoforge:attachments");
            return slots.get("Locked").equals(attachments.get("inventory_free:locked_inventory"))
                    && slots.get("Unlocked").equals(attachments.get("inventory_free:unlocked_slots"));
        }

        boolean verified(Path file) {
            try {
                return matches(NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap()));
            } catch (IOException failure) {
                throw new UncheckedIOException("Cannot confirm returned inventory in " + file, failure);
            }
        }
    }

    // NeoForge can skip a single failed attachment while the rest of the file
    // still contains a receipt. Never let that file replace the previous save.
    public static void checkPayload(Player player, CompoundTag root) {
        var proof = saving.get();
        if (proof != null && player.getUUID().equals(proof.player()) && !proof.matches(root))
            throw new IllegalStateException("Incomplete raid return for " + proof.player());
    }

    boolean persist() {
        var server = player.serverLevel().getServer();
        var path = server.getWorldPath(LevelResource.PLAYER_DATA_DIR).resolve(player.getStringUUID() + ".dat");
        var slots = new CompoundTag();
        try {
            ChallengeSlots.capture(player, slots);
        } catch (ReflectiveOperationException | LinkageError error) {
            throw new IllegalStateException("Cannot verify locked inventory", error);
        }
        beforeSave(player);
        var proof = new Proof(player.getUUID(), ticket, player.getInventory().save(new ListTag()),
                player.getInventory().selected, player.getPersistentData().get(MENU), slots);
        var previous = saving.get();
        saving.set(proof);
        try {
            ((Saver) server.getPlayerList()).cs2ai$saveReturningPlayer(player);
        } finally {
            if (previous == null) saving.remove();
            else saving.set(previous);
        }
        // PlayerDataStorage logs some failures and returns normally. Only
        // the actual target, never a backup or a callback, confirms success.
        return proof.verified(path);
    }

    // Vanilla player files omit the cursor and 2x2 crafting grid. Only track
    // a returned menu until it empties. Subsequent saves must never replay old items.
    public static void beforeSave(ServerPlayer player) {
        var ticket = menus.get(player);
        if (ticket == null) return;
        var data = player.getPersistentData();
        var menu = player.inventoryMenu;
        var grid = menu.getCraftSlots();
        if (!received(data, ticket) || (menu.getCarried().isEmpty() && grid.isEmpty())) {
            data.remove(MENU);
            menus.remove(player);
            return;
        }
        var backup = new CompoundTag();
        backup.putUUID(TICKET, ticket);
        backup.put("Carried", menu.getCarried().saveOptional(player.registryAccess()));
        var cells = new ListTag();
        for (int slot = 0; slot < grid.getContainerSize(); slot++)
            cells.add(grid.getItem(slot).saveOptional(player.registryAccess()));
        backup.put("Craft", cells);
        data.put(MENU, backup);
    }

    static void login(ServerPlayer player) {
        var data = player.getPersistentData();
        if (!data.contains(MENU) || menus.containsKey(player)) return;
        var saved = data.getCompound(MENU);
        if (!saved.hasUUID(TICKET) || !received(data, saved.getUUID(TICKET))
                || !saved.contains("Carried", Tag.TAG_COMPOUND)
                || saved.getList("Craft", Tag.TAG_COMPOUND).size() != player.inventoryMenu.getCraftSlots().getContainerSize()
                || !player.inventoryMenu.getCarried().isEmpty() || !player.inventoryMenu.getCraftSlots().isEmpty()) {
            throw new IllegalStateException("Cannot safely recover the returned cursor and crafting grid");
        }
        var items = InventorySnapshot.decodeMenu(player.registryAccess(), saved);
        items.apply(player);
        menus.put(player, saved.getUUID(TICKET));
        InventorySnapshot.sync(player);
    }
}
