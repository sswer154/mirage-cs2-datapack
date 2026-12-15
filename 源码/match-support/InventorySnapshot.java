package cs2_inventory_package;

import java.util.HashSet;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.protocol.game.ClientboundSetCarriedItemPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;

/** Shared by the independently packaged raid and match mods. All decoding precedes live writes. */
abstract class InventorySnapshot {

    static boolean validSlots(ListTag items) {
        var seen = new HashSet<Integer>();
        for (var value : items) {
            if (!(value instanceof CompoundTag tag) || !tag.contains("Slot", Tag.TAG_BYTE)) return false;
            int slot = Byte.toUnsignedInt(tag.getByte("Slot"));
            if (!(slot < 36 || slot >= 100 && slot <= 103 || slot == 150) || !seen.add(slot)) return false;
        }
        return true;
    }

    static boolean complete(CompoundTag snapshot) {
        return snapshot.contains("mode", Tag.TAG_INT) && snapshot.getInt("mode") >= 0 && snapshot.getInt("mode") <= 3
                && snapshot.contains("Selected", Tag.TAG_INT) && Inventory.isHotbarSlot(snapshot.getInt("Selected"))
                && snapshot.get("Items") instanceof ListTag items && validSlots(items)
                && snapshot.contains("StackCount", Tag.TAG_INT) && snapshot.getInt("StackCount") == items.size()
                && snapshot.contains("Carried", Tag.TAG_COMPOUND)
                && snapshot.get("Craft") instanceof ListTag grid && grid.size() == 4 && grid.getElementType() == Tag.TAG_COMPOUND
                && snapshot.contains("Unlocked", Tag.TAG_INT)
                && (snapshot.getInt("Unlocked") == -1 && !snapshot.contains("Locked")
                    || snapshot.getInt("Unlocked") >= 0 && snapshot.get("Locked") instanceof ListTag);
    }

    static boolean safeMenu(ServerPlayer player) {
        // Closing a workbench/anvil returns its inputs *after* capture, possibly dropping them.
        var menu = player.containerMenu;
        String name = menu.getClass().getName();
        return menu == player.inventoryMenu || menu.getClass() == ChestMenu.class
                || menu instanceof ChestMenu && name.startsWith("com.sandrone.")
                || name.equals("com.sandrone.cs2shop.ShopMenu");
    }

    static void captureItems(ServerPlayer player, CompoundTag snapshot) throws ReflectiveOperationException {
        if (!safeMenu(player)) throw new IllegalStateException("请先关闭工作台等外部容器");
        snapshot.putInt("mode", player.gameMode.getGameModeForPlayer().getId());
        var inventory = player.getInventory();
        snapshot.put("Items", inventory.save(new ListTag()));
        int stacks = 0;
        for (int i = 0; i < inventory.getContainerSize(); i++)
            if (!inventory.getItem(i).isEmpty()) stacks++;
        snapshot.putInt("StackCount", stacks);
        snapshot.putInt("Selected", inventory.selected);
        snapshot.put("Carried", player.containerMenu.getCarried().saveOptional(player.registryAccess()));
        var grid = player.inventoryMenu.getCraftSlots();
        var craft = new ListTag();
        for (int i = 0; i < grid.getContainerSize(); i++)
            craft.add(grid.getItem(i).saveOptional(player.registryAccess()));
        snapshot.put("Craft", craft);
        ChallengeSlots.capture(player, snapshot);
    }

    private static ItemStack decode(HolderLookup.Provider registries, CompoundTag item) {
        if (item.isEmpty()) return ItemStack.EMPTY;
        var stack = ItemStack.parse(registries, item).orElseThrow();
        if (!stack.saveOptional(registries).equals(item))
            throw new IllegalStateException("物品组件不完整");
        return stack;
    }

    record Menu(ItemStack carried, ItemStack[] craft) {
        void apply(ServerPlayer player) {
            var grid = player.inventoryMenu.getCraftSlots();
            for (int i = 0; i < craft.length; i++) grid.setItem(i, craft[i]);
            player.inventoryMenu.setCarried(carried);
        }
    }

