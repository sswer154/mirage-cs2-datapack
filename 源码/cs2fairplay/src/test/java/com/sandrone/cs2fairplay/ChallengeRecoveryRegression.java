package com.sandrone.cs2fairplay;

import com.sandrone.cs2fairplay.ChallengeRecovery.Action;
import com.sandrone.cs2fairplay.ChallengeMode.WaveReward;
import com.sandrone.cs2fairplay.ChallengePerks.Perk;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

final class ChallengeRecoveryRegression {
    private static void check(boolean valid, String message) {
        if (!valid) throw new AssertionError(message);
    }

    static void verify() {
        verifyReturnPoints();
        var watch = new ChallengeRecovery();
        var pos = Vec3.ZERO;
        for (int active = 1; active <= 1800; active++) {
            if (active == 400) {
                for (int i = 0; i < 600; i++)
                    check(watch.advance(pos, true, false) == Action.NONE, "AI pause preserves active time");
            }
            var expected = switch (active) {
                case 200 -> Action.REPATH;
                case 400 -> Action.RETARGET;
                case 600 -> Action.HINT;
                case 900, 1500 -> Action.RELOCATE;
                case 1000, 1100, 1200 -> Action.CHECK;
                case 1800 -> Action.ABORT;
                default -> Action.NONE;
            };
            check(watch.advance(pos, false, false) == expected, "stalled tick " + active);
            if (expected == Action.RELOCATE) {
                pos = pos.add(10, 0, 0);
                watch.movedTo(pos);
            }
        }
        check(afterRelocation(false, false, false) == Action.DISCARD, "repeatedly unreachable ordinary mob");
        check(afterRelocation(true, false, false) == Action.RELOCATE, "never skip a champion");
        check(afterRelocation(false, true, false) != Action.DISCARD, "a route resets prior evidence");
        check(afterRelocation(false, false, true) != Action.DISCARD, "jump on final check cannot force removal");
        for (int i = 0; i < 2000; i++) {
            check(watch.advance(pos, false, i % 20 == 0) == Action.NONE, "engagement resets the clock");
        }
        for (int i = 0; i < 2000; i++) {
            check(watch.advance(pos.add(i * 0.04, 0, 0), false, false) == Action.NONE, "slow progress counts");
        }
    }

    private static void verifyReturnPoints() {
        var platform = new Vec3(212.5, 74, 115.5);
        var dock = new Vec3(40.5, 74, 115.5);
        var old = new BlockPos(37, 74, 147);
        var bridge = List.of(new BlockPos(206, 74, 68), new BlockPos(208, 74, 68),
                new BlockPos(206, 74, 70), new BlockPos(208, 74, 70));
        var points = new ArrayList<>(List.of(old));
        points.addAll(bridge);
        points.add(old);
        var near = ChallengeRecovery.candidates(points, List.of(platform), Vec3.ZERO, 0, false);
        check(near.equals(bridge), "M03: never return to the loaded dock 177.9 blocks from the platform");
        check(ChallengeRecovery.candidates(points, List.of(platform, dock), Vec3.ZERO, 0, false).size() == 5,
                "both areas eligible when squad is split; no duplicate locations");
        check(ChallengeRecovery.candidates(points, List.of(), Vec3.ZERO, 0, false).isEmpty(), "no local target");
        check(ChallengeRecovery.candidates(List.of(old), List.of(platform), Vec3.ZERO, 0, false).isEmpty(),
                "no distant fallback");
        var split = List.of(platform, new Vec3(40.5, 74, 137.5));
        var ranked = ChallengeRecovery.candidates(points, split, Vec3.ZERO, 0, false);
        var watch = new ChallengeRecovery();
        watch.advance(Vec3.ZERO, false, false);
        var tried = new ArrayList<BlockPos>();
        Predicate<BlockPos> onlyDockReachable = p -> {
            tried.add(p);
            return p.equals(old);
        };
        check(!watch.probe(ranked, p -> true, onlyDockReachable) && tried.equals(bridge),
                "four failed bridge paths use the first search budget");
        tried.clear();
        check(watch.probe(ranked, p -> true, onlyDockReachable) && tried.equals(List.of(old)),
                "try the untested safe dock before repeating blocked bridge paths");
        check(!watch.probe(near, p -> p.equals(old), p -> true), "a departed dock player invalidates that fallback");
        check(watch.probe(ranked, p -> !p.equals(old), bridge::contains),
                "unsafe fallback is skipped and previously blocked routes can reopen");
        watch.advance(Vec3.ZERO, false, true);
        check(!watch.probe(ranked, p -> true, old::equals), "engagement restores initial distance priority");
        watch.movedTo(Vec3.ZERO);
        check(watch.probe(ranked, old::equals, old::equals), "unsafe landing sites cost no path probes");
        var start = new BlockPos(0, 74, 0);
        var player = Vec3.atBottomCenterOf(start);
        var inside = start.offset(7, 0, 0);
        var close = start.offset(8, 0, 0);
        var low = start.offset(16, 0, 0);
        var high = start.offset(64, 0, 0);
        var outside = start.offset(65, 0, 0);
        var limits = List.of(close, inside, outside, low, high);
        check(ChallengeRecovery.candidates(limits, List.of(player), Vec3.ZERO, 0, false)
                .equals(List.of(low, high, close)), "inclusive 16-64 band precedes 8-16 fallback");
        check(ChallengeRecovery.candidates(limits, List.of(player), Vec3.ZERO, 4, true)
                .equals(List.of(high, low, close, outside)), "rotation and current stage fallback");
        check(ChallengeRecovery.candidates(limits, List.of(player), Vec3.atBottomCenterOf(low), 0, false)
                .equals(List.of(high, close)), "do not teleport back into the obstacle");
    }

