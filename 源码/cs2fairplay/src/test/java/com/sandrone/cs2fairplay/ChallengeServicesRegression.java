package com.sandrone.cs2fairplay;

import com.sandrone.cs2fairplay.ChallengePerks.Perk;
import com.sandrone.cs2fairplay.ChallengeServices.Service;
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
        extraOffers();
        teamSkills();
        ammoAndMedical();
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
        check(Service.ARMOR.price == 280 && Service.HEAL.price == 180, "rest supply prices");
        check(ChallengeServices.UPGRADE_PRICE == 500 && ChallengeServices.ARMOR_UPGRADED == (1 << 27), "armor upgrade price and display flag");
        check(Service.values().length == 2 && java.util.Arrays.stream(Service.values()).noneMatch(s -> s.name().equals("AMMO")),
                "ammo supply was replaced by resting firepower supply");
        check(ChallengeServices.healTo(10, 20) == 20 && ChallengeServices.healTo(31, 32) == 32, "heal and cap");
        check(ChallengeServices.healTo(0, 20) == 0 && ChallengeServices.healTo(20, 20) == 20, "no revive/full health");
        for (var service : Service.values()) {
            check(from.supply(1, service.price - 1, service, to, ChallengeServicesRegression::unexpected) != null,
                    "payer must have credits");
            check(from.supply(1, service.price, service, to, () -> false) != null, "failed delivery");
        }
        check(from.status(1, false, false, payer.coop) == 512
                && to.status(1, false, false, recipient.coop) == 512, "no quota spent for failures");
        check(from.supply(1, 280, Service.ARMOR, to, () -> true) == null, "third-party armor payment");
        check(from.status(1, false, false, payer.coop) == (512 | 8)
                && to.status(1, false, false, recipient.coop) == (512 | Service.ARMOR.bit), "gift and first receipt flags");
        check(to.supply(1, 180, Service.HEAL, to, () -> true) == null, "self purchase after receiving a gift");
        check((to.status(1, false, false, recipient.coop) & (Service.ARMOR.bit | Service.HEAL.bit)) == (Service.ARMOR.bit | Service.HEAL.bit),
                "both independent supplies accounted for");
        check(to.supply(1, 280, Service.ARMOR, to, ChallengeServicesRegression::unexpected) != null,
                "same service cannot be received twice in one rest");
        check(other.services.supply(1, 280, Service.ARMOR, to, ChallengeServicesRegression::unexpected) != null,
                "another payer cannot bypass recipient quota or consume gift quota");
        check((other.services.status(1, false, false, other.coop) & 8) == 0, "rejected gift keeps payer quota");
        check(from.supply(1, 180, Service.HEAL, other.services, ChallengeServicesRegression::unexpected) != null,
                "payer can gift only once per rest across recipients and services");
        check(from.supply(1, 180, Service.HEAL, from, () -> true) == null, "gift quota independent of self purchase");
        check(from.supply(2, 280, Service.ARMOR, to, () -> true) == null, "new rest resets quotas");
        check(from.supply(1, 600, Service.ARMOR, to, ChallengeServicesRegression::unexpected) != null, "stale rest");
        check(new ChallengeMode.PlayerRun("first").services.status(1, false, true, new ChallengePerks()) == 512,
                "new run has no old quotas");
    }

    private static void rerolls() {
        var ledger = new ChallengeServices();
        var perks = new ChallengePerks();
        var stream = new Random(1091);
        var control = new Random(1091);
        check(ChallengeServices.REROLL_PRICE == 300, "reroll price");
        check(ledger.reroll(3, false, true, perks, 300, 3) != null, "no pending offer");
        perks.prepareOffer(stream, true);
        var old = perks.pendingOptions();
        check(old.equals(perks.draw(control, true)), "original draw");
        check(ledger.reroll(1, false, true, perks, 300, 1) != null, "no opening reroll");
        check(ledger.reroll(3, true, true, perks, 300, 3) != null, "weekly lock");
        check(ledger.reroll(3, false, true, perks, 299, 3) != null, "insufficient funds");
        check(perks.pendingOptions() == old && (ledger.status(3, false, true, perks) & 16) != 0, "no quota spent");
        check(ledger.reroll(3, false, true, perks, 300, 3) == null, "wave 3 unlocked");
        check(perks.pendingOptions().stream().noneMatch(old::contains), "fresh options");
        check(perks.pendingOptions().stream().anyMatch(Perk::gun), "reroll guarantee");
        check(perks.ownedLevels().isEmpty() && perks.revives == 0, "no free perk from reroll");
        check(stream.nextLong() == control.nextLong(), "event stream independent");
        check(ledger.status(3, false, true, perks) == (512 | 256 | 2048 | 4096), "offer already rerolled");
        check(ledger.reroll(3, false, true, perks, 300, 3) != null, "same offer replay");
        check(perks.claim(1) != null && perks.claim(1) == null, "one pick");
        check(ledger.reroll(3, false, true, perks, 300, 3) != null, "no reroll after claim");
        check(ledger.extra(4, false, true, perks, 1200, 7) == null, "even wave extra");
        check(ledger.reroll(4, false, true, perks, 300, 4) == null, "second reroll on paid offer");
        perks.claim(2);
        perks.prepareOffer(stream, true);
        perks.disconnect(20);
        check((ledger.status(9, false, true, perks) & 64) != 0, "used both rerolls");
        check(ledger.reroll(9, false, true, perks, 300, 9) != null, "same cycle after reconnect");
        check(ledger.reroll(11, false, true, perks, 300, 11) == null, "cycle reset at 11");
    }

    private static void sparsePool() {
        for (int seed = 0; seed < 100; seed++) {
            var perks = new ChallengePerks();
            var ledger = new ChallengeServices();
            var eligible = List.of(Perk.HEALTH, Perk.SHIELD, Perk.BONUS, Perk.DAMAGE);
            for (var perk : Perk.values()) if (!eligible.contains(perk)) while (perks.upgrade(perk)) { }
            perks.prepareOffer(new Random(seed), true);
            var before = perks.pendingOptions();
            check(before.contains(Perk.DAMAGE), "last gun in pool");
            check(ledger.reroll(3, false, true, perks, 300, seed) == null, "one alternative");
            var after = perks.pendingOptions();
            check(after.size() == 3 && after.contains(Perk.DAMAGE) && after.stream().distinct().count() == 3
                    && after.stream().anyMatch(p -> !before.contains(p)), "carry gun while replacing another option");
            perks.claim(1);
            while (perks.upgrade(Perk.HEALTH)) { }
            perks.prepareOffer(new Random(seed), true);
            check(ledger.reroll(5, false, true, perks, 300, seed) != null, "no alternatives");
        }
    }

    private static void extraOffers() {
        check(ChallengeServices.EXTRA_PRICE == 1200, "extra price");
        var a = new ChallengeServices();
        var b = new ChallengeServices();
        var one = new ChallengePerks();
        var two = new ChallengePerks();
        check(a.extra(2, true, true, one, 1200, 9) != null && !one.hasPendingOptions(), "locked");
        check(a.extra(3, true, true, one, 1199, 9) != null && !one.hasPendingOptions(), "funds");
        one.prepareOffer(new Random(5), true);
        two.prepareOffer(new Random(5), true);
        check(a.extra(3, true, true, one, 1200, 9) != null, "cannot overwrite free offer");
        one.claim(1);
        two.claim(1);
        for (int wave : new int[]{3, 5, 8, 11, 14, 17}) {
            check((a.status(wave, true, true, one) & 8192) != 0, "extra visible");
            check(a.extra(wave, true, true, one, 1200, 9) == null, "weekly purchase");
            check(b.extra(wave + 1, true, true, two, 1200, 9) == null, "different timing");
            check(one.pendingOptions().equals(two.pendingOptions()), "same seed and purchase ordinal");
            check(one.pendingOptions().stream().anyMatch(Perk::gun), "paid guarantee");
            one.disconnect(20);
            check(a.extra(wave, true, true, one, 1200, 9) != null, "pending paid offer");
            check(a.reroll(wave, true, true, one, 300, 9) != null, "weekly paid reroll disabled");
            check(one.claim(1) == two.claim(1) && one.claim(1) == null, "one level");
            check(a.extra(wave, true, true, one, 1200, 9) != null, "same rest");
            if (wave == 8 || wave == 17) {
                check((a.status(wave + 1, true, true, one) >>> 16) == 3, "three spent");
                check(a.extra(wave + 1, true, true, one, 1200, 9) != null, "three per cycle");
            }
        }
        for (var perk : Perk.values()) while (one.upgrade(perk)) { }
        check(a.extra(21, false, true, one, 1200, 9) != null && !one.hasPendingOptions(), "maxed pool");
    }

    private static void teamSkills() {
        var freeze = new ChallengeFreeze();
        check(freeze.tryUse(100) == null && freeze.tryUse(100) != null, "same-tick race");
        check(freeze.tryUse(399) != null && freeze.tryUse(400) == null, "15 second cooldown");
        check(freeze.tryUse(700) != null, "third use");
        freeze.nextWave();
        check(freeze.tryUse(700) == null, "new wave");
        freeze.nextWave();
        check(freeze.tryUse(701) != null, "cooldown persists across waves");
        freeze.reset();
        check(freeze.tryUse(701) == null, "new game");
    }

    private static void ammoAndMedical() {
        check(ChallengeAmmo.portion("smg", 50) == 150 && ChallengeAmmo.portion("rifle", 30) == 90, "minimums");
        check(ChallengeAmmo.portion("mg", 100) == 200 && ChallengeAmmo.portion("mg", 47) == 150, "large magazines");
        check(ChallengeAmmo.portion("pistol", 17) == 60 && ChallengeAmmo.portion("shotgun", 12) == 32, "small magazines");
        check(ChallengeAmmo.refill(90, 240) == 30 && ChallengeAmmo.refill(90, 310) == 0, "clip to cap");
        check(ChallengeAmmo.refill(100, 60) == 100 && ChallengeAmmo.portion("mg", 0) == 0, "valid supply only");
        var p = new ChallengePerks();
        while (p.upgrade(Perk.SHIELD)) { }
        p.shield = 23;
        check(p.reserveMedicalShield(3) && !p.reserveMedicalShield(3) && p.shield == 23, "shield is for next wave");
        p.disconnect(20);
        p.resetWave(100, true);
        p.consumeMedicalShield(3);
        p.consumeMedicalShield(3);
        check(p.shield == 18 && p.grantShield(8) == 6 && p.grantShield(8) == 0 && p.shield == 24, "stack limit");
        p.shield = 27;
        check(p.grantShield(4) == 0 && p.shield == 27, "preserve larger shield");
        p.reserveMedicalShield(4);
        p.resetWave(2000, false);
        p.consumeMedicalShield(5);
        check(p.shield == 0, "never carry a missed medical shield forward");
    }
}
