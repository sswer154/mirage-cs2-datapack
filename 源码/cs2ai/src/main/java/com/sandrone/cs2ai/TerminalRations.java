package com.sandrone.cs2ai;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Personal, run-scoped food. Only unconsumed tagged stacks may survive the armory swap. */
final class TerminalRations {
    private record Portion(Item item, int count) {}
    private static final Map<String, Portion> MENU = Map.of(
            "kelp", new Portion(Items.DRIED_KELP, 12),
            "salmon", new Portion(Items.COOKED_SALMON, 4),
            "steak", new Portion(Items.COOKED_BEEF, 3),
            "carrot", new Portion(Items.GOLDEN_CARROT, 3),
            "bread", new Portion(Items.BREAD, 2),
            "potato", new Portion(Items.BAKED_POTATO, 1));

    private final List<ItemStack> reserve = new ArrayList<>();
    private boolean claimed;

    boolean claimed() { return claimed; }
    boolean pending() { return !reserve.isEmpty(); }

    static ItemStack serving(String key) {
        var entry = MENU.get(key);
        return TerminalArt.mark(new ItemStack(entry.item, entry.count), key);
    }

    static boolean food(ItemStack stack) {
        if (stack.isEmpty() || !stack.has(DataComponents.FOOD)) return false;
        var data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null || !data.contains(TerminalArt.TAG)) return false;
        var portion = MENU.get(data.copyTag().getString(TerminalArt.TAG));
        return portion != null && stack.is(portion.item);
    }

    void enter(ServerPlayer player, List<ItemStack> selected) {
        // The saved overworld meters are restored by RaidWorldPlayer. Never
        // call this on rejoin or a player could refill by reconnecting.
        var food = player.getFoodData();
        food.setFoodLevel(20);
        food.setSaturation(0);
        food.setExhaustion(0);
        for (var stack : selected) reserve.add(stack.copy());
        refill(player);
    }

    boolean collect(ServerPlayer player) {
        if (claimed) return false;
        claimed = true;
        reserve.add(serving("bread"));
        reserve.add(serving("potato"));
        refill(player);
        return true;
    }

    private void keep(ItemStack stack) {
        if (food(stack)) reserve.add(stack.copy());
    }

    void exchange(ServerPlayer player, TerminalKit.Order order) {
        if (player.containerMenu != player.inventoryMenu) throw new IllegalStateException("请先关闭容器");
        var inv = player.getInventory();
        for (int slot = 0; slot < inv.getContainerSize(); slot++) keep(inv.getItem(slot));
        keep(player.inventoryMenu.getCarried());
        // The personal crafting grid is cleared too. Its result slot is a preview.
        for (int slot = 1; slot <= 4; slot++) keep(player.inventoryMenu.getSlot(slot).getItem());
        order.issue(player);
        refill(player);
    }

    void refill(ServerPlayer player) {
        if (reserve.isEmpty() || player.containerMenu != player.inventoryMenu || player.isCreative()) return;
        var inv = player.getInventory();
        boolean changed = false;
        for (var iter = reserve.iterator(); iter.hasNext();) {
            var stack = iter.next();
            int before = stack.getCount();
            inv.add(stack);
            changed |= stack.getCount() != before;
            if (stack.isEmpty()) iter.remove();
        }
        if (changed) {
            inv.setChanged();
            player.inventoryMenu.broadcastChanges();
        }
    }
}
