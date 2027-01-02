package com.sandrone.cs2shop;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

final class ChallengeTradeRegression {
    private static void check(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
    }

    private static ChallengeCatalog.Offer offer(String sku, int price, int wave) {
        return new ChallengeCatalog.Offer(sku, 0, price, wave, sku, "");
    }

    static void verifyDelivery(Container bag, List<Integer> vacated, int target, Map<Integer, ItemStack> reserve) {
        var offer = offer("A05", 1400, 3);
        var quote = GunPurchase.appraise(offer, new ChallengeCatalog.Window(17, 3, 1000), null, false, target);
        var gun = new ItemStack(Items.ARROW);
        var before = new ItemStack[bag.getContainerSize()];
        for (int i = 0; i < before.length; i++) before[i] = bag.getItem(i).copy();
        int[] credit = {1500};
        Runnable charge = () -> credit[0] = ChallengeCatalog.balanceAfter(credit[0], quote.discount(), offer.cost());
        var failure = new IllegalStateException("simulated settlement failure");
        try {
            GunPurchase.deliver(bag, vacated, target, gun, reserve, () -> {
                charge.run();
                check(bag.getItem(target) == gun && credit[0] == 100, "boxes grant no credit");
                throw failure;
            }, () -> credit[0] = 1500);
            throw new AssertionError("settlement failure was swallowed");
        } catch (IllegalStateException expected) {
            check(expected == failure && credit[0] == 1500, "failed settlement restores credit");
            for (int i = 0; i < before.length; i++)
                check(ItemStack.matches(before[i], bag.getItem(i)), "restored original at " + i);
        }
        GunPurchase.deliver(bag, vacated, target, gun, reserve, charge, () -> credit[0] = 1500);
        check(bag.getItem(target) == gun && credit[0] == 100, "successful retry pays exactly the quoted price");
    }

    static void verifyEquipment() {
        var bag = new SimpleContainer(41);
        var gun = new ItemStack(Items.ARROW);
        bag.setItem(Inventory.SLOT_OFFHAND, gun);
        bag.setItem(37, gun.copy()); // Armour is not an exchange slot.
        var grid = new SimpleContainer(4);
        for (int limit : List.of(9, 36)) {
            var replaced = GunPurchase.matchingSlots(bag, limit, stack -> stack.is(Items.ARROW));
            check(replaced.equals(List.of(Inventory.SLOT_OFFHAND)), "offhand found outside writable range");
            int target = MatchSlot.PRIMARY.destination(bag, replaced, limit);
            check(target == 0, "offhand is not a delivery target");
            var copy = bag.getItem(Inventory.SLOT_OFFHAND).copy();
            GunPurchase.deliver(bag, replaced, target, new ItemStack(Items.PAPER), Map.of(), () -> {}, () -> {});
            check(bag.getItem(Inventory.SLOT_OFFHAND).isEmpty() && bag.getItem(target).is(Items.PAPER),
                    "offhand primary replaced");
            bag.setItem(target, ItemStack.EMPTY);
            bag.setItem(Inventory.SLOT_OFFHAND, copy);
        }
        check(GunPurchase.inTransit(gun, grid, stack -> stack.is(Items.ARROW)), "cursor hidden gun");
        for (int i = 0; i < 4; i++) {
            grid.setItem(i, gun);
            check(GunPurchase.inTransit(ItemStack.EMPTY, grid, stack -> stack.is(Items.ARROW)), "crafting gun " + i);
            grid.setItem(i, ItemStack.EMPTY);
        }
        check(!GunPurchase.inTransit(ItemStack.EMPTY, grid, stack -> stack.is(Items.ARROW)), "empty cursor and grid");
    }

