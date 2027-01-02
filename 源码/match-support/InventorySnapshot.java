package cs2_inventory_package;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.protocol.game.ClientboundSetCarriedItemPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import org.slf4j.Logger;

/** Shared by the independently packaged raid and match mods. All decoding precedes live writes. */
abstract class InventorySnapshot {
    private static final Logger LOGGER = LogUtils.getLogger();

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

    private static int inventoryIndex(int slot) {
        if (slot >= 0 && slot < 36) return slot;
        if (slot >= 100 && slot <= 103) return slot - 100 + 36;
        if (slot == 150) return 40;
        throw new IllegalStateException("背包槽位无效: " + slot);
    }

    static ItemStack decode(HolderLookup.Provider registries, CompoundTag item) {
        if (item.isEmpty()) return ItemStack.EMPTY;
        String rawId = item.getString("id");
        ResourceLocation expectedId = ResourceLocation.tryParse(rawId);
        if (expectedId == null) throw new IllegalStateException("物品ID无效: " + rawId);
        int expectedCount = item.contains("count", Tag.TAG_ANY_NUMERIC) ? item.getInt("count") : 1;
        if (expectedCount <= 0) throw new IllegalStateException("物品数量无效: " + expectedId + " x" + expectedCount);
        var stack = ItemStack.parse(registries, item)
                .orElseThrow(() -> new IllegalStateException("物品无法解码: " + expectedId));
        if (stack.isEmpty()) throw new IllegalStateException("物品解码为空: " + expectedId);
        var actualId = BuiltInRegistries.ITEM.getKey(stack.getItem());
        if (!actualId.equals(expectedId))
            throw new IllegalStateException("物品ID不匹配: 期望 " + expectedId + " 实际 " + actualId);
        if (stack.getCount() != expectedCount)
            throw new IllegalStateException("物品数量不匹配: " + expectedId + " 期望 " + expectedCount + " 实际 " + stack.getCount());
        var normalized = stack.saveOptional(registries);
        var comparable = item.copy();
        comparable.remove("Slot");
        if (!normalized.equals(comparable)) {
            LOGGER.warn("背包物品 {} x{} 存在 NBT 规范化差异，按结构化校验继续恢复", expectedId, expectedCount);
        }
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

    record Contents(Inventory inventory, Menu menu, ChallengeSlots slots,
                    ListTag normalizedItems, Tag normalizedCarried, List<Tag> normalizedCraft) {}

    static Inventory decodeInventory(HolderLookup.Provider registries, ServerPlayer player, ListTag items) {
        var expected = new HashMap<Integer, ItemStack>(items.size());
        for (var value : items) {
            if (!(value instanceof CompoundTag tag) || !tag.contains("Slot", Tag.TAG_BYTE))
                throw new IllegalStateException("背包槽位无效");
            int index = inventoryIndex(Byte.toUnsignedInt(tag.getByte("Slot")));
            var stack = decode(registries, tag);
            expected.put(index, stack);
        }
        var inventory = new Inventory(player);
        for (var entry : expected.entrySet()) inventory.setItem(entry.getKey(), entry.getValue());
        int nonEmpty = 0;
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            var actual = inventory.getItem(i);
            var want = expected.getOrDefault(i, ItemStack.EMPTY);
            if (!actual.isEmpty()) nonEmpty++;
            if (want.isEmpty() != actual.isEmpty()
                    || !want.isEmpty() && (want.getItem() != actual.getItem() || want.getCount() != actual.getCount())) {
                throw new IllegalStateException("背包物品槽位 " + i + " 解码核对失败");
            }
        }
        if (nonEmpty != expected.size())
            throw new IllegalStateException("背包物品数量核对失败: 期望 " + expected.size() + " 实际 " + nonEmpty);
        return inventory;
    }

