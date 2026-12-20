package com.sandrone.cs2fairplay;

import com.tacz.guns.api.DefaultAssets;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.IAmmoBox;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.config.sync.SyncConfig;
import com.tacz.guns.init.ModItems;
import com.tacz.guns.item.AmmoBoxItem;
import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.function.ToIntFunction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

final class ChallengeAmmo {
    private ChallengeAmmo() {}
    private static final String UNLIMITED_TAG = "Cs2Unlimited";
    private static final String ORIGINAL_TAG = "Cs2FiniteBox";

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

    private static int availableSlots(Inventory bag) {
        return bag.player instanceof ServerPlayer serverPlayer ? availableSlots(serverPlayer) : Inventory.INVENTORY_SIZE;
    }

    // TaCZ consumes the first matching box, even when an all-type box exists later.
    // Temporarily convert that first finite box, preserving the entire original tag.
    // Never drop event items, use locked slots or overwrite unrelated items.
    static boolean grantUnlimited(Inventory bag) {
        try {
            return Delivery.grant(bag, availableSlots(bag));
        } catch (RuntimeException | LinkageError ex) {
            Cs2FairPlay.LOGGER.warn("Cannot grant challenge unlimited ammo box", ex);
            return false;
        }
    }

    static boolean isUnlimited(ItemStack stack) {
        var data = stack.get(DataComponents.CUSTOM_DATA);
        return data != null && data.copyTag().getBoolean(UNLIMITED_TAG);
    }

