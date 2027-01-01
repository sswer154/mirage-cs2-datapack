package com.sandrone.cs2grenade;

import net.minecraft.core.component.DataComponents;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;

/** Search and remove the carried objective while the player has a different menu open. */
public final class C4Regression {
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        if (net.neoforged.fml.loading.LoadingModList.get() == null)
            net.neoforged.fml.loading.LoadingModList.of(java.util.List.of(), java.util.List.of(),
                    java.util.List.of(), new java.util.ArrayList<>(), java.util.Map.of());
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        var bag = new Inventory(null);
        var grid = new SimpleContainer(4);
        var menu = ChestMenu.oneRow(1, bag);
        var bomb = new ItemStack(Items.NAUTILUS_SHELL);
        CustomData.update(DataComponents.CUSTOM_DATA, bomb, data -> data.putBoolean("cs2_bomb", true));
        menu.getSlot(0).set(bomb.copy());
        bag.setItem(1, new ItemStack(Items.NAUTILUS_SHELL));
        for (int i = 0; i < 7; i++) {
            if (i < 4) grid.setItem(i, bomb);
            else if (i == 4) menu.setCarried(bomb);
            else bag.setItem(i == 5 ? Inventory.SLOT_OFFHAND : 35, bomb);
            var at = PlayerItemSlot.find(bag, Inventory.INVENTORY_SIZE, grid, menu, C4Objective::isBomb);
            check(at != null && at.stack() == bomb, "missing carrier at " + i);
            at.clear();
            check(PlayerItemSlot.find(bag, Inventory.INVENTORY_SIZE, grid, menu, C4Objective::isBomb) == null,
                    "stale C4 at " + i);
        }
        check(menu.getSlot(0).hasItem() && !bag.getItem(1).isEmpty(), "chest bomb and plain shell untouched");
        System.out.println("C4Regression PASS");
    }
}
