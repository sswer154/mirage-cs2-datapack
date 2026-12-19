package com.sandrone.cs2fairplay;

import com.tacz.guns.api.DefaultAssets;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.IAmmo;
import com.tacz.guns.api.item.IAmmoBox;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.config.sync.SyncConfig;
import com.tacz.guns.init.ModItems;
import com.tacz.guns.item.AmmoBoxItem;
import com.tacz.guns.util.AttachmentDataUtils;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToIntFunction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

final class ChallengeAmmo {
    private ChallengeAmmo() {}
    private static final String UNLIMITED_TAG = "Cs2Unlimited";

    /** True only for the temporary all-type creative boxes handed out by 无限火力. */
    static boolean isUnlimited(ItemStack stack) {
        if (!(stack.getItem() instanceof IAmmoBox box) || !box.isAllTypeCreative(stack)) return false;
        CompoundTag tag = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        return tag.getBoolean(UNLIMITED_TAG);
    }

    /** Places one marked all-type creative box in an empty main inventory slot, or drops it at the owner's feet. */
    static boolean grantUnlimited(Inventory bag) {
        try {
            for (int slot = 0; slot < 36; slot++) {
                if (!bag.getItem(slot).isEmpty()) continue;
                ItemStack stack = new ItemStack(ModItems.AMMO_BOX.get());
                if (!(stack.getItem() instanceof IAmmoBox)) return false;
                CompoundTag tag = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
                tag.putBoolean("Creative", true);
                tag.putBoolean("AllTypeCreative", true);
                tag.putBoolean(UNLIMITED_TAG, true);
                stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
                bag.setItem(slot, stack);
                bag.setChanged();
                return true;
            }
            ItemStack stack = new ItemStack(ModItems.AMMO_BOX.get());
            if (!(stack.getItem() instanceof IAmmoBox)) return false;
            CompoundTag tag = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
            tag.putBoolean("Creative", true);
            tag.putBoolean("AllTypeCreative", true);
            tag.putBoolean(UNLIMITED_TAG, true);
            stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
            if (bag.player == null) return false;
            if (!bag.player.addItem(stack)) bag.player.drop(stack, false);
            bag.setChanged();
            return true;
        } catch (RuntimeException | LinkageError ex) {
            Cs2FairPlay.LOGGER.warn("Cannot grant challenge unlimited ammo box", ex);
            return false;
        }
    }

    /** Removes only boxes carrying our marker; player-owned creative boxes are left untouched. */
    static void revokeUnlimited(Inventory bag) {
        for (int slot = 0; slot < bag.getContainerSize(); slot++) {
            ItemStack stack = bag.getItem(slot);
            if (!isUnlimited(stack)) continue;
            stack.shrink(1);
            if (stack.isEmpty()) bag.setItem(slot, ItemStack.EMPTY);
        }
        bag.setChanged();
    }

    /** Station resupply: tops up every non-creative, single-type box to its own level capacity. */
    static int refillAtPoint(Inventory bag) {
        int changed = 0;
        for (int slot = 0; slot < bag.getContainerSize(); slot++) {
            ItemStack stack = bag.getItem(slot);
            if (!(stack.getItem() instanceof IAmmoBox box) || stack.getCount() != 1) continue;
            if (box.isCreative(stack) || box.isAllTypeCreative(stack)) continue;
            ResourceLocation id = box.getAmmoId(stack);
            if (id == null || DefaultAssets.EMPTY_AMMO_ID.equals(id)) continue;
            int level = box.getAmmoLevel(stack);
            if (level < 0 || level > AmmoBoxItem.DIAMOND_LEVEL) continue;
            int base;
            try {
                base = Delivery.baseCapacity(id);
            } catch (RuntimeException | LinkageError ex) {
                Cs2FairPlay.LOGGER.warn("Cannot read ammo capacity for challenge resupply", ex);
                continue;
            }
            if (base <= 0) continue;
            long capacity = (long) base * (level + 1);
            int cap = (int) Math.min(Integer.MAX_VALUE, capacity);
            int count = box.getAmmoCount(stack);
            if (count >= 0 && count < cap) {
                box.setAmmoCount(stack, cap);
                if (box.getAmmoCount(stack) == cap) changed++;
            }
        }
        if (changed > 0) bag.setChanged();
        return changed;
    }

