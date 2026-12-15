package com.sandrone.cs2ai;

import com.tacz.guns.api.DefaultAssets;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.IAmmo;
import com.tacz.guns.api.item.IAmmoBox;
import com.tacz.guns.config.sync.SyncConfig;
import com.tacz.guns.init.ModItems;
import com.tacz.guns.item.AmmoBoxItem;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.function.BiConsumer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

/** Reserve ammunition is measured in rounds of each caliber, independent of magazine size. */
final class RaidKitAmmo {
    private RaidKitAmmo() {}

    enum Refill {
        ADDED("同口径备弹已补至五组，本局已使用补给柜"),
        FULL("备弹已达五组，未消耗本局补给次数"),
        NO_EQUIPMENT("未找到可补给的配装，未消耗本局补给次数"),
        NO_SPACE("请腾出背包空位或准备可用的弹药盒，未消耗本局补给次数"),
        FAILED("备弹补给失败，未消耗本局补给次数");

        private final String message;
        Refill(String message) { this.message = message; }
        String message() { return message; }
        boolean supplied() { return this == ADDED; }
    }

    static int maxGroups() {
        return Math.multiplyExact(AmmoBoxItem.DIAMOND_LEVEL + 1, SyncConfig.AMMO_BOX_STACK_SIZE.get());
    }

    private static int stackSize(ResourceLocation ammo) {
        return TimelessAPI.getCommonAmmoIndex(ammo).orElseThrow().getStackSize();
    }

    static ItemStack box(ResourceLocation ammo, int groups) {
        if (ammo == null || groups < 1 || groups > maxGroups()) throw new IllegalArgumentException("无效备弹");
        return create(ammo, Math.multiplyExact(groups, stackSize(ammo)));
    }

    private static ItemStack create(ResourceLocation ammo, int rounds) {
        var stack = new ItemStack(ModItems.AMMO_BOX.get());
        var box = (IAmmoBox) stack.getItem();
        // TaCZ 1.1.8: setCreative(false) selects single-caliber infinite ammunition.
        // A fresh finite box has neither creative flag.
        box.setAmmoLevel(stack, AmmoBoxItem.DIAMOND_LEVEL);
        box.setAmmoId(stack, ammo);
        box.setAmmoCount(stack, rounds);
        if (box.isCreative(stack) || box.isAllTypeCreative(stack)
                || box.getAmmoLevel(stack) != AmmoBoxItem.DIAMOND_LEVEL
                || !ammo.equals(box.getAmmoId(stack)) || box.getAmmoCount(stack) != rounds) {
            throw new IllegalStateException("TaCZ 未能创建指定口径和弹量的有限钻石弹药盒");
        }
        return stack;
    }

    static int deficit(int groupSize, long held) {
        return (int) Math.max(0L, Math.multiplyExact(5, groupSize) - held);
    }

    static int space(int level, int groupsPerLevel, int stackSize, int count) {
        if (level < 0 || level > AmmoBoxItem.DIAMOND_LEVEL || count < 0
                || groupsPerLevel <= 0 || stackSize <= 0) return 0;
        long groups = Math.min(Integer.MAX_VALUE, (level + 1L) * groupsPerLevel);
        long capacity = Math.min(Integer.MAX_VALUE, groups * stackSize);
        return (int) Math.max(0L, capacity - count);
    }

    static long reserve(long held, int count, boolean creative) {
        return creative ? Integer.MAX_VALUE : Math.min(Integer.MAX_VALUE, held + Math.max(0, count));
    }

    static Refill refill(ServerPlayer player, int limit) {
        var inv = player.getInventory();
        var ordered = new LinkedHashSet<ResourceLocation>();
        var held = new LinkedHashMap<ResourceLocation, Long>();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            var stack = inv.getItem(i);
            if (stack.isEmpty()) continue;
            if (stack.getItem() instanceof IAmmoBox box) {
                if (box.isAllTypeCreative(stack)) return Refill.FULL;
                var id = box.getAmmoId(stack);
                held.put(id, reserve(held.getOrDefault(id, 0L), box.getAmmoCount(stack), box.isCreative(stack)));
            } else if (stack.getItem() instanceof IAmmo loose) {
                var id = loose.getAmmoId(stack);
                held.put(id, reserve(held.getOrDefault(id, 0L), stack.getCount(), false));
            } else if (i < limit || i == Inventory.SLOT_OFFHAND) {
                var data = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY);
                if (!data.contains("cs2_primary_gun") && !data.contains("cs2_secondary_gun")) continue;
                var id = RaidKit.ammo(stack);
                if (id != null) ordered.add(id);
            }
        }
        if (ordered.isEmpty()) return Refill.NO_EQUIPMENT;

        // Stage both calibers before committing, so a full pack cannot yield a free partial refill on retry.
        Map<Integer, ItemStack> writes = new LinkedHashMap<>();
        int groupsPerLevel = SyncConfig.AMMO_BOX_STACK_SIZE.get();
        for (var ammo : ordered) {
            int size = stackSize(ammo);
            int left = deficit(size, held.getOrDefault(ammo, 0L));
            // Prefer the player's own box, then unbound empty boxes, then unoccupied unlocked slots.
            for (int pass = 0; pass < 3 && left > 0; pass++) {
                for (int i = 0; i < limit && left > 0; i++) {
                    if (writes.containsKey(i)) continue;
                    var source = inv.getItem(i);
                    if (pass == 2) {
                        if (!source.isEmpty()) continue;
                        int n = Math.min(left, space(AmmoBoxItem.DIAMOND_LEVEL, groupsPerLevel, size, 0));
                        if (n == 0) return Refill.NO_SPACE;
                        writes.put(i, create(ammo, n));
                        left -= n;
                        continue;
                    }
                    if (!(source.getItem() instanceof IAmmoBox box) || box.isCreative(source)
                            || box.isAllTypeCreative(source)) continue;
                    var id = box.getAmmoId(source);
                    int count = box.getAmmoCount(source);
                    if (pass == 0 ? !ammo.equals(id) : count != 0 || !DefaultAssets.EMPTY_AMMO_ID.equals(id)) continue;
                    int level = box.getAmmoLevel(source);
                    int n = Math.min(left, space(level, groupsPerLevel, size, count));
                    if (n <= 0) continue;
                    var copy = source.copy();
                    box.setAmmoId(copy, ammo);
                    box.setAmmoCount(copy, count + n);
                    if (box.isCreative(copy) || box.isAllTypeCreative(copy) || box.getAmmoLevel(copy) != level
                            || !ammo.equals(box.getAmmoId(copy)) || box.getAmmoCount(copy) != count + n) return Refill.FAILED;
                    writes.put(i, copy);
                    left -= n;
                }
            }
            if (left > 0) return Refill.NO_SPACE;
        }
        var result = commit(writes, (slot, updated) -> {
            var current = inv.getItem(slot);
            if (current.isEmpty()) inv.setItem(slot, updated);
            else current.set(DataComponents.CUSTOM_DATA, updated.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY));
        });
        if (result.supplied()) {
            inv.setChanged();
            player.containerMenu.broadcastChanges();
        }
        return result;
    }

    static Refill commit(Map<Integer, ItemStack> writes, BiConsumer<Integer, ItemStack> put) {
        if (writes.isEmpty()) return Refill.FULL;
        writes.forEach(put);
        return Refill.ADDED;
    }
}
