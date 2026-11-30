package com.sandrone.cs2fairplay;

import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

public final class AmmoBoxSwap {
    private static final ResourceLocation BOX = ResourceLocation.fromNamespaceAndPath("tacz", "ammo_box");
    private static final ResourceLocation GUN = ResourceLocation.fromNamespaceAndPath("tacz", "modern_kinetic_gun");

    private AmmoBoxSwap() {}

    public static boolean allowed(Player player, Slot slot) {
        return slot != null && slot.container == player.getInventory() && slot.getContainerSlot() < Inventory.INVENTORY_SIZE
                && allowed(slot.getItem(), player.getOffhandItem());
    }

    public static boolean allowed(ItemStack first, ItemStack second) {
        return (isMatchBox(first) || isMatchBox(second)) && !isGun(first) && !isGun(second);
    }

    private static boolean isMatchBox(ItemStack item) {
        var data = item.get(DataComponents.CUSTOM_DATA);
        return BOX.equals(BuiltInRegistries.ITEM.getKey(item.getItem()))
                && data != null && data.copyTag().getBoolean("AllTypeCreative");
    }

    private static boolean isGun(ItemStack item) {
        return GUN.equals(BuiltInRegistries.ITEM.getKey(item.getItem()));
    }
}