    static Menu detachMenu(ServerPlayer player) {
        var carried = player.containerMenu.getCarried();
        var grid = player.inventoryMenu.getCraftSlots();
        var craft = new ItemStack[InventoryMenu.CRAFT_SLOT_COUNT];
        for (int i = 0; i < craft.length; i++) craft[i] = grid.getItem(i);
        player.containerMenu.setCarried(ItemStack.EMPTY);
        player.inventoryMenu.setCarried(ItemStack.EMPTY);
        player.inventoryMenu.clearCraftingContent();
        return new Menu(carried, craft);
    }

    static Menu decodeMenu(HolderLookup.Provider registries, CompoundTag snapshot) {
        var grid = snapshot.getList("Craft", Tag.TAG_COMPOUND);
        var craft = new ItemStack[grid.size()];
        for (int i = 0; i < craft.length; i++) craft[i] = decode(registries, grid.getCompound(i));
        return new Menu(decode(registries, snapshot.getCompound("Carried")), craft);
    }

    record Contents(Inventory inventory, Menu menu, ChallengeSlots slots) {}

    static Contents prepare(ServerPlayer player, CompoundTag snapshot, boolean legacy) throws ReflectiveOperationException {
        if (snapshot == null || !(snapshot.get("Items") instanceof ListTag items))
            throw new IllegalStateException("缺少入场背包，保留现有物品");
        if (!legacy && !complete(snapshot)) throw new IllegalStateException("背包快照字段不完整");
        if (!validSlots(items) || !snapshot.contains("Selected", Tag.TAG_INT))
            throw new IllegalStateException("背包槽位无效");
        var inventory = new Inventory(player);
        inventory.load(items.copy());
        if (!items.equals(inventory.save(new ListTag())))
            throw new IllegalStateException("背包物品无法完整解码");
        inventory.selected = snapshot.getInt("Selected");
        if (!Inventory.isHotbarSlot(inventory.selected)) throw new IllegalStateException("选中槽位无效");
        if (legacy) return new Contents(inventory, new Menu(ItemStack.EMPTY, new ItemStack[0]), null);
        return new Contents(inventory, decodeMenu(player.registryAccess(), snapshot), new ChallengeSlots(player, snapshot));
    }

    static void isolateMenuAndSlots(ServerPlayer player, ChallengeSlots slots) throws ReflectiveOperationException {
        // Closing the menu first would return the cursor and grid to a potentially full inventory.
        player.stopUsingItem();
        detachMenu(player);
        player.closeContainer();
        if (slots != null) slots.clear(player);
    }

    static void clear(ServerPlayer player, ChallengeSlots slots) throws ReflectiveOperationException {
        isolateMenuAndSlots(player, slots);
        player.getInventory().clearContent();
    }

    static void sync(ServerPlayer player) {
        player.inventoryMenu.broadcastFullState();
        if (player.containerMenu != player.inventoryMenu) player.containerMenu.broadcastFullState();
        player.connection.send(new ClientboundSetCarriedItemPacket(player.getInventory().selected));
    }

    static void setMode(ServerPlayer player, GameType mode) {
        if (player.gameMode.getGameModeForPlayer() != mode) player.setGameMode(mode);
        if (player.gameMode.getGameModeForPlayer() != mode) throw new IllegalStateException("游戏模式恢复被取消");
    }

    static void write(ServerPlayer player, Contents contents, CompoundTag snapshot) throws ReflectiveOperationException {
        if (contents.slots != null) contents.slots.restore(player, contents.inventory);
        var inventory = player.getInventory();
        inventory.replaceWith(contents.inventory);
        inventory.setChanged();
        contents.menu.apply(player);
        sync(player);
        if (!inventory.save(new ListTag()).equals(snapshot.get("Items")) || inventory.selected != snapshot.getInt("Selected"))
            throw new IllegalStateException("返还背包核对失败");
        if (contents.slots == null) return; // Pre-upgrade records only contain Items and Selected.
        contents.slots.verify(player);
        if (!player.inventoryMenu.getCarried().saveOptional(player.registryAccess()).equals(snapshot.get("Carried")))
            throw new IllegalStateException("返还光标物品核对失败");
        var grid = player.inventoryMenu.getCraftSlots();
        var expected = snapshot.getList("Craft", Tag.TAG_COMPOUND);
        for (int i = 0; i < grid.getContainerSize(); i++)
            if (!grid.getItem(i).saveOptional(player.registryAccess()).equals(expected.getCompound(i)))
                throw new IllegalStateException("返还合成格核对失败");
    }
}
