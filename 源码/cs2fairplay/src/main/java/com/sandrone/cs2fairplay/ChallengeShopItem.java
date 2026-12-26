package com.sandrone.cs2fairplay;

import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;

final class ChallengeShopItem {
    private ChallengeShopItem() {}

    static boolean matches(ItemStack stack) {
        if (!stack.is(Items.DIAMOND)) return false;
        var tag = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        return tag.getBoolean("cs2_shop_item") && "challenge/main".equals(tag.getString("cs2_shop_id"));
    }

    private static ItemStack diamond() {
        var stack = new ItemStack(Items.DIAMOND);
        var tag = new CompoundTag();
        tag.putBoolean("cs2_shop_item", true);
        tag.putString("cs2_shop_id", "challenge/main");
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        stack.set(DataComponents.ITEM_NAME, Component.literal("补给商店").withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD));
        stack.set(DataComponents.LORE, new ItemLore(List.of(Component.literal("波间休整时右键打开补给商店")
                .withStyle(style -> style.withColor(ChatFormatting.GRAY).withItalic(false)))));
        stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        stack.set(DataComponents.MAX_STACK_SIZE, 1);
        return stack;
    }

    // Never run equip again: it would replace a purchased loadout. Respect a moved diamond.
    static void ensure(ServerPlayer player) {
        var bag = player.getInventory();
        if (matches(player.containerMenu.getCarried())) return;
        for (var slot : player.inventoryMenu.slots) if (matches(slot.getItem())) return;
        int limit = ChallengeAmmo.availableSlots(player);
        int slot = limit > 3 && bag.getItem(3).isEmpty() ? 3 : bag.getFreeSlot();
        if (slot >= 0 && slot < limit) {
            bag.setItem(slot, diamond());
            bag.setChanged();
        } else if (player.containerMenu.getCarried().isEmpty()) {
            player.containerMenu.setCarried(diamond());
        } else {
            player.sendSystemMessage(Component.literal("背包已满，休整时可用 /cs2challenge shop 打开补给商店。"));
        }
        MatchInventory.sync(player);
    }
}
