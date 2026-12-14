package com.sandrone.cs2fairplay;

import com.sandrone.cs2fairplay.ChallengePerks.Perk;
import com.sandrone.cs2fairplay.ChallengeServices.Service;
import java.util.Collections;
import java.util.List;
import java.util.Random;

final class ChallengeServicesRegression {
    private static void check(boolean condition, String reason) {
        if (!condition) throw new AssertionError(reason);
    }

    static void verify() {
        supplies();
        rerolls();
        sparsePool();
    }

    private static boolean unexpected() {
        throw new AssertionError("Rejected orders must not attempt delivery");
    }

    private static void supplies() {
        var payer = new ChallengeMode.PlayerRun("first");
        var recipient = new ChallengeMode.PlayerRun("second");
        var other = new ChallengeMode.PlayerRun("third");
        var from = payer.services;
        var to = recipient.services;
        check(Service.AMMO.price == 100 && Service.ARMOR.price == 280 && Service.HEAL.price == 180, "service prices");
        check(ChallengeServices.healTo(10, 20) == 16 && ChallengeServices.healTo(31, 32) == 32, "heal and cap");
        check(ChallengeServices.healTo(0, 20) == 0 && ChallengeServices.healTo(20, 20) == 20, "no revive/full health");
        for (var service : Service.values()) {
            check(from.supply(1, service.price - 1, service, to, ChallengeServicesRegression::unexpected) != null,
                    "payer must have credits");
            check(from.supply(1, service.price, service, to, () -> false) != null, "failed delivery");
        }
        check(from.status(1, false, false, payer.coop) == 512
                && to.status(1, false, false, recipient.coop) == 512, "no quota spent for failures");
        check(from.supply(1, 100, Service.AMMO, to, () -> true) == null, "third-party payment");
        check(from.status(1, false, false, payer.coop) == (512 | 8)
                && to.status(1, false, false, recipient.coop) == (512 | 1), "gift and receipt flags");
        payer.coop.disconnect(20);
        recipient.coop.disconnect(20);
        check(from.supply(1, 500, Service.HEAL, other.services, ChallengeServicesRegression::unexpected) != null,
                "payer can gift only once across recipients and services");
        check(other.services.supply(1, 500, Service.AMMO, to, ChallengeServicesRegression::unexpected) != null,
                "different payer cannot repeat a delivery");
        check(to.supply(1, 500, Service.AMMO, to, ChallengeServicesRegression::unexpected) != null,
                "self purchase shares the receipt quota");
        check(from.supply(1, 100, Service.AMMO, from, () -> true) == null, "gift quota independent of self purchase");
        check(to.supply(1, 280, Service.ARMOR, to, () -> true) == null, "independent service quota");
        check(other.services.supply(1, 180, Service.HEAL, to, () -> true) == null, "failed gift kept payer quota");
        check(to.status(1, false, false, recipient.coop) == (512 | 7), "all receipts accounted for");
        check(from.supply(2, 100, Service.AMMO, to, () -> true) == null, "new rest resets both quotas");
        check(from.supply(1, 600, Service.ARMOR, to, ChallengeServicesRegression::unexpected) != null, "stale rest");
        check(new ChallengeMode.PlayerRun("first").services.status(1, false, true, new ChallengePerks()) == 512,
                "new run has no old quotas");
    }

    private static void rerolls() {
        var ledger = new ChallengeServices();
        var perks = new ChallengePerks();
        var stream = new Random(1091);
        var control = new Random(1091);
        check(ChallengeServices.REROLL_PRICE == 600, "reroll price");
        check(ledger.reroll(3, false, true, perks, 600, 3) != null, "no pending offer");
        perks.prepareOffer(stream, true);
        check(perks.pendingOptions().equals(perks.draw(control, true)), "original draw is unchanged");
        var old = perks.pendingOptions();
        check(ledger.reroll(1, false, true, perks, 600, 1) != null, "no opening reroll");
        check(ledger.reroll(4, false, true, perks, 600, 4) != null, "odd waves only");
        check(ledger.reroll(3, true, true, perks, 600, 3) != null, "weekly lock");
        check(ledger.reroll(3, false, true, perks, 599, 3) != null, "insufficient funds");
        check(perks.pendingOptions().equals(old) && ledger.status(3, true, true, perks) == (512 | 256 | 32),
                "rejected orders do not change options");
        check(ledger.status(3, false, true, perks) == (512 | 256 | 16), "available in menu");
        check(ledger.reroll(3, false, true, perks, 600, 3) == null, "wave 3 unlocked");
        check(Collections.disjoint(old, perks.pendingOptions()) && perks.pendingOptions().size() == 3,
                "replaced in full when possible");
        check(perks.ownedLevels().isEmpty() && perks.revives == 0, "no free perk from reroll");
        check(stream.nextLong() == control.nextLong(), "reroll must not advance the event stream");
        check(ledger.status(3, false, true, perks) == (512 | 256 | 64), "reroll spent but pick still pending");
        check(ledger.reroll(3, false, true, perks, 600, 3) != null, "same-rest replay");
        check(perks.claim(1) != null && perks.claim(1) == null && perks.ownedLevels().size() == 1, "single claim");
        check(new ChallengeServices().reroll(3, false, true, perks, 600, 3) != null, "claimed offer cannot reroll");
        perks.disconnect(20);
        perks.prepareOffer(stream, true);
        check(ledger.reroll(9, false, true, perks, 600, 9) != null, "same cycle after reconnect");
        check(ledger.reroll(11, false, true, perks, 600, 11) == null, "next cycle starts at wave 11");
        check(perks.ownedLevels().size() == 1, "owned perk preserved");
    }

    private static void sparsePool() {
        var ledger = new ChallengeServices();
        var perks = new ChallengePerks();
        var teamOnly = List.of(Perk.MEDIC, Perk.AURA, Perk.GRIT, Perk.RESCUE);
        var eligible = List.of(Perk.HEALTH, Perk.SHIELD, Perk.BRACE, Perk.LANDING);
        for (var perk : Perk.values()) {
            if (!eligible.contains(perk) && !teamOnly.contains(perk)) while (perks.upgrade(perk)) { }
        }
        perks.prepareOffer(new Random(1), true);
        var before = perks.pendingOptions();
        check(ledger.reroll(3, false, true, perks, 600, 2) == null, "one alternative available");
        var after = perks.pendingOptions();
        check(after.size() == 3 && after.stream().distinct().count() == 3 && eligible.containsAll(after)
                && after.stream().anyMatch(p -> !before.contains(p)), "preserve seat count and solo/cap filters");
        var remaining = eligible.stream().filter(p -> !after.contains(p)).findFirst().orElseThrow();
        while (perks.upgrade(remaining)) { }
        check(ledger.status(11, false, true, perks) == (512 | 256 | 128), "no alternative in solo pool");
        check(ledger.reroll(11, false, true, perks, 600, 11) != null && perks.pendingOptions().equals(after),
                "do not reshuffle duplicates as a paid reroll");
        check(ledger.reroll(11, false, false, perks, 600, 11) == null && teamOnly.containsAll(perks.pendingOptions()),
                "unavailable alternative did not consume quota and team pool is independent");
    }
}
