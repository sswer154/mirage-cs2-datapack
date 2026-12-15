package com.sandrone.cs2fairplay;

import com.sandrone.cs2fairplay.ChallengeAmmo.Fill;
import com.sandrone.cs2fairplay.ChallengeAmmo.Supply;
import com.sandrone.cs2fairplay.ChallengeServices.Service;
import java.util.Map;
import net.minecraft.resources.ResourceLocation;

final class ChallengeAmmoRegression {
    private static final ResourceLocation A = ResourceLocation.parse("tacz:9mm");
    private static final ResourceLocation B = ResourceLocation.parse("tacz:308");

    private static void check(boolean result, String reason) {
        if (!result) throw new AssertionError(reason);
    }

    static void verify() {
        check(ChallengeAmmo.availableSlots(null) == 36, "optional InventoryFree fallback");
        var mixed = new Supply(9);
        mixed.order(A, 60);
        mixed.count(A, 19);
        mixed.box(9, A, 60, 2, false, false);
        mixed.box(40, A, 48, 2, false, false);
        mixed.empty(2);
        mixed.box(3, null, 0, 2, false, false);
        mixed.box(8, A, 51, 1, false, false);
        check(mixed.plan(id -> 50).equals(Map.of(8, new Fill(A, 53, 1))),
                "loose + locked + offhand + writable = 178, add two to existing box only");
        mixed.count(A, 2);
        check(mixed.plan(id -> 50).isEmpty(), "no chargeable order at three portions");

        var priority = new Supply(9);
        priority.order(A, 60);
        priority.order(A, 90);
        priority.empty(1);
        priority.box(2, B, 0, 2, false, false);
        priority.box(3, null, 0, 1, false, false);
        priority.box(4, A, 19, 0, false, false);
        check(priority.plan(id -> 20).equals(Map.of(
                4, new Fill(A, 20, 0), 3, new Fill(A, 40, 1), 1, new Fill(A, 49, 2))),
                "shared calibre uses maximum portion, then matching, unbound and new in order");

        var creative = new Supply(9);
        creative.order(A, 60);
        creative.order(B, 90);
        creative.box(1, A, 0, 2, true, false);
        creative.count(A, 12);
        creative.box(2, null, 0, 2, true, false);
        creative.empty(3);
        check(creative.plan(id -> 30).equals(Map.of(3, new Fill(B, 90, 2))),
                "creative blocks one calibre, never overwritten or rebound, no count overflow");
        creative.box(40, null, 0, 0, false, true);
        check(creative.plan(id -> 30).isEmpty(), "all-type creative covers both calibres");

        var split = new Supply(9);
        split.order(B, 500);
        split.empty(8);
        split.empty(9);
        split.empty(40);
        check(split.plan(id -> 144).isEmpty(), "overflow cannot spill into locked or offhand space");
        split.empty(7);
        check(split.plan(id -> 144).equals(Map.of(8, new Fill(B, 432, 2), 7, new Fill(B, 68, 2))),
                "capacity is per level and overflow starts another diamond box");

        var both = new Supply(9); // Guns in 0 and 1, five other occupied slots.
        both.order(A, 60);
        both.order(B, 90);
        both.box(2, A, 51, 2, false, false);
        both.empty(9);
        var ledger = new ChallengeServices();
        check(ledger.supply(1, 100, Service.AMMO, ledger, () -> !both.plan(id -> 50).isEmpty()) != null,
                "second calibre cannot fit, discard the first fill as well");
        check(ledger.status(1, false, false, new ChallengePerks()) == 512, "failed plan spends no quota");
        both.empty(3);
        check(both.plan(id -> id.equals(A) ? 50 : 30).equals(Map.of(
                2, new Fill(A, 111, 2), 3, new Fill(B, 90, 2))), "two guns and two boxes fit in hotbar");
        check(both.plan(id -> id.equals(A) ? 50 : 0).isEmpty(), "missing index rejects entire order");
        System.out.println("Challenge ammo box regression passed");
    }
}
