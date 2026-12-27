package com.sandrone.cs2shop;

import java.util.List;
import java.util.Set;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;

final class ChallengeReserveRegression {
    private static final ResourceLocation EMPTY = ResourceLocation.parse("tacz:empty");
    private static final ResourceLocation A = ResourceLocation.parse("test:a");
    private static final ResourceLocation B = ResourceLocation.parse("test:b");
    private static final ResourceLocation C = ResourceLocation.parse("test:c");
    private static final BoxApi API = new BoxApi();
    private static final ChallengeReserve.Boxes BOXES = new ChallengeReserve.Boxes(Items.PAPER, EMPTY, BoxApi.class, API);

    private static void check(boolean pass, String label) {
        if (!pass) throw new AssertionError(label);
    }

    private static CompoundTag tag(ItemStack stack) {
        return stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
    }

    // Exercise the production reflection and copy path without installing TaCZ in cs2shop.
    public static final class BoxApi {
        public ResourceLocation getAmmoId(ItemStack stack) {
            String id = tag(stack).getString("AmmoId");
            return id.isEmpty() ? EMPTY : ResourceLocation.parse(id);
        }
        public int getAmmoLevel(ItemStack stack) { return tag(stack).getInt("Level"); }
        public int getAmmoCount(ItemStack stack) { return tag(stack).getInt("AmmoCount"); }
        public boolean isCreative(ItemStack stack) { return tag(stack).getBoolean("Creative"); }
        public boolean isAllTypeCreative(ItemStack stack) { return tag(stack).getBoolean("AllTypeCreative"); }
        public ItemStack setAmmoLevel(ItemStack stack, int level) {
            CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.putInt("Level", level));
            return stack;
        }
        public void setAmmoId(ItemStack stack, ResourceLocation id) {
            CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.putString("AmmoId", id.toString()));
        }
        public void setAmmoCount(ItemStack stack, int count) {
            CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.putInt("AmmoCount", count));
        }
    }

    private static ItemStack box(ResourceLocation id, int count, int level) {
        var stack = new ItemStack(Items.PAPER);
        API.setAmmoLevel(stack, level);
        API.setAmmoId(stack, id);
        API.setAmmoCount(stack, count);
        return stack;
    }

    private static void finite(ItemStack stack, ResourceLocation id, int count, int level) {
        check(stack.is(Items.PAPER) && stack.getCount() == 1 && API.getAmmoId(stack).equals(id)
                && API.getAmmoCount(stack) == count && API.getAmmoLevel(stack) == level
                && !tag(stack).contains("Creative") && !tag(stack).contains("AllTypeCreative"), "finite box " + id);
    }

    private static ResourceLocation caliber(ItemStack stack) {
        if (stack.is(Items.STICK)) return B;
        if (stack.is(Items.BLAZE_ROD)) return C;
        return null;
    }

    private static void replacement(ItemStack diamond) {
        var bag = new SimpleContainer(41);
        for (int i = 0; i < 9; i++) bag.setItem(i, new ItemStack(Items.STONE));
        bag.setItem(0, new ItemStack(Items.BLAZE_ROD)); // retained C
        bag.setItem(1, box(C, 14, 2));
        bag.setItem(2, box(B, 1, 2));
        bag.setItem(3, box(B, 1, 2));
        CustomData.update(DataComponents.CUSTOM_DATA, bag.getItem(2), tag -> tag.putBoolean("Creative", true));
        CustomData.update(DataComponents.CUSTOM_DATA, bag.getItem(3), tag -> tag.putBoolean("AllTypeCreative", true));
        bag.setItem(4, new ItemStack(Items.STICK)); // replaced B
        bag.setItem(7, box(B, 17, 1));
        bag.setItem(8, diamond);
        bag.setItem(11, box(B, 0, 2)); // empty but still bound
        bag.setItem(39, box(B, 8, 2)); // armor is never touched
        bag.setItem(40, box(B, 31, 2));
        var gift = new ChallengeReserve(A, 16, 20, BOXES);
        check(gift.vacatedSlots(bag, List.of(), ChallengeReserveRegression::caliber).isEmpty(), "first purchase");
        var cleared = gift.vacatedSlots(bag, List.of(4), ChallengeReserveRegression::caliber);
        check(cleared.equals(List.of(4, 7, 11, 40)), "all obsolete boxes, excluding creative and armor");
        check(gift.plan(bag, List.of(4), 4, 9).isEmpty(), "full hotbar");
        check(new ChallengeReserve(A, 40, 20, BOXES).plan(bag, cleared, 4, 9).isEmpty(),
                "offhand and locked slots do not add writable capacity");
        var plan = gift.plan(bag, cleared, 4, 9).orElseThrow();
        check(plan.keySet().equals(Set.of(7)), "recycle the only writable obsolete box");
        finite(plan.get(7), A, 32, 2);
        var same = new ChallengeReserve(B, 16, 20, BOXES);
        var reset = same.vacatedSlots(bag, List.of(4), ChallengeReserveRegression::caliber);
        check(reset.equals(cleared), "incoming calibre does not preserve old stock");
        finite(same.plan(bag, reset, 4, 9).orElseThrow().get(7), B, 32, 2);
        finite(bag.getItem(7), B, 17, 1);
        finite(bag.getItem(11), B, 0, 2);
        finite(bag.getItem(40), B, 31, 2);

        var both = gift.vacatedSlots(bag, List.of(0, 4), ChallengeReserveRegression::caliber);
        check(both.equals(List.of(0, 4, 1, 7, 11, 40)), "multiple replaced calibres");
        bag.setItem(0, new ItemStack(Items.STICK));
        for (int target : List.of(0, 4)) {
            var shared = gift.vacatedSlots(bag, List.of(target), ChallengeReserveRegression::caliber);
            check(shared.equals(List.of(target)) && gift.plan(bag, shared, target, 9).isEmpty(),
                    "retained gun protects every shared box in either direction");
        }
        bag.setItem(0, new ItemStack(Items.BLAZE_ROD));
        ChallengeTradeRegression.verifyDelivery(bag, cleared, 4, plan);
        finite(bag.getItem(7), A, 32, 2);
        finite(bag.getItem(1), C, 14, 2);
        finite(bag.getItem(39), B, 8, 2);
        check(bag.getItem(11).isEmpty() && bag.getItem(40).isEmpty() && API.isCreative(bag.getItem(2))
                && API.isAllTypeCreative(bag.getItem(3)) && bag.getItem(8) == diamond, "clear only obsolete boxes");
    }

    static void verify(ItemStack diamond) {
        replacement(diamond);
        var gift = new ChallengeReserve(A, 16, 20, BOXES);
        check(gift.count() == 32, "two full magazines");
        check(GunPurchase.availableSlots(null) == 36, "no InventoryFree");
        var bag = new SimpleContainer(41);
        for (int i = 0; i < 36; i++) bag.setItem(i, new ItemStack(Items.STONE));
        bag.setItem(8, diamond);
        check(GunPurchase.slotOf(diamond) == null && GunPurchase.targetSlot(bag, List.of(), 9) == -1,
                "shop diamond is neither a trade-in nor a free slot");
        check(gift.plan(bag, List.of(4), 4, 9).isEmpty(), "reserve cannot replace the shop diamond");
        bag.setItem(7, ItemStack.EMPTY);
        check(GunPurchase.targetSlot(bag, List.of(), 9) == 7
                && gift.plan(bag, List.of(4), 4, 9).orElseThrow().keySet().equals(Set.of(7))
                && bag.getItem(8) == diamond, "only the last real free slot is used");
        bag.setItem(7, new ItemStack(Items.STONE));
        check(GunPurchase.targetSlot(bag, List.of(40), 36) == -1, "no offhand target");
        check(gift.plan(bag, List.of(0, 40), 0, 36).isEmpty(), "no offhand reserve");
        bag.setItem(9, box(A, 1, 2));
        bag.setItem(10, ItemStack.EMPTY);
        bag.setItem(40, box(A, 1, 2));
        check(GunPurchase.targetSlot(bag, List.of(), 36) == 10, "ordinary free slot");
        check(GunPurchase.targetSlot(bag, List.of(9, 40), 9) == -1, "full hotbar excludes locked slots");
        check(GunPurchase.targetSlot(bag, List.of(4), 9) == 4, "full hotbar trade-in target");
        check(gift.plan(bag, List.of(4, 9), 4, 9).isEmpty(), "no space for reserve");
        check(gift.plan(bag, List.of(), 9, 9).isEmpty() && gift.plan(bag, List.of(), -1, 9).isEmpty(),
                "no valid target");

        bag.setItem(0, box(EMPTY, 0, 0));
        bag.setItem(1, box(B, 0, 2)); // Still bound to another calibre.
        bag.setItem(2, box(A, 0, 2));
        bag.setItem(3, box(EMPTY, 0, 2));
        CustomData.update(DataComponents.CUSTOM_DATA, bag.getItem(2), tag -> tag.putBoolean("Creative", true));
        CustomData.update(DataComponents.CUSTOM_DATA, bag.getItem(3), tag -> tag.putBoolean("AllTypeCreative", true));
        bag.setItem(8, box(A, 5, 1));
        var merged = gift.plan(bag, List.of(4), 4, 9).orElseThrow();
        check(merged.keySet().equals(Set.of(8)), "same calibre before earlier empty box, no new slots");
        finite(merged.get(8), A, 37, 1);
        finite(bag.getItem(8), A, 5, 1);

        API.setAmmoCount(bag.getItem(8), 35);
        check(gift.plan(bag, List.of(4), 4, 9).isEmpty(), "five plus twenty cannot hold thirty-two");
        finite(bag.getItem(0), EMPTY, 0, 0);
        finite(bag.getItem(1), B, 0, 2);
        finite(bag.getItem(8), A, 35, 1);
        finite(bag.getItem(9), A, 1, 2);
        finite(bag.getItem(40), A, 1, 2);
        check(bag.getItem(4).is(Items.STONE) && API.isCreative(bag.getItem(2))
                && API.isAllTypeCreative(bag.getItem(3)), "failed trade leaves originals untouched");
        var split = gift.plan(bag, List.of(4, 6), 4, 9).orElseThrow();
        check(split.keySet().equals(Set.of(8, 0, 6)), "reuse second vacated slot, never gun target");
        finite(split.get(8), A, 40, 1);
        finite(split.get(0), A, 20, 0);
        finite(split.get(6), A, 7, 2);

        var hotbar = new SimpleContainer(41);
        for (var id : List.of(A, B)) {
            int target = GunPurchase.targetSlot(hotbar, List.of(), 9);
            var reserve = new ChallengeReserve(id, 16, 20, BOXES).plan(hotbar, List.of(), target, 9).orElseThrow();
            check(target == (id.equals(A) ? 0 : 2) && reserve.keySet().equals(Set.of(target + 1)), "two pairs");
            hotbar.setItem(target, new ItemStack(Items.STICK));
            reserve.forEach(hotbar::setItem);
            finite(hotbar.getItem(target + 1), id, 32, 2);
        }
        for (int i = 4; i < 41; i++) check(hotbar.getItem(i).isEmpty(), "unexpected write " + i);
        var large = new ChallengeReserve(A, 40, 20, BOXES);
        var fresh = new SimpleContainer(41);
        check(large.plan(fresh, List.of(), 0, 2).isEmpty() && fresh.isEmpty(), "no partial overflow");
        var overflow = large.plan(fresh, List.of(), 0, 3).orElseThrow();
        finite(overflow.get(1), A, 60, 2);
        finite(overflow.get(2), A, 20, 2);
        for (int invalid : new int[]{0, -1, Integer.MAX_VALUE}) {
            try {
                new ChallengeReserve(A, invalid, 20, BOXES);
                throw new AssertionError("invalid capacity " + invalid);
            } catch (IllegalArgumentException expected) {
                // Empty or overflowing grants cannot result in a purchase.
            }
        }
        System.out.println("Challenge shop finite box regression passed (replacement, shared stock, zero box credit, rollback, nine slots)");
    }
}
