package com.sandrone.cs2ai;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.random.RandomGenerator;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Unit;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;

/** Normal-slot mission items for Terminal entry tickets and the Alpha-1 evidence case. */
final class TerminalItems {
    static final String TICKET_KEY = "cs2ai_terminal_ticket";
    static final String TICKET_RUN = "cs2ai_ticket_run";
    static final String TICKET_SERIAL = "cs2ai_ticket_serial";
    static final String ALPHA1_KEY = "cs2ai_alpha1_case";
    static final String ALPHA1_RUN = "cs2ai_alpha1_run";
    static final String ALPHA1_SERIAL = "cs2ai_alpha1_serial";
    private static final int CHEST_SLOTS = 27;

    private TerminalItems() {}

    static ItemStack createRaidTicket(UUID match) {
        var stack = new ItemStack(Items.NAME_TAG);
        stack.set(DataComponents.MAX_STACK_SIZE, 1);
        stack.set(DataComponents.HIDE_ADDITIONAL_TOOLTIP, Unit.INSTANCE);
        stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        stack.set(DataComponents.RARITY, Rarity.EPIC);
        stack.set(DataComponents.ITEM_NAME, Component.literal("港口通行证（战局凭证）").withStyle(ChatFormatting.GOLD));
        stack.set(DataComponents.LORE, new ItemLore(List.of(
                Component.literal("破冰船船长室固定刷新").withStyle(ChatFormatting.GRAY),
                Component.literal("占用 1 格常规背包，阵亡后掉入遗物箱").withStyle(ChatFormatting.GRAY),
                Component.literal("携至 H 区撤离后，存活撤离队员各得 1 张终点站门票").withStyle(ChatFormatting.AQUA))));
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
            tag.putBoolean(TICKET_KEY, true);
            tag.putUUID(TICKET_RUN, match);
            tag.putUUID(TICKET_SERIAL, UUID.randomUUID());
        });
        return stack;
    }

    static ItemStack createAlpha1Case(UUID runId) {
        var stack = new ItemStack(Items.RECOVERY_COMPASS);
        stack.set(DataComponents.MAX_STACK_SIZE, 1);
        stack.set(DataComponents.HIDE_ADDITIONAL_TOOLTIP, Unit.INSTANCE);
        stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        stack.set(DataComponents.RARITY, Rarity.EPIC);
        stack.set(DataComponents.ITEM_NAME, Component.literal("Alpha-1 罪证箱").withStyle(ChatFormatting.LIGHT_PURPLE));
        stack.set(DataComponents.LORE, new ItemLore(List.of(
                Component.literal("终点站高难解锁关键任务物").withStyle(ChatFormatting.GRAY),
                Component.literal("占用 1 格常规背包，阵亡后掉入遗物箱").withStyle(ChatFormatting.GRAY),
                Component.literal("携至 T9 气垫船撤离可解锁真相结局「救世主」").withStyle(ChatFormatting.AQUA))));
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
            tag.putBoolean(ALPHA1_KEY, true);
            tag.putUUID(ALPHA1_RUN, runId);
            tag.putUUID(ALPHA1_SERIAL, UUID.randomUUID());
        });
        return stack;
    }

    static boolean isRaidTicket(ItemStack stack) {
        if (stack.isEmpty()) return false;
        var data = stack.get(DataComponents.CUSTOM_DATA);
        return data != null && data.copyTag().getBoolean(TICKET_KEY);
    }

    static boolean isAlpha1Case(ItemStack stack) {
        if (stack.isEmpty()) return false;
        var data = stack.get(DataComponents.CUSTOM_DATA);
        return data != null && data.copyTag().getBoolean(ALPHA1_KEY);
    }

    static boolean isTerminalMissionItem(ItemStack stack) {
        return isRaidTicket(stack) || isAlpha1Case(stack);
    }

    static boolean matchesRaidTicket(ItemStack stack, UUID match) {
        if (stack.isEmpty() || match == null || !stack.is(Items.NAME_TAG)
                || stack.getCount() != 1 || stack.getMaxStackSize() != 1) return false;
        var data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) return false;
        var tag = data.copyTag();
        return tag.getBoolean(TICKET_KEY)
                && tag.hasUUID(TICKET_RUN) && match.equals(tag.getUUID(TICKET_RUN))
                && tag.hasUUID(TICKET_SERIAL);
    }

    static boolean matchesAlpha1Case(ItemStack stack, UUID runId) {
        if (stack.isEmpty() || runId == null || !stack.is(Items.RECOVERY_COMPASS)
                || stack.getCount() != 1 || stack.getMaxStackSize() != 1) return false;
        var data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) return false;
        var tag = data.copyTag();
        return tag.getBoolean(ALPHA1_KEY)
                && tag.hasUUID(ALPHA1_RUN) && runId.equals(tag.getUUID(ALPHA1_RUN))
                && tag.hasUUID(ALPHA1_SERIAL);
    }

    static boolean hasValidRaidTicket(Inventory inventory, int unlocked, UUID match) {
        if (inventory == null || match == null) return false;
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            if (slot >= unlocked && slot != Inventory.SLOT_OFFHAND) continue;
            if (matchesRaidTicket(inventory.getItem(slot), match)) return true;
        }
        return false;
    }

    static boolean hasValidAlpha1Case(Inventory inventory, int unlocked, UUID runId) {
        if (inventory == null || runId == null) return false;
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            if (slot >= unlocked && slot != Inventory.SLOT_OFFHAND) continue;
            if (matchesAlpha1Case(inventory.getItem(slot), runId)) return true;
        }
        return false;
    }

    static int captainTicketSlot(Map<Integer, ?> occupied, RandomGenerator random) {
        var free = new ArrayList<Integer>(CHEST_SLOTS);
        for (int slot = 0; slot < CHEST_SLOTS; slot++) {
            if (!occupied.containsKey(slot)) free.add(slot);
        }
        if (free.isEmpty()) throw new IllegalStateException("Captain cache has no free slot for terminal ticket");
        return free.get(random.nextInt(free.size()));
    }

    static boolean isCaptainCache(RaidWorldPlan plan, RaidWorldPlan.Cache cache) {
        return cache.temporary()
                || (plan.ship() != null && cache.pos().equals(plan.ship().offset().offset(-18, 104, 69)));
    }
}
