package cs2_inventory_package;

import java.util.function.Consumer;
import java.util.function.Predicate;
import javax.annotation.Nullable;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;

/** A player's actual item location, including the personal grid and the active menu cursor. */
record PlayerItemSlot(ItemStack stack, Consumer<ItemStack> set) {
    void clear() {
        set.accept(ItemStack.EMPTY);
    }

    @Nullable
    static PlayerItemSlot find(Inventory inventory, int unlocked, Predicate<ItemStack> matches) {
        var owner = inventory.player;
        return find(inventory, unlocked, owner == null ? null : owner.inventoryMenu.getCraftSlots(),
                owner == null ? null : owner.containerMenu, matches);
    }

    @Nullable
    static PlayerItemSlot find(Inventory inventory, int unlocked, @Nullable Container grid,
                               @Nullable AbstractContainerMenu menu, Predicate<ItemStack> matches) {
        var storage = scan(inventory, Math.min(unlocked, Inventory.INVENTORY_SIZE), matches);
        if (storage != null) return storage;
        var offhand = inventory.getItem(Inventory.SLOT_OFFHAND);
        if (!offhand.isEmpty() && matches.test(offhand)) {
            return new PlayerItemSlot(offhand, item -> inventory.setItem(Inventory.SLOT_OFFHAND, item));
        }
        // The inventory's own 2x2 inputs never include the result or any open chest slots.
        if (grid != null) {
            var input = scan(grid, grid.getContainerSize(), matches);
            if (input != null) return input;
        }
        if (menu == null) return null;
        var carried = menu.getCarried();
        return !carried.isEmpty() && matches.test(carried) ? new PlayerItemSlot(carried, menu::setCarried) : null;
    }

    @Nullable
    private static PlayerItemSlot scan(Container container, int count, Predicate<ItemStack> matches) {
        for (int i = 0; i < count; i++) {
            var stack = container.getItem(i);
            if (stack.isEmpty() || !matches.test(stack)) continue;
            int slot = i;
            return new PlayerItemSlot(stack, item -> container.setItem(slot, item));
        }
        return null;
    }
}
