package com.sandrone.cs2ai;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;

final class BotLoadout {
    static final String PRIMARY = "primary";
    static final String SECONDARY = "secondary";
    static final int MAX_BACKPACK = 36;
    static final List<String> BACKPACK = java.util.stream.IntStream.rangeClosed(1, MAX_BACKPACK)
            .mapToObj(index -> "utility" + index).toList();

    static int defaultCapacity(int role) {
        return switch (role) {
            case 1, 2 -> 6;
            case 3 -> 12;
            default -> 4;
        };
    }

    static int occupiedCapacity(CompoundTag loadouts) {
        for (int index = BACKPACK.size() - 1; index >= 0; index--) {
            String slot = BACKPACK.get(index);
            if (loadouts.getAllKeys().stream().map(loadouts::getCompound).anyMatch(kit -> kit.contains(slot))) {
                return index + 1;
            }
        }
        return 0;
    }

    static int fingerprint(HolderLookup.Provider registry, ItemStack stack) {
        return stack.save(registry).hashCode();
    }

    private BotLoadout() {}

    static CompoundTag slots(CompoundTag stored) {
        if (!stored.contains("id")) return stored.copy();
        var slots = new CompoundTag();
        slots.put(PRIMARY, stored.copy());
        return slots;
    }

    static boolean gunSlot(String key) {
        return PRIMARY.equals(key) || SECONDARY.equals(key);
    }

    static boolean validSlot(String key, int capacity) {
        int index = BACKPACK.indexOf(key);
        return gunSlot(key) || index >= 0 && index < capacity;
    }

    static ItemStack read(HolderLookup.Provider registry, CompoundTag slots, String key) {
        if (!slots.contains(key)) return ItemStack.EMPTY;
        return ItemStack.parse(registry, slots.getCompound(key)).orElse(ItemStack.EMPTY);
    }

    static List<ItemStack> backpack(HolderLookup.Provider registry, CompoundTag slots, int capacity) {
        var items = new ArrayList<ItemStack>();
        for (String key : BACKPACK.subList(0, capacity)) {
            var item = read(registry, slots, key);
            if (!item.isEmpty()) items.add(item);
        }
        return items;
    }
}
