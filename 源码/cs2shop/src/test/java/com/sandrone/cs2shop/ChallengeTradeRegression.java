package com.sandrone.cs2shop;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.Container;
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

    static void verify() {
        var player = UUID.randomUUID();
        var ledger = new GunPurchase.Ledger();
        var primary = GunPurchase.Slot.PRIMARY;
        var secondary = GunPurchase.Slot.SECONDARY;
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