    static ItemStack temporary(ItemStack box, IAmmoBox api, boolean borrowed) {
        var copy = box.copy();
        var data = box.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY);
        api.setCreative(copy, true); // TaCZ sets AllTypeCreative and removes single-type Creative.
        if (!api.isAllTypeCreative(copy)) throw new IllegalStateException("未能创建全口径弹药盒");
        CustomData.update(DataComponents.CUSTOM_DATA, copy, tag -> {
            tag.putBoolean(UNLIMITED_TAG, true);
            if (borrowed) tag.put(ORIGINAL_TAG, data.copyTag());
        });
        return copy;
    }

    // The temporary count may be changed by TaCZ on every reload. Never copy it back.
    static ItemStack withoutEvent(ItemStack stack) {
        if (!isUnlimited(stack)) return stack;
        var data = stack.get(DataComponents.CUSTOM_DATA).copyTag();
        if (!data.contains(ORIGINAL_TAG, Tag.TAG_COMPOUND)) return ItemStack.EMPTY;
        var copy = stack.copy();
        copy.set(DataComponents.CUSTOM_DATA, CustomData.of(data.getCompound(ORIGINAL_TAG)));
        return copy;
    }

    private static void revoke(Container bag) {
        for (int i = 0; i < bag.getContainerSize(); i++) {
            var current = bag.getItem(i);
            var next = withoutEvent(current);
            if (next != current) {
                bag.setItem(i, next);
                bag.setChanged();
            }
        }
    }

    private static void revokeCursor(AbstractContainerMenu menu) {
        var carried = menu.getCarried();
        var next = withoutEvent(carried);
        if (next != carried) menu.setCarried(next);
    }

    static void revokeUnlimited(Inventory bag) {
        revoke(bag);
        if (bag.player == null) return;
        revoke(bag.player.inventoryMenu.getCraftSlots());
        revokeCursor(bag.player.containerMenu);
        if (bag.player.containerMenu != bag.player.inventoryMenu) revokeCursor(bag.player.inventoryMenu);
    }

    static int refillAtPoint(Inventory bag) {
        try {
            return Delivery.refill(bag, availableSlots(bag));
        } catch (RuntimeException | LinkageError ex) {
            Cs2FairPlay.LOGGER.warn("Cannot refill challenge ammunition at relay", ex);
            return 0;
        }
    }

    record Fill(ResourceLocation ammo, int count, int level) {}

    static final class Station {
        private final int available;
        private final LinkedHashSet<ResourceLocation> calibers = new LinkedHashSet<>();
        private final Map<Integer, Fill> boxes = new LinkedHashMap<>();

        Station(int available) {
            this.available = Math.clamp(available, 1, Inventory.INVENTORY_SIZE);
        }

        boolean accessible(int slot) {
            return (slot >= 0 && slot < available) || slot == Inventory.SLOT_OFFHAND;
        }

        void gun(ResourceLocation ammo) {
            if (ammo != null) calibers.add(ammo);
        }

        void box(int slot, ResourceLocation ammo, int count, int level, boolean creative, boolean allTypes) {
            if (!accessible(slot) || creative || allTypes || count < 0 || (ammo == null && count != 0)
                    || level < 0 || level > AmmoBoxItem.DIAMOND_LEVEL) return;
            boxes.put(slot, new Fill(ammo, count, level));
        }

        Map<Integer, Fill> plan(ToIntFunction<ResourceLocation> baseCapacity) {
            var missing = new LinkedHashSet<>(calibers);
            for (var box : boxes.values()) missing.remove(box.ammo);
            var result = new LinkedHashMap<Integer, Fill>();
            for (var entry : boxes.entrySet()) {
                var box = entry.getValue();
                // TaCZ clears AmmoId when the last round is loaded. Only rebind depleted
                // boxes for guns without a matching reserve. Never mint a free new box.
                var ammo = box.ammo;
                if (ammo == null) {
                    if (missing.isEmpty()) continue;
                    ammo = missing.removeFirst();
                }
                long capacity = (long) baseCapacity.applyAsInt(ammo) * (box.level + 1);
                if (capacity > box.count && capacity <= Integer.MAX_VALUE)
                    result.put(entry.getKey(), new Fill(ammo, (int) capacity, box.level));
            }
            return result;
        }
    }

    // Keep the optional registry lookups off the class-loading path for other modes.
    private static final class Delivery {
        static boolean grant(Inventory bag, int available) {
            int target = -1;
            for (int i = 0; i < available; i++) {
                var stack = bag.getItem(i);
                if (stack.isEmpty() && target < 0) target = i;
                if (!(stack.getItem() instanceof IAmmoBox box) || stack.getCount() != 1) continue;
                if (box.isAllTypeCreative(stack)) return true;
                if (target < 0 && !box.isCreative(stack)) target = i;
            }
            if (target < 0) return false;
            var old = bag.getItem(target);
            var source = old.isEmpty() ? new ItemStack(ModItems.AMMO_BOX.get()) : old;
            if (!(source.getItem() instanceof IAmmoBox box)) return false;
            bag.setItem(target, temporary(source, box, !old.isEmpty()));
            bag.setChanged();
            return true;
        }

        static int baseCapacity(ResourceLocation ammo) {
            var index = TimelessAPI.getCommonAmmoIndex(ammo).orElse(null);
            return index == null ? 0 : Math.multiplyExact(SyncConfig.AMMO_BOX_STACK_SIZE.get(), index.getStackSize());
        }

        static int refill(Inventory bag, int available) {
            var station = new Station(available);
            for (int slot = 0; slot < bag.getContainerSize(); slot++) {
                if (!station.accessible(slot)) continue;
                var stack = withoutEvent(bag.getItem(slot));
                if (stack.isEmpty() || stack.getCount() != 1) continue;
                if (stack.getItem() instanceof IAmmoBox box) {
                    var id = box.getAmmoId(stack);
                    station.box(slot, DefaultAssets.EMPTY_AMMO_ID.equals(id) ? null : id,
                            box.getAmmoCount(stack), box.getAmmoLevel(stack),
                            box.isCreative(stack), box.isAllTypeCreative(stack));
                } else if (stack.getItem() instanceof IGun gun) {
                    TimelessAPI.getCommonGunIndex(gun.getGunId(stack)).ifPresent(index -> {
                        var id = index.getGunData().getAmmoId();
                        if (!DefaultAssets.EMPTY_AMMO_ID.equals(id)) station.gun(id);
                    });
                }
            }
            var staged = new LinkedHashMap<Integer, ItemStack>();
            for (var entry : station.plan(Delivery::baseCapacity).entrySet()) {
                var old = bag.getItem(entry.getKey());
                var copy = withoutEvent(old).copy();
                var fill = entry.getValue();
                if (!(copy.getItem() instanceof IAmmoBox box)) return 0;
                box.setAmmoId(copy, fill.ammo);
                box.setAmmoCount(copy, fill.count);
                if (box.getAmmoCount(copy) != fill.count || box.getAmmoLevel(copy) != fill.level
                        || !fill.ammo.equals(box.getAmmoId(copy))) return 0;
                staged.put(entry.getKey(), isUnlimited(old) ? temporary(copy, box, true) : copy);
            }
            staged.forEach(bag::setItem);
            if (!staged.isEmpty()) bag.setChanged();
            return staged.size();
        }
    }
}
