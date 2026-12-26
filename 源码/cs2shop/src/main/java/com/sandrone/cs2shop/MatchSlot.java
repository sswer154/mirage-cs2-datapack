package com.sandrone.cs2shop;

import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

/** Only choose a destination at delivery time. Never sort a player's inventory. */
enum MatchSlot {
    PRIMARY(0), SECONDARY(1), MELEE(2), SHOP(3), THROWABLE(-1), RESERVE(-1);

    private static final int FIRST_SPARE = 4;
    private final int preferred;

    MatchSlot(int preferred) {
        this.preferred = preferred;
    }

    int destination(Container bag, List<Integer> replaced, int available) {
        int end = Math.min(available, Math.min(Inventory.INVENTORY_SIZE, bag.getContainerSize()));
        if (preferred >= 0 && preferred < end
                && (replaced.contains(preferred) || bag.getItem(preferred).isEmpty())) return preferred;
        // An exchange may reuse its own slot, including a custom position, but never an offhand.
        for (int i : replaced) if (i >= 0 && i < end) return i;
        for (int i = FIRST_SPARE; i < end; i++) if (bag.getItem(i).isEmpty()) return i;
        // Keep the DM respawn shop accessible when only a reserved hotbar position is free.
        // A throwable never spills into 1–4. Keep slot 1 free for the primary for as long as possible.
        if (preferred >= 0 && preferred < end) {
            for (int i = Math.min(end, FIRST_SPARE) - 1; i >= 0; i--) if (bag.getItem(i).isEmpty()) return i;
        }
        return -1;
    }

    int place(ServerPlayer player, ItemStack item) {
        var bag = player.getInventory();
        int slot = destination(bag, List.of(), GunPurchase.availableSlots(player));
        if (item.isEmpty() || slot < 0) {
            // Automatic checks run every tick. Only show a message for an explicit purchase.
            if (this == THROWABLE) player.sendSystemMessage(Component.literal("请先腾出 5 至 9 号位或背包空间。"));
            return 0;
        }
        bag.setItem(slot, item);
        bag.setChanged();
        player.containerMenu.broadcastChanges();
        return 1;
    }
}
