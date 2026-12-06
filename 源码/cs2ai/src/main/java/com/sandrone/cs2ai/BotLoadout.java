package com.sandrone.cs2ai;

import com.sandrone.cs2grenade.GrenadeLoader;
import com.sandrone.cs2grenade.GrenadeManager;
import com.sandrone.cs2grenade.SurgeryKit;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;

final class BotLoadout {
    static final String PRIMARY = "primary";
    static final String SECONDARY = "secondary";
    static final List<String> UTILITIES = List.of("utility1", "utility2", "utility3", "utility4", "utility5", "utility6");

    private BotLoadout() {}

    static CompoundTag slots(CompoundTag stored) {
        if (!stored.contains("id")) return stored.copy();
        var slots = new CompoundTag();
        slots.put(PRIMARY, stored.copy());
        return slots;
    }

    static boolean validSlot(String key) {
        return PRIMARY.equals(key) || SECONDARY.equals(key) || UTILITIES.contains(key);
    }

    static ItemStack read(HolderLookup.Provider registry, CompoundTag slots, String key) {
        if (!slots.contains(key)) return ItemStack.EMPTY;
        return ItemStack.parse(registry, slots.getCompound(key)).orElse(ItemStack.EMPTY);
    }

    static boolean validUtility(MinecraftServer server, ItemStack stack) {
        if (stack.isEmpty()) return false;
        if (SurgeryKit.profileOf(stack) != null) return SurgeryKit.remainingUses(stack) > 0;
        var id = GrenadeManager.utilityGrenadeId(stack);
        if (id == null) return false;
        GrenadeLoader.ensureLoaded(server);
        return GrenadeLoader.get(id) != null;
    }

    static List<ItemStack> utilities(MinecraftServer server, CompoundTag slots) {
        var utilities = new ArrayList<ItemStack>();
        for (String key : UTILITIES) {
            var item = read(server.registryAccess(), slots, key);
            if (validUtility(server, item)) utilities.add(item);
        }
        return utilities;
    }
}
