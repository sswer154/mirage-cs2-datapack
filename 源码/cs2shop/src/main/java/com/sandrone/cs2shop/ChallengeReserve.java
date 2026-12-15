package com.sandrone.cs2shop;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

/** One purchase includes two full magazines in the bag, independent of the loaded stack. */
record ChallengeReserve(ResourceLocation ammo, int capacity, int ironCapacity, Boxes boxes) {
    private static final int DIAMOND_LEVEL = 2;

    ChallengeReserve {
        if (ammo == null || ammo.equals(boxes.emptyId()) || capacity <= 0 || capacity > Integer.MAX_VALUE / 2
                || ironCapacity <= 0 || ironCapacity > Integer.MAX_VALUE / (DIAMOND_LEVEL + 1))
            throw new IllegalArgumentException("无效的挑战备弹");
    }

    int count() { return 2 * capacity; }

    // Resolve on the game thread against the current TaCZ pack. cs2shop can still load without TaCZ.
    private record GunData(Class<?> api, Object data, ResourceLocation ammo) {}

    private static GunData resolve(ItemStack gun) {
        var id = ResourceLocation.parse(gun.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY)
                .copyTag().getString("GunId"));
        try {
            var api = Class.forName("com.tacz.guns.api.TimelessAPI");
            var index = ((Optional<?>) api.getMethod("getCommonGunIndex", ResourceLocation.class)
                    .invoke(null, id)).orElseThrow(() -> new IllegalStateException("缺少挑战物品 " + id));
            var data = index.getClass().getMethod("getGunData").invoke(index);
            var ammo = (ResourceLocation) data.getClass().getMethod("getAmmoId").invoke(data);
            if (ammo == null) throw new IllegalStateException("缺少挑战口径 " + id);
            return new GunData(api, data, ammo);
        } catch (ReflectiveOperationException | LinkageError e) {
            throw new IllegalStateException("TaCZ 物品数据不可用 " + id, e);
        }
    }

    static ResourceLocation caliber(ItemStack gun) {
        return resolve(gun).ammo();
    }

    static ChallengeReserve from(ItemStack gun) {
        var info = resolve(gun);
        var ammo = info.ammo();
        try {
            var ammoIndex = ((Optional<?>) info.api().getMethod("getCommonAmmoIndex", ResourceLocation.class)
                    .invoke(null, ammo)).orElseThrow(() -> new IllegalStateException("缺少挑战备弹 " + ammo));
            int capacity = (int) Class.forName("com.tacz.guns.util.AttachmentDataUtils")
                    .getMethod("getAmmoCountWithAttachment", ItemStack.class,
                            Class.forName("com.tacz.guns.resource.pojo.data.gun.GunData"))
                    .invoke(null, gun, info.data());
            var stacks = (Supplier<?>) Class.forName("com.tacz.guns.config.sync.SyncConfig")
                    .getField("AMMO_BOX_STACK_SIZE").get(null);
            int stackSize = (int) ammoIndex.getClass().getMethod("getStackSize").invoke(ammoIndex);
            int ironCapacity = Math.multiplyExact((int) stacks.get(), stackSize);
            var box = BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse("tacz:ammo_box")).orElseThrow();
            var boxApi = Class.forName("com.tacz.guns.api.item.IAmmoBox");
            var empty = (ResourceLocation) Class.forName("com.tacz.guns.api.DefaultAssets").getField("EMPTY_AMMO_ID").get(null);
            return new ChallengeReserve(ammo, capacity, ironCapacity, new Boxes(box, empty, boxApi, boxApi.cast(box)));
        } catch (ReflectiveOperationException | LinkageError e) {
            throw new IllegalStateException("TaCZ 备弹数据不可用 " + ammo, e);
        }
    }

    private record Contents(ResourceLocation id, int count, int level) {}

    // Invoke only IAmmoBox methods. No TaCZ classes are linked when the shop loads.
    record Boxes(Item item, ResourceLocation emptyId, Class<?> api, Object accessor) {
        private Object read(String name, ItemStack stack) throws ReflectiveOperationException {
            return api.getMethod(name, ItemStack.class).invoke(accessor, stack);
        }

        private boolean finite(ItemStack stack) throws ReflectiveOperationException {
            return stack.is(item) && !(boolean) read("isCreative", stack)
                    && !(boolean) read("isAllTypeCreative", stack);
        }

        private Contents inspect(ItemStack stack) throws ReflectiveOperationException {
            if (stack.getCount() != 1 || !finite(stack)) return null;
            return new Contents((ResourceLocation) read("getAmmoId", stack), (int) read("getAmmoCount", stack),
                    (int) read("getAmmoLevel", stack));
        }

        private ItemStack fill(ItemStack original, Contents next) throws ReflectiveOperationException {
            var box = original.isEmpty() ? new ItemStack(item) : original.copy();
            if (original.isEmpty())
                api.getMethod("setAmmoLevel", ItemStack.class, int.class).invoke(accessor, box, DIAMOND_LEVEL);
            api.getMethod("setAmmoId", ItemStack.class, ResourceLocation.class).invoke(accessor, box, next.id());
            api.getMethod("setAmmoCount", ItemStack.class, int.class).invoke(accessor, box, next.count());
            if (!next.equals(inspect(box))) throw new IllegalStateException("挑战弹药盒写入校验失败");
            return box;
        }
    }

    // The incoming gun never protects old reserves, even when its calibre matches.
    // Inspect the whole bag and offhand, but delivery below still respects InventoryFree.
    List<Integer> vacatedSlots(Container inventory, List<Integer> replaced, Function<ItemStack, ResourceLocation> caliber) {
        if (replaced.isEmpty()) return replaced;
        var oldCalibers = new HashSet<ResourceLocation>();
        var otherKeptCalibers = new HashSet<ResourceLocation>();
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            if (slot >= Inventory.INVENTORY_SIZE && slot != Inventory.SLOT_OFFHAND) continue;
            var id = caliber.apply(inventory.getItem(slot));
            if (id == null || boxes.emptyId().equals(id)) continue;
            if (replaced.contains(slot)) oldCalibers.add(id);
            else otherKeptCalibers.add(id);
        }
        oldCalibers.removeAll(otherKeptCalibers);
        if (oldCalibers.isEmpty()) return replaced;
        var vacated = new ArrayList<>(replaced);
        try {
            for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
                if (slot >= Inventory.INVENTORY_SIZE && slot != Inventory.SLOT_OFFHAND) continue;
                var stack = inventory.getItem(slot);
                if (boxes.finite(stack) && oldCalibers.contains(boxes.read("getAmmoId", stack))) vacated.add(slot);
            }
        } catch (ReflectiveOperationException | LinkageError ex) {
            throw new IllegalStateException("无法核对挑战旧弹药盒", ex);
        }
        return vacated;
    }

    // Stage copies only. Cleared boxes and guns are free except for the new gun's target.
    Optional<Map<Integer, ItemStack>> plan(Container inventory, List<Integer> vacated, int target, int availableSlots) {
        int slots = Math.min(availableSlots, Math.min(Inventory.INVENTORY_SIZE, inventory.getContainerSize()));
        if (target < 0 || target >= slots) return Optional.empty();
        var result = new HashMap<Integer, ItemStack>();
        int left = count();
        try {
            // Same calibre, then genuinely unbound boxes, then new diamond boxes.
            for (int pass = 0; pass < 3 && left > 0; pass++) {
                for (int slot = 0; slot < slots && left > 0; slot++) {
                    if (slot == target || result.containsKey(slot)) continue;
                    var stack = vacated.contains(slot) ? ItemStack.EMPTY : inventory.getItem(slot);
                    if (stack.isEmpty() != (pass == 2)) continue;
                    var current = stack.isEmpty() ? new Contents(ammo, 0, DIAMOND_LEVEL) : boxes.inspect(stack);
                    if (current == null || current.level() < 0 || current.level() > DIAMOND_LEVEL
                            || current.count() < 0) continue;
                    if (pass == 0 && !ammo.equals(current.id())) continue;
                    if (pass == 1 && (!boxes.emptyId().equals(current.id()) || current.count() != 0)) continue;
                    int move = Math.min(left, ironCapacity * (current.level() + 1) - current.count());
                    if (move <= 0) continue;
                    result.put(slot, boxes.fill(stack, new Contents(ammo, current.count() + move, current.level())));
                    left -= move;
                }
            }
        } catch (ReflectiveOperationException | LinkageError ex) {
            throw new IllegalStateException("TaCZ 弹药盒不可用 " + ammo, ex);
        }
        return left == 0 ? Optional.of(result) : Optional.empty();
    }
}