    static Contents prepare(ServerPlayer player, CompoundTag snapshot, boolean legacy, GameType targetMode)
            throws ReflectiveOperationException {
        if (snapshot == null || !(snapshot.get("Items") instanceof ListTag items))
            throw new IllegalStateException("缺少入场背包，保留现有物品");
        if (!legacy && !complete(snapshot)) throw new IllegalStateException("背包快照字段不完整");
        if (!validSlots(items) || !snapshot.contains("Selected", Tag.TAG_INT))
            throw new IllegalStateException("背包槽位无效");
        var registries = player.registryAccess();
        var inventory = decodeInventory(registries, player, items);
        var normalizedItems = inventory.save(new ListTag());
        if (!items.equals(normalizedItems)) {
            LOGGER.warn("玩家 {} 背包快照存在无害 NBT 规范化差异，已按结构化校验继续恢复（条目数={}）",
                    player.getScoreboardName(), items.size());
        }
        inventory.selected = snapshot.getInt("Selected");
        if (!Inventory.isHotbarSlot(inventory.selected)) throw new IllegalStateException("选中槽位无效");
        if (legacy) {
            return new Contents(inventory, new Menu(ItemStack.EMPTY, new ItemStack[0]), null,
                    normalizedItems, null, List.of());
        }
        var menu = decodeMenu(registries, snapshot);
        var normalizedCarried = menu.carried().saveOptional(registries);
        var normalizedCraft = new ArrayList<Tag>(menu.craft().length);
        for (var stack : menu.craft()) normalizedCraft.add(stack.saveOptional(registries));
        var slots = new ChallengeSlots(player, snapshot, targetMode);
        if (slots.stage(inventory)) normalizedItems = inventory.save(new ListTag());
        return new Contents(inventory, menu, slots, normalizedItems, normalizedCarried, List.copyOf(normalizedCraft));
    }

    static Contents prepare(ServerPlayer player, CompoundTag snapshot, boolean legacy) throws ReflectiveOperationException {
        return prepare(player, snapshot, legacy, snapshot == null ? null : GameType.byId(snapshot.getInt("mode")));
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

    private static boolean sameItemAndCount(ItemStack expected, ItemStack actual) {
        if (expected.isEmpty() != actual.isEmpty()) return false;
        return expected.isEmpty() || expected.getItem() == actual.getItem() && expected.getCount() == actual.getCount();
    }

    static void write(ServerPlayer player, Contents contents, CompoundTag snapshot) throws ReflectiveOperationException {
        if (contents.slots != null) contents.slots.restore(player, contents.inventory);
        var inventory = player.getInventory();
        inventory.replaceWith(contents.inventory);
        inventory.setChanged();
        contents.menu.apply(player);
        sync(player);
        var savedItems = inventory.save(new ListTag());
        if (!savedItems.equals(contents.normalizedItems)) {
            LOGGER.warn("玩家 {} 返还背包存在 NBT 序列化差异，按槽位结构核对继续", player.getScoreboardName());
        }
        if (inventory.selected != snapshot.getInt("Selected"))
            throw new IllegalStateException("返还背包选中槽位核对失败");
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            if (!sameItemAndCount(contents.inventory.getItem(i), inventory.getItem(i)))
                throw new IllegalStateException("返还背包槽位 " + i + " 核对失败");
        }
        if (contents.slots == null) return; // Pre-upgrade records only contain Items and Selected.
        contents.slots.verify(player);
        contents.slots.verifyVisible(inventory);
        var carried = player.inventoryMenu.getCarried();
        if (!sameItemAndCount(contents.menu.carried(), carried))
            throw new IllegalStateException("返还光标物品核对失败");
        if (!carried.saveOptional(player.registryAccess()).equals(contents.normalizedCarried)) {
            LOGGER.warn("玩家 {} 返还光标物品存在 NBT 序列化差异，已按结构核对通过", player.getScoreboardName());
        }
        var grid = player.inventoryMenu.getCraftSlots();
        for (int i = 0; i < grid.getContainerSize(); i++) {
            var stack = grid.getItem(i);
            if (!sameItemAndCount(contents.menu.craft()[i], stack))
                throw new IllegalStateException("返还合成格核对失败");
            if (!stack.saveOptional(player.registryAccess()).equals(contents.normalizedCraft.get(i))) {
                LOGGER.warn("玩家 {} 返还合成格 {} 存在 NBT 序列化差异，已按结构核对通过", player.getScoreboardName(), i);
            }
        }
    }
}
