package com.sandrone.cs2ai;

import java.util.List;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;

/** Keep ordinary item ids and the grenade/medical components intact on both sides. */
final class TerminalArt {
    static final List<String> KEYS = List.of("armory_key", "card", "charge", "toolset", "pier_key", "alpha1",
            "locker", "panel", "pump", "gate", "evac", "mask", "vision", "repair_kit", "medkit", "bandage",
            "he", "impact", "flash", "smoke", "teargas", "pass", "heal", "regen", "speed", "strength",
            "kelp", "salmon", "steak", "carrot", "bread", "potato", "rations");
    static final String TAG = "cs2_terminal_model";
    private TerminalArt() {}

    static ItemStack mark(ItemStack stack, String key) {
        if (!KEYS.contains(key)) throw new IllegalArgumentException(key);
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.putString(TAG, key));
        return stack;
    }

    static ItemStack icon(String key, String title) {
        var stack = mark(new ItemStack(Items.PAPER), key);
        stack.set(DataComponents.ITEM_NAME, Component.literal(title));
        stack.set(DataComponents.MAX_STACK_SIZE, 1);
        return stack;
    }
}
