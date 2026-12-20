package com.sandrone.cs2fairplay;

import com.sandrone.cs2fairplay.ChallengeAmmo.Fill;
import com.sandrone.cs2fairplay.ChallengeAmmo.Station;
import com.tacz.guns.api.item.nbt.AmmoBoxItemDataAccessor;
import java.util.Map;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;

final class ChallengeAmmoRegression {
    private static final ResourceLocation A = ResourceLocation.parse("tacz:9mm");
    private static final ResourceLocation B = ResourceLocation.parse("tacz:308");

    private static void check(boolean result, String reason) {
        if (!result) throw new AssertionError(reason);
    }

    static void verify() {
        check(ChallengeAmmo.availableSlots(null) == 36, "optional InventoryFree fallback");
        var mixed = new Station(9);
        mixed.gun(A);
        mixed.gun(B);
        mixed.box(9, A, 60, 2, false, false);
        mixed.box(40, A, 48, 2, false, false);
        mixed.box(2, B, 0, 0, false, false);
        mixed.box(3, null, 0, 2, false, false);
        mixed.box(8, A, 51, 1, false, false);
        check(mixed.plan(id -> 50).equals(Map.of(8, new Fill(A, 100, 1),
                40, new Fill(A, 150, 2), 2, new Fill(B, 50, 0))),
                "full level capacities, multiple boxes and offhand, no spare or locked slot");

        var depleted = new Station(9);
        depleted.gun(A);
        depleted.gun(A);
        depleted.gun(B);
        depleted.box(2, null, 0, 2, false, false);
        depleted.box(3, null, 0, 0, false, false);
        depleted.box(7, A, 12, 1, false, false);
        check(depleted.plan(id -> id.equals(A) ? 50 : 80).equals(Map.of(
                2, new Fill(B, 240, 2), 7, new Fill(A, 100, 1))), "empty box covers missing caliber first");
        depleted.box(7, null, 0, 1, false, false);
        check(depleted.plan(id -> 144).equals(Map.of(2, new Fill(A, 432, 2), 3, new Fill(B, 144, 0))),
                "distinct depleted calibers restored once in gun order, no three-portion limit");
        var noBox = new Station(9);
        noBox.gun(B);
        check(noBox.plan(id -> 60).isEmpty(), "never add free boxes");

        var skip = new Station(9);
        skip.gun(A);
        skip.box(1, A, 0, 2, true, false);
        skip.box(2, null, 0, 0, false, true);
        skip.box(3, null, 35, 1, false, false);
        skip.box(4, A, -1, 0, false, false);
        skip.box(5, A, 0, 3, false, false);
        skip.box(6, A, 90, 2, false, false);
        skip.box(7, B, 200, 2, false, false);
        skip.box(8, B, 30, 0, false, false);
        check(skip.plan(id -> 30).isEmpty(), "skip creative, malformed, full and over-cap boxes");
        check(mixed.plan(id -> 0).isEmpty(), "absent ammo index");
        check(mixed.plan(id -> Integer.MAX_VALUE).get(8) == null, "overflow rejected");
        System.out.println("Challenge station regression passed");
    }

    // Called after vanilla registry bootstrap. Exercise the real TaCZ custom-data accessor.
    static void temporaryBoxes() {
        var accessor = new AmmoBoxItemDataAccessor() {};
        var source = new ItemStack(Items.PAPER);
        accessor.setAmmoId(source, A);
        accessor.setAmmoLevel(source, 2);
        accessor.setAmmoCount(source, 51);
        CustomData.update(DataComponents.CUSTOM_DATA, source, tag -> tag.putString("keep", "original"));
        var event = ChallengeAmmo.temporary(source, accessor, true);
        check(ChallengeAmmo.isUnlimited(event) && accessor.isAllTypeCreative(event)
                && !accessor.isCreative(event) && accessor.getAmmoCount(event) == Integer.MAX_VALUE,
                "event box uses TaCZ all-type creative flag only");
        accessor.setAmmoCount(event, Integer.MAX_VALUE - 20);
        var bag = new Inventory(null);
        bag.setItem(40, event);
        bag.setItem(7, ChallengeAmmo.temporary(new ItemStack(Items.PAPER), accessor, false));
        bag.setItem(3, accessor.setCreative(new ItemStack(Items.PAPER), true));
        ChallengeAmmo.revokeUnlimited(bag);
        check(ItemStack.matches(bag.getItem(40), source) && accessor.getAmmoCount(source) == 51,
                "restore original finite contents even after move and reload");
        check(bag.getItem(7).isEmpty(), "event-only box removed");
        check(accessor.isAllTypeCreative(bag.getItem(3)), "leave unmarked box alone");
    }
}