    static void verifyRewards(ChallengeRules rules) {
        var payout = new WaveReward();
        var plain = new ChallengePerks();
        var boosted = new ChallengePerks();
        for (var perk : new Perk[]{Perk.BONUS, Perk.INTEREST, Perk.STIPEND})
            while (boosted.upgrade(perk)) { }
        int base = rules.at(2).reward();
        payout.beginWave();
        check(WaveReward.addCredits(1200, payout.grant(plain, base, 1200)) == 1790, "regular wave two");
        check(WaveReward.addCredits(1200, payout.grant(plain, 2 * base, 1200)) == 2380, "double event");
        check(payout.grant(boosted, 0, 1200) == 640, "configured zero base still pays earned perks");
        check(payout.forfeit() && !payout.forfeit(), "one notice even if several mobs disappear");
        for (var perks : new ChallengePerks[]{plain, boosted}) {
            for (int balance : new int[]{0, 1200, 1800, Integer.MAX_VALUE}) {
                for (int amount : new int[]{base, 2 * base}) {
                    int grant = payout.grant(perks, amount, balance);
                    check(grant == 0 && WaveReward.addCredits(balance, grant) == balance,
                            "no payout for any roster member, keep existing credits");
                }
            }
        }
        check(!payout.summary(base).contains("+"), "no misleading payout notice");
        payout.beginWave();
        int next = rules.at(3).reward();
        check(WaveReward.addCredits(1200, payout.grant(plain, next, 1200)) == 1860, "next wave pays again");
        check(payout.grant(boosted, next, 1200) == 1564, "next wave pays bonuses again");
        check(WaveReward.addCredits(Integer.MAX_VALUE - 1, 600) == Integer.MAX_VALUE, "supply cap");
    }

    private static Action afterRelocation(boolean champion, boolean intermediateRoute, boolean jumping) {
        var watch = new ChallengeRecovery();
        var pos = Vec3.ZERO;
        for (int tick = 1; tick <= 1200; tick++) {
            var action = watch.advance(pos, false, false);
            if (action == Action.RELOCATE) {
                pos = pos.add(10, 0, 0);
                watch.movedTo(pos);
            }
            if (action != Action.CHECK) continue;
            var result = watch.confirm(champion, !(tick == 1200 && jumping), tick == 1100 && intermediateRoute);
            if (tick == 1200) return result;
            check(result == Action.NONE, "no early removal");
        }
        throw new AssertionError("missing last reachability check");
    }
}
