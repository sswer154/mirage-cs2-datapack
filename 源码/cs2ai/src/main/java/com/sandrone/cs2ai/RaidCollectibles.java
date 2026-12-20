package com.sandrone.cs2ai;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;

/** Inert souvenirs. Only a successful personal extraction credits the local raid history. */
enum RaidCollectibles {
    LOW("collectible_low", "旧航海唱片残片", 100, ChatFormatting.GREEN, Rarity.UNCOMMON),
    MEDIUM("collectible_medium", "声呐晶片", 300, ChatFormatting.AQUA, Rarity.RARE),
    HIGH("collectible_high", "船长的海洋之心", 800, ChatFormatting.LIGHT_PURPLE, Rarity.EPIC);

    private static final String KEY = "cs2ai_collectible";
    private static final String RUN = "cs2ai_collection_run";
    private static final String SERIAL = "cs2ai_collection_serial";
    final String id;
    final String label;
    final int points;
    final ChatFormatting color;
    final Rarity rarity;

    RaidCollectibles(String id, String label, int points, ChatFormatting color, Rarity rarity) {
        this.id = id;
        this.label = label;
        this.points = points;
        this.color = color;
        this.rarity = rarity;
    }

    private Item icon() {
        return switch (this) {
            case LOW -> Items.DISC_FRAGMENT_5;
            case MEDIUM -> Items.ECHO_SHARD;
            case HIGH -> Items.HEART_OF_THE_SEA;
        };
    }

    static RaidCollectibles tier(String id) {
        for (var tier : values()) if (tier.id.equals(id)) return tier;
        return null;
    }

    ItemStack create(UUID match) {
        var stack = new ItemStack(icon());
        stack.set(DataComponents.MAX_STACK_SIZE, 1);
        stack.set(DataComponents.ITEM_NAME, Component.literal(label).withStyle(color));
        stack.set(DataComponents.RARITY, rarity);
        stack.set(DataComponents.LORE, new ItemLore(List.of(
                Component.literal("个人撤离得分 +" + points).withStyle(ChatFormatting.GOLD),
                Component.literal("放入背包并在 H 区站立撤离 · 仅计战绩").withStyle(ChatFormatting.GRAY))));
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
            tag.putString(KEY, id);
            tag.putUUID(RUN, match);
            tag.putUUID(SERIAL, UUID.randomUUID());
        });
        return stack;
    }

    static boolean marked(ItemStack stack) {
        var data = stack.get(DataComponents.CUSTOM_DATA);
        return data != null && data.copyTag().contains(KEY);
    }

    record Tally(int count, int points) {
        static final Tally EMPTY = new Tally(0, 0);
    }

    // Only carried items count. Exclude the cursor, crafting slots and open containers.
    static Tally carried(Inventory inventory, int unlocked, UUID match, Set<UUID> credited) {
        int count = 0, points = 0;
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            if (slot >= unlocked && slot != Inventory.SLOT_OFFHAND) continue;
            var stack = inventory.getItem(slot);
            var data = stack.get(DataComponents.CUSTOM_DATA);
            if (data == null || stack.getCount() != 1 || stack.getMaxStackSize() != 1) continue;
            var tag = data.copyTag();
            if (!tag.hasUUID(RUN) || !match.equals(tag.getUUID(RUN)) || !tag.hasUUID(SERIAL)) continue;
            var tier = tier(tag.getString(KEY));
            if (tier == null || !stack.is(tier.icon()) || !credited.add(tag.getUUID(SERIAL))) continue;
            count++;
            points += tier.points;
        }
        return new Tally(count, points);
    }
}
