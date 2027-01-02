package com.sandrone.scorchwing;

import java.util.Set;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

/** Entry inventory and mode outlive the particular player entity and even the active campaign. */
final class PortReturn {
    static final String ENTRY = "cs2scorchwing:entry_inventory";
    static final String ORIGINAL = "cs2scorchwing:campaign_mode";
    static final String DEFERRED = "cs2scorchwing:return_after_respawn";
    private static final Set<String> LEGACY = Set.of("items", "selected", "x", "y", "z");
    private static final int FORMAT = 2;

    // Keep Rainport's existing field names for the ordinary inventory. There is
    // only one copy of each stack, including the separate locked attachment.
    static CompoundTag encode(CompoundTag snapshot) {
        if (!InventorySnapshot.complete(snapshot)) throw new IllegalStateException("无效的入场背包");
        var data = snapshot.copy();
        data.putInt("format", FORMAT);
        data.putInt("lockedCount", data.get("Locked") instanceof ListTag list ? list.size() : 0);
        data.put("items", data.get("Items"));
        data.remove("Items");
        data.putInt("selected", data.getInt("Selected"));
        data.remove("Selected");
        return data;
    }

    static boolean managesSlots(CompoundTag persistent) {
        var data = persistent.getCompound(ENTRY);
        return data.getInt("format") == FORMAT && data.contains("Unlocked", Tag.TAG_INT)
                && data.getInt("Unlocked") >= 0 && data.get("Locked") instanceof ListTag;
    }

    static void copy(CompoundTag original, CompoundTag replacement) {
        if (original == replacement) return;
        for (String key : original.getAllKeys()) {
            if (key.startsWith("cs2scorchwing:")) replacement.put(key, original.get(key).copy());
        }
    }

    @FunctionalInterface
    interface Writer {
        void write(CompoundTag snapshot, boolean legacy) throws ReflectiveOperationException;
    }

    static void restore(CompoundTag persistent, Writer writer) throws ReflectiveOperationException {
        if (!persistent.contains(ENTRY)) return;
        var data = persistent.getCompound(ENTRY).copy();
        if (!(data.get("items") instanceof ListTag items) || !data.contains("selected", Tag.TAG_INT))
            throw new IllegalStateException("无效的背包备份");
        // A damaged current record must never fall back to a vanilla-only return.
        boolean legacy = LEGACY.containsAll(data.getAllKeys());
        data.put("Items", items);
        data.remove("items");
        data.putInt("Selected", data.getInt("selected"));
        data.remove("selected");
        if (!legacy) {
            int locked = data.get("Locked") instanceof ListTag list ? list.size() : 0;
            if (!data.contains("format", Tag.TAG_INT) || data.getInt("format") != FORMAT
                    || !data.contains("lockedCount", Tag.TAG_INT) || data.getInt("lockedCount") != locked
                    || !InventorySnapshot.complete(data)
                    || persistent.contains(ORIGINAL) && (!persistent.contains(ORIGINAL, Tag.TAG_INT)
                        || persistent.getInt(ORIGINAL) != data.getInt("mode")))
                throw new IllegalStateException("雨港背包备份不完整");
        }
        writer.write(data, legacy);
        persistent.remove(ENTRY);
        persistent.remove(DEFERRED);
    }

    private PortReturn() {}
}
