package com.sandrone.cs2pve.hunt;

import java.util.List;
import java.util.stream.IntStream;
import net.minecraft.network.protocol.game.ClientboundSetCarriedItemPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;

/** Independent copies: mutating a magazine in combat must never mutate the checkpoint. */
record HuntLoadout(List<ItemStack> items, int selected, ItemStack carried, List<ItemStack> crafting) {
    static HuntLoadout capture(ServerPlayer player) {
        return new HuntLoadout(copy(player.getInventory()), player.getInventory().selected,
                player.containerMenu.getCarried().copy(), copy(player.inventoryMenu.getCraftSlots()));
    }

    private static List<ItemStack> copy(Container container) {
        return IntStream.range(0, container.getContainerSize())
                .mapToObj(i -> container.getItem(i).copy()).toList();
    }

    static void clear(ServerPlayer p) {
        p.stopUsingItem();
        p.containerMenu.setCarried(ItemStack.EMPTY);
        p.inventoryMenu.setCarried(ItemStack.EMPTY);
        p.inventoryMenu.getCraftSlots().clearContent();
        p.closeContainer();
        p.getInventory().clearContent();
    }

    void restore(ServerPlayer p) {
        for (int i = 0; i < items.size(); i++) p.getInventory().setItem(i, items.get(i).copy());
        p.getInventory().selected = selected;
        p.containerMenu.setCarried(carried.copy());
        for (int i = 0; i < crafting.size(); i++) p.inventoryMenu.getCraftSlots().setItem(i, crafting.get(i).copy());
        sync(p);
    }

    static void sync(ServerPlayer p) {
        p.getInventory().setChanged();
        if (!HuntBossWire.connected(p)) return;
        p.inventoryMenu.broadcastFullState();
        if (p.containerMenu != p.inventoryMenu) p.containerMenu.broadcastFullState();
        p.connection.send(new ClientboundSetCarriedItemPacket(p.getInventory().selected));
    }
}
