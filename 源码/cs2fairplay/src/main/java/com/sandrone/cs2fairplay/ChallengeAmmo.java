package com.sandrone.cs2fairplay;

import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.IAmmo;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.api.item.builder.AmmoItemBuilder;
import com.tacz.guns.util.AttachmentDataUtils;
import java.util.LinkedHashMap;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

final class ChallengeAmmo {
    private ChallengeAmmo() {}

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

    static int refill(int portion, int held) {
        return Math.clamp(3 * portion - held, 0, portion);
    }

    static boolean give(ServerPlayer player) {
        try {
            return Delivery.stage(player.getInventory());
        } catch (RuntimeException | LinkageError ex) {
            Cs2FairPlay.LOGGER.warn("Cannot read challenge loadout for supply", ex);
            return false;
        }
    }

    // Keep optional game API references off the outer class. The same ammo can be
    // shared by both slots and can also exist as a legacy /give stack.
    private static final class Delivery {
        static boolean stage(Inventory bag) {
            var orders = new LinkedHashMap<ResourceLocation, Integer>();
            var held = new LinkedHashMap<ResourceLocation, Integer>();
            for (int slot = 0; slot < bag.getContainerSize(); slot++) {
                var stack = bag.getItem(slot);
                if (stack.isEmpty()) continue;
                var ammo = IAmmo.getIAmmoOrNull(stack);
                if (ammo != null) held.merge(ammo.getAmmoId(stack), stack.getCount(), Integer::sum);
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
                orders.merge(data.getAmmoId(), count, Math::max);
            }
            var staged = new LinkedHashMap<Integer, ItemStack>();
            for (var order : orders.entrySet()) {
                int left = refill(order.getValue(), held.getOrDefault(order.getKey(), 0));
                if (left == 0) continue;
                var stack = AmmoItemBuilder.create().setId(order.getKey()).build();
                if (stack.isEmpty()) return false;
                for (int pass = 0; pass < 2 && left > 0; pass++) {
                    for (int i = 0; i < Inventory.INVENTORY_SIZE && left > 0; i++) {
                        var current = staged.getOrDefault(i, bag.getItem(i));
                        if (pass == 0 ? !ItemStack.isSameItemSameComponents(current, stack) : !current.isEmpty()) continue;
                        int count = current.getCount();
                        int add = Math.min(left, Math.min(stack.getMaxStackSize(), bag.getMaxStackSize()) - count);
                        if (add <= 0) continue;
                        staged.put(i, stack.copyWithCount(count + add));
                        left -= add;
                    }
                }
                if (left != 0) return false;
            }
            if (staged.isEmpty()) return false;
            staged.forEach(bag::setItem);
            bag.setChanged();
            return true;
        }
    }
}
