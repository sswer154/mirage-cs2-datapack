package com.sandrone.cs2shop;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

/** One purchase includes two full magazines in the bag, independent of the loaded stack. */
record ChallengeReserve(ItemStack template, int capacity) {
    ChallengeReserve {
        if (template.isEmpty() || capacity <= 0 || capacity > Integer.MAX_VALUE / 2)
            throw new IllegalArgumentException("无效的挑战备弹");
    }

    int count() { return 2 * capacity; }

    // Resolve on the game thread against the current TaCZ pack. cs2shop can still load without TaCZ.
    static ChallengeReserve from(ItemStack gun) {
        var id = ResourceLocation.parse(gun.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY)
                .copyTag().getString("GunId"));
        try {
            var api = Class.forName("com.tacz.guns.api.TimelessAPI");
            var index = ((Optional<?>) api.getMethod("getCommonGunIndex", ResourceLocation.class)
                    .invoke(null, id)).orElseThrow(() -> new IllegalStateException("缺少挑战物品 " + id));
            var data = index.getClass().getMethod("getGunData").invoke(index);
            var ammo = (ResourceLocation) data.getClass().getMethod("getAmmoId").invoke(data);
            if (ammo == null || ((Optional<?>) api.getMethod("getCommonAmmoIndex", ResourceLocation.class)
                    .invoke(null, ammo)).isEmpty()) throw new IllegalStateException("缺少挑战备弹 " + ammo);
            int capacity = (int) Class.forName("com.tacz.guns.util.AttachmentDataUtils")
                    .getMethod("getAmmoCountWithAttachment", ItemStack.class,
                            Class.forName("com.tacz.guns.resource.pojo.data.gun.GunData"))
                    .invoke(null, gun, data);
            // TaCZ sets the stack limit together with the ammo ID. Setting custom data alone skips it.
            var builder = Class.forName("com.tacz.guns.api.item.builder.AmmoItemBuilder");
            var instance = builder.getMethod("create").invoke(null);
            builder.getMethod("setId", ResourceLocation.class).invoke(instance, ammo);
            return new ChallengeReserve((ItemStack) builder.getMethod("build").invoke(instance), capacity);
        } catch (ReflectiveOperationException | LinkageError e) {
            throw new IllegalStateException("TaCZ 备弹数据不可用 " + id, e);
        }
    }

    // Simulate the exchange first. A replaced slot can be used unless it holds the new item.
    // Never write a partial grant or use armor / offhand space for overflow.
    Optional<Map<Integer, ItemStack>> plan(Container inventory, List<Integer> replaced, int target) {
        int slots = Math.min(Inventory.INVENTORY_SIZE, inventory.getContainerSize());
        if (target < 0 || target >= slots) return Optional.empty();
        int limit = Math.min(template.getMaxStackSize(), inventory.getMaxStackSize());
        var result = new HashMap<Integer, ItemStack>();
        int left = count();
        for (int pass = 0; pass < 2 && left > 0; pass++) {
            for (int slot = 0; slot < slots && left > 0; slot++) {
                if (slot == target) continue;
                var current = replaced.contains(slot) ? ItemStack.EMPTY : inventory.getItem(slot);
                if (pass == 0 ? !ItemStack.isSameItemSameComponents(current, template) : !current.isEmpty()) continue;
                int move = Math.min(left, limit - current.getCount());
                if (move <= 0) continue;
                result.put(slot, template.copyWithCount(current.getCount() + move));
                left -= move;
            }
        }
        return left == 0 ? Optional.of(result) : Optional.empty();
    }
}