    static int portion(String type, int capacity) {
        if (capacity <= 0 || capacity > 10000) return 0;
        int floor = switch (type) {
            case "smg", "mg" -> 150;
            case "shotgun" -> 32;
            case "pistol" -> 60;
            default -> 90;
        };
        return Math.max(floor, capacity * 2);
    }

    static int refill(int portion, long held) {
        return Math.clamp(3L * portion - held, 0, portion);
    }

    static boolean give(ServerPlayer player) {
        try {
            return Delivery.stage(player.getInventory(), availableSlots(player));
        } catch (RuntimeException | LinkageError ex) {
            Cs2FairPlay.LOGGER.warn("Cannot read challenge loadout for supply", ex);
            return false;
        }
    }

    private static final Method AVAILABLE_SLOTS = findAvailableSlots();

    private static Method findAvailableSlots() {
        try {
            return Class.forName("kirderf1.inventoryfree.PlayerData", false, ChallengeAmmo.class.getClassLoader())
                    .getMethod("getAvailableSlots", ServerPlayer.class);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            return null;
        }
    }

    static int availableSlots(ServerPlayer player) {
        try {
            if (AVAILABLE_SLOTS != null && player != null && !player.isFakePlayer())
                return Math.clamp((int) AVAILABLE_SLOTS.invoke(null, player), 1, Inventory.INVENTORY_SIZE);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            // Optional InventoryFree integration. Never cache a player's current unlock count.
        }
        return Inventory.INVENTORY_SIZE;
    }

    record Fill(ResourceLocation ammo, int count, int level) {}

    // One snapshot per order. Locked slots and the offhand count towards the cap
    // but never receive any part of a delivery.
    static final class Supply {
        private record Slot(int index, int count, int level) {}
        private final int availableSlots;
        private final Map<ResourceLocation, Integer> orders = new LinkedHashMap<>();
        private final Map<ResourceLocation, Long> held = new HashMap<>();
        private final Map<ResourceLocation, List<Slot>> matching = new HashMap<>();
        private final List<Slot> unbound = new ArrayList<>();
        private final List<Slot> free = new ArrayList<>();
        private boolean unlimited;

        Supply(int availableSlots) {
            this.availableSlots = Math.clamp(availableSlots, 1, Inventory.INVENTORY_SIZE);
        }

        void order(ResourceLocation ammo, int count) {
            orders.merge(ammo, count, Math::max);
        }

        void count(ResourceLocation ammo, int count) {
            if (count > 0) held.merge(ammo, (long) count, Long::sum);
        }

        void empty(int slot) {
            if (slot < availableSlots) free.add(new Slot(slot, 0, AmmoBoxItem.DIAMOND_LEVEL));
        }

        void box(int slot, ResourceLocation ammo, int count, int level, boolean creative, boolean allTypes) {
            if (allTypes) {
                unlimited = true;
                return;
            }
            if (ammo != null) count(ammo, creative ? Integer.MAX_VALUE : count);
            if (slot >= availableSlots || creative || count < 0 || level < 0 || level > AmmoBoxItem.DIAMOND_LEVEL) return;
            var target = new Slot(slot, count, level);
            if (ammo != null) matching.computeIfAbsent(ammo, ignored -> new ArrayList<>()).add(target);
            else if (count == 0) unbound.add(target);
        }

