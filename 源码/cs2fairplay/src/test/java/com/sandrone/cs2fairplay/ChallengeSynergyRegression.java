package com.sandrone.cs2fairplay;

import com.sandrone.cs2fairplay.ChallengePerks.Perk;
import java.util.List;

final class ChallengeSynergyRegression {
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static ChallengePerks with(Perk... perks) {
        var state = new ChallengePerks();
        for (var perk : perks) check(state.upgrade(perk), "valid upgrade " + perk);
        return state;
    }

    static void run() {
        for (var style : ChallengeStyle.values()) {
            var members = List.of(Perk.values()).stream().filter(p -> p.style() == style).toList();
            check(members.size() == 4, "four cards per style");
            var state = new ChallengePerks();
            for (var perk : members) {
                var preview = state.progress(style).withPick(true);
                check(state.upgrade(perk) && preview.equals(state.progress(style)), "preview matches claim");
                check(perk.label(1).contains(style.label), "chat labels a style");
                check(state.styleMask() == (preview.pieces() >= 2 ? style.bit : 0), "slot in HUD");
                check(preview.line(1).startsWith(preview.tier() == 0 ? "§7" : "§a"), "style first reward");
                check(preview.line(2).startsWith(preview.tier() < 2 ? "§7" : "§a"), "style second reward");
            }
            check(state.progress(style).tier() == 2, "all four cards");
        }
        var full = with(Perk.values());
        check(full.styleMask() == 15, "all four HUD markers");
        var fire = with(Perk.DAMAGE, Perk.DAMAGE, Perk.DAMAGE, Perk.RPM, Perk.RPM);
        var progress = fire.progress(ChallengeStyle.FIRE);
        check(progress.pieces() == 2 && progress.ranks() == 5 && progress.tier() == 1, "five ranks");
        fire.upgrade(Perk.RPM);
        check(progress.withPick(false).equals(fire.progress(ChallengeStyle.FIRE))
                && progress.withPick(false).tier() == 2, "six-rank activation without extra cards");
        var lone = with(Perk.RPM, Perk.RPM, Perk.RPM);
        check(lone.styleMask() == 0 && new ChallengeGunRules(0, 0, 3, 0).reloadClock(1000) == 1000,
                "leveling the same card does not count as more pieces");
        wall();
        mobile();
        support();
    }

    private static void wall() {
        var pair = with(Perk.LAST, Perk.LIFE);
        pair.resetWave(0, true);
        check(pair.shield == 2, "wall activation without a shield card");
        pair.triggerFortify(100);
        check(pair.shield == 2 && pair.resistanceTicks(100) == 0, "no three-piece rescue");
        var tank = with(Perk.HEALTH, Perk.LAST, Perk.SHIELD, Perk.SHIELD, Perk.SHIELD);
        tank.resetWave(0, true);
        tank.reserveMedicalShield(3);
        tank.consumeMedicalShield(3);
        check(tank.shield == 20, "opening, wall and medical shields");
        tank.triggerFortify(100);
        check(tank.shield == 24 && tank.resistanceTicks(100) == 60, "three-piece protection");
        tank.disconnect(10);
        check(tank.shield == 24 && tank.resistanceTicks(159) == 1 && tank.resistanceTicks(160) == 0,
                "reconnect cannot refresh the 60 tick clock");
        tank.triggerFortify(170);
        check(tank.shield == 24 && tank.resistanceTicks(170) == 60, "shield cap does not block resistance");
        tank.resetWave(1000, false);
        check(tank.shield == 0 && tank.resistanceTicks(1000) == 0, "late join is not a wave opening");
    }

    private static void mobile() {
        var plain = with(Perk.VITALITY, Perk.SPEED);
        check(plain.vitalityHealing(4) == 0 && plain.vitalityHealing(5) == 2 && plain.shield == 0,
                "base vitality cadence");
        check(plain.movementBonus() == 13, "two-piece bonus combines with speed");
        plain.upgrade(Perk.MEDKIT);
        check(plain.vitalityHealing(0) == 0 && plain.vitalityHealing(4) == 2 && plain.shield == 1
                && plain.vitalityHealing(5) == 0 && plain.vitalityHealing(8) == 2 && plain.shield == 2,
                "personal vitality trigger at four and eight only");
        plain.shield = 24;
        check(plain.vitalityHealing(20) == 2 && plain.shield == 24, "no double benefit at multiples of twenty");
        var noCard = with(Perk.FREEZE, Perk.SPEED, Perk.MEDKIT);
        check(noCard.vitalityHealing(4) == 0 && noCard.shield == 0, "vitality must be owned");
        check(with(Perk.FREEZE, Perk.MEDKIT).movementBonus() == 5, "speed bonus without speed card");
    }

    private static void support() {
        var medic = with(Perk.BONUS, Perk.BONUS, Perk.BONUS);
        var ally = with(Perk.HEALTH);
        check(medic.giftRefund(280) == 0, "solo economy card never activates a gift bonus");
        medic.upgrade(Perk.MEDIC);
        check(medic.giftRefund(100) == 20 && medic.giftRefund(180) == 36 && medic.giftRefund(280) == 56,
                "gift refund by service price");
        medic.rewardRescue(ally);
        check(medic.shield == 0 && ally.shield == 0 && medic.supportRangeSquared() == 36,
                "two pieces do not extend support range");
        medic.upgrade(Perk.BARRIER);
        check(medic.supportRangeSquared() == 64, "support radius increases to eight");
        medic.shield = 22;
        medic.rewardRescue(ally);
        check(medic.shield == 24 && ally.shield == 4, "rescue grants capped shield to each side");
        medic.shield = 0;
        medic.rewardRescue(medic);
        check(medic.shield == 0, "no self-rescue support refund");
    }
}