    static void verify() {
        var player = UUID.randomUUID();
        var ledger = new GunPurchase.Ledger();
        var primary = GunPurchase.Slot.PRIMARY;
        var secondary = GunPurchase.Slot.SECONDARY;
        var bought = new CompoundTag();
        bought.putBoolean("cs2_primary_gun", true);
        int round = GunPurchase.purchaseRound(2, 154);
        GunPurchase.stampPurchase(bought, player, 2600, round);
        check(GunPurchase.bombRefund(bought, player, primary, round) == 2600, "same round freeze refund");
        check(GunPurchase.bombRefund(bought, player, primary, GunPurchase.purchaseRound(2, 155)) == 0,
                "survivor cannot refund next round");
        for (int phase : List.of(0, 3, 4, 5, 6, 7, 8, 9))
            check(GunPurchase.bombRefund(bought, player, primary, GunPurchase.purchaseRound(phase, 154)) == 0,
                    "refund outside purchase phase " + phase);
        check(GunPurchase.bombRefund(bought, UUID.randomUUID(), primary, round) == 0
                && GunPurchase.bombRefund(bought, player, secondary, round) == 0, "wrong owner or weapon slot");
        bought.remove("cs2_shop_purchase_round");
        check(GunPurchase.bombRefund(bought, player, primary, round) == 0, "legacy purchase lacks round");
        var start = new ChallengeCatalog.Window(17, 1, 400);
        var third = new ChallengeCatalog.Window(17, 3, 1000);
        var fifth = new ChallengeCatalog.Window(17, 5, 2000);
        var a02 = offer("A02", 650, 1);
        var a05 = offer("A05", 1400, 3);
        var a08 = offer("A08", 2250, 5);

        check(ledger.last(player, primary, 17) == null, "new account");
        check(GunPurchase.appraise(a02, start, null, true, 0).discount() == 0, "starter is not a purchase");
        check(!GunPurchase.appraise(a05, start, null, false, 0).reason().isEmpty(), "locked wave");
        check(!GunPurchase.appraise(a02, start, null, false, -1).reason().isEmpty(), "full bag");
        check(ledger.last(player, primary, 17) == null, "unsuccessful attempts leave slot free");

        var previous = GunPurchase.Receipt.issue(player, start, a02, "test:item");
        var stack = new CompoundTag();
        stack.putBoolean("cs2_primary_gun", true);
        stack.putString("GunId", "test:item");
        previous.stamp(stack);
        check(previous.matches(stack), "receipt field roundtrip");
        ledger.record(previous);
        var rejoined = UUID.fromString(player.toString());
        var owned = ledger.last(rejoined, primary, 17);
        check(owned == previous, "reconnect preserves account");
        check(ledger.last(UUID.randomUUID(), primary, 17) == null, "different owner");
        check(ledger.last(player, secondary, 17) == null, "other slot independent");
        check(!GunPurchase.appraise(offer("A01", 550, 1), start, owned, false, 0).reason().isEmpty(),
                "same-rest limit survives removal of the old stack");
        check(!GunPurchase.appraise(a02, third, owned, true, 0).reason().isEmpty(), "same product across rests");
        check(GunPurchase.appraise(a05, third, owned, false, 0).discount() == 0, "missing physical receipt");
        var first = GunPurchase.appraise(a05, third, owned, true, 0);
        check(first.reason().isEmpty() && first.discount() == 450, "A02 to A05 rounds 455 down to 450");
        check(ChallengeCatalog.balanceAfter(949, first.discount(), a05.cost()) == -1, "cannot overdraw");
        check(ChallengeCatalog.balanceAfter(950, first.discount(), a05.cost()) == 0, "exact payment");
        check(ledger.last(player, primary, 17) == previous, "preview never consumes quota");

        var tampered = stack.copy();
        tampered.putInt("cs2_shop_purchase_price", 9999);
        check(!previous.matches(tampered), "untrusted price");
        tampered = stack.copy();
        tampered.putInt("cs2_shop_session", 16);
        check(!previous.matches(tampered), "different match");
        tampered = stack.copy();
        tampered.putUUID("cs2_shop_purchase_owner", UUID.randomUUID());
        check(!previous.matches(tampered), "foreign stack");
        tampered = stack.copy();
        tampered.remove("cs2_primary_gun");
        check(!previous.matches(tampered), "missing slot marker");
        tampered = stack.copy();
        tampered.putString("GunId", "test:other");
        check(!previous.matches(tampered), "different item");
        check(!GunPurchase.Receipt.issue(player, start, a02, "test:item").matches(stack), "serial mismatch");

        var upgraded = GunPurchase.Receipt.issue(player, third, a05, "test:next");
        ledger.record(upgraded);
        check(!ledger.last(player, primary, 17).matches(stack), "spent receipt stays invalid");
        var second = GunPurchase.appraise(a08, fifth, upgraded, true, 0);
        check(second.discount() == 980 && a08.cost() - second.discount() == 1270, "second exchange");
        var down = GunPurchase.appraise(a02, fifth, upgraded, true, 0);
        check(down.discount() == 650 && ChallengeCatalog.balanceAfter(15, down.discount(), 650) == 15,
                "cheaper item cannot generate credit");
        var large = GunPurchase.Receipt.issue(player, third, offer("A11", Integer.MAX_VALUE, 1), "test:large");
        check(GunPurchase.appraise(a02, fifth, large, true, 0).discount() == 650, "long multiplication");
        check(ledger.last(player, primary, 18) == null, "next match resets receipts");
    }
}
