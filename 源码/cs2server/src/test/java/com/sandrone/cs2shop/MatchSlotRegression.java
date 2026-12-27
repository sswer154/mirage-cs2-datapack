package com.sandrone.cs2shop;

import java.util.List;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

final class MatchSlotRegression {
    private static void check(boolean pass, String label) {
        if (!pass) throw new AssertionError(label);
    }

    static void verify() {
        var bag = new SimpleContainer(41);
        var empty = List.<Integer>of();
        check(MatchSlot.PRIMARY.destination(bag, empty, 36) == 0, "primary 1");
        check(MatchSlot.SECONDARY.destination(bag, empty, 36) == 1, "secondary 2");
        check(MatchSlot.MELEE.destination(bag, empty, 36) == 2, "melee 3");
        check(MatchSlot.SHOP.destination(bag, empty, 36) == 3, "shop 4");
        for (int i = 4; i < 36; i++) {
            check(MatchSlot.THROWABLE.destination(bag, empty, 36) == i, "throwable " + i);
            bag.setItem(i, new ItemStack(Items.STICK));
            if (i == 8) check(MatchSlot.THROWABLE.destination(bag, empty, 9) == -1, "locked inventory");
        }
        check(MatchSlot.THROWABLE.destination(bag, empty, 36) == -1, "never fill 1-4 or offhand");
        check(MatchSlot.SECONDARY.destination(bag, List.of(7), 36) == 1, "prefer 2 on new purchase");
        bag.setItem(1, new ItemStack(Items.STICK));
        check(MatchSlot.SECONDARY.destination(bag, List.of(7), 36) == 7, "reuse own trade-in slot");
        bag.setItem(3, new ItemStack(Items.STICK));
        check(MatchSlot.SHOP.destination(bag, empty, 36) == 2, "last resort respawn shop");
        bag.setItem(2, new ItemStack(Items.STICK));
        bag.setItem(0, new ItemStack(Items.STICK));
        check(MatchSlot.SECONDARY.destination(bag, List.of(40), 36) == -1, "never overwrite offhand");
        check(MatchSlot.SECONDARY.destination(bag, List.of(10), 9) == -1, "locked trade-in slot");
        bag.setItem(6, ItemStack.EMPTY);
        check(MatchSlot.SECONDARY.destination(bag, empty, 36) == 6, "preserve occupied secondary slot");
        check(MatchSlot.SHOP.destination(bag, empty, 3) == -1, "locked shop slot");
    }
}