        Map<Integer, Fill> plan(ToIntFunction<ResourceLocation> baseCapacity) {
            if (unlimited) return Map.of();
            var fills = new LinkedHashMap<Integer, Fill>();
            for (var order : orders.entrySet()) {
                var ammo = order.getKey();
                int left = refill(order.getValue(), held.getOrDefault(ammo, 0L));
                if (left == 0) continue;
                int base = baseCapacity.applyAsInt(ammo);
                if (base <= 0) return Map.of();
                for (var group : List.of(matching.getOrDefault(ammo, List.of()), unbound, free)) {
                    for (var slot : group) {
                        if (left == 0) break;
                        if (fills.containsKey(slot.index)) continue;
                        int room = Math.multiplyExact(base, slot.level + 1) - slot.count;
                        if (room <= 0) continue;
                        int add = Math.min(room, left);
                        fills.put(slot.index, new Fill(ammo, slot.count + add, slot.level));
                        left -= add;
                    }
                }
                if (left != 0) return Map.of();
            }
            return fills;
        }
    }

    // Isolate runtime TaCZ references so other modes can load without it.
    private static final class Delivery {
        static int baseCapacity(ResourceLocation ammo) {
            var index = TimelessAPI.getCommonAmmoIndex(ammo).orElse(null);
            return index == null ? 0 : Math.multiplyExact(SyncConfig.AMMO_BOX_STACK_SIZE.get(), index.getStackSize());
        }

        static boolean stage(Inventory bag, int availableSlots) {
            var supply = new Supply(availableSlots);
            for (int slot = 0; slot < bag.getContainerSize(); slot++) {
                var stack = bag.getItem(slot);
                if (stack.isEmpty()) {
                    supply.empty(slot);
                    continue;
                }
                if (stack.getItem() instanceof IAmmoBox box) {
                    var id = box.getAmmoId(stack);
                    supply.box(slot, DefaultAssets.EMPTY_AMMO_ID.equals(id) ? null : id,
                            box.getAmmoCount(stack), box.getAmmoLevel(stack),
                            box.isCreative(stack), box.isAllTypeCreative(stack));
                    continue;
                }
                var ammo = IAmmo.getIAmmoOrNull(stack);
                if (ammo != null) supply.count(ammo.getAmmoId(stack), stack.getCount());
                if (slot >= supply.availableSlots) continue;
                var gun = IGun.getIGunOrNull(stack);
                if (gun == null) continue;
                var id = gun.getGunId(stack);
                var index = TimelessAPI.getCommonGunIndex(id).orElse(null);
                if (index == null) return false;
                var data = index.getGunData();
                int capacity = AttachmentDataUtils.getAmmoCountWithAttachment(stack, data);
                // TaCZ indexes the shop's 95 squad variant as a rifle.
                String type = id.toString().equals("tacz:qbz_95") ? "mg" : index.getType();
                int count = portion(type, capacity);
                if (count == 0 || data.getAmmoId() == null) return false;
                supply.order(data.getAmmoId(), count);
            }
            var plan = supply.plan(Delivery::baseCapacity);
            if (plan.isEmpty()) return false;
            var before = new LinkedHashMap<Integer, ItemStack>();
            var staged = new LinkedHashMap<Integer, ItemStack>();
            for (var entry : plan.entrySet()) {
                int slot = entry.getKey();
                var fill = entry.getValue();
                var old = bag.getItem(slot);
                var copy = old.isEmpty() ? new ItemStack(ModItems.AMMO_BOX.get()) : old.copy();
                if (!(copy.getItem() instanceof IAmmoBox box) || copy.getCount() != 1
                        || box.isCreative(copy) || box.isAllTypeCreative(copy)) return false;
                if (old.isEmpty()) box.setAmmoLevel(copy, fill.level);
                box.setAmmoId(copy, fill.ammo);
                box.setAmmoCount(copy, fill.count);
                if (box.getAmmoCount(copy) != fill.count || box.getAmmoLevel(copy) != fill.level
                        || !fill.ammo.equals(box.getAmmoId(copy))) return false;
                before.put(slot, old);
                staged.put(slot, copy);
            }
            try {
                staged.forEach(bag::setItem);
                bag.setChanged();
                return true;
            } catch (RuntimeException | LinkageError ex) {
                before.forEach(bag::setItem);
                bag.setChanged();
                throw ex;
            }
        }
    }
}
