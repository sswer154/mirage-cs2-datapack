package com.sandrone.cs2fairplay;

import com.sandrone.cs2fairplay.ChallengeRecovery.Action;
import com.sandrone.cs2fairplay.ChallengeMode.WaveReward;
import com.sandrone.cs2fairplay.ChallengePerks.Perk;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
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
        var plain = new ChallengePerks();
        var boosted = new ChallengePerks();
        for (var perk : new Perk[]{Perk.BONUS, Perk.INTEREST, Perk.STIPEND})
            while (boosted.upgrade(perk)) { }
        var player = new UUID(1, 1);
        var offline = new UUID(1, 2);
        int[] caps = {100, 100, 60, 60, 40, 40, 40, 20, 20, 20, 20};
        int earned = 0;
        for (int wave = 1; wave <= caps.length; wave++) {
            int n = rules.count(wave, 4);
            var payout = wave(wave, n, n, rules.at(wave).reward(), false, true);
            check(payout.shared() == caps[wave - 1], "absolute wave cap " + wave);
            if (wave < 10) earned += payout.shared();
        }
        check(earned == 480, "first nine waves share at most 480 per member");
        var normal = wave(2, 8, 8, 590, false, true);
        check(WaveReward.addCredits(1200, normal.claim(player, plain, 1200)) == 1890, "regular wave two");
        check(normal.claim(player, plain, 1200) == 0, "no second payout on reconnect");
        check(normal.claim(offline, boosted, 1200) == boosted.reward(590, 1200) + 100,
                "interest uses pre-payout balance and personal bonus excludes shared points");
        var doubled = wave(2, 8, 8, 590, true, true);
        check(WaveReward.addCredits(1200, doubled.claim(player, plain, 1200)) == 2480,
                "double event affects only regular credits");
        check(doubled.claim(offline, boosted, 1200) == boosted.reward(1180, 1200) + 100, "shared amount not doubled");
        check(wave(2, 8, 0, 0, false, true).claim(player, boosted, 1200) == 640,
                "configured zero base still pays earned perks on normal clear");

        var partial = new WaveReward(2, 8, 590, true, true);
        var first = new UUID(2, 1);
        var extra = new UUID(3, 1);
        partial.spawned(first, false);
        partial.spawned(extra, true);
        partial.defeated(first);
        partial.defeated(first);
        partial.defeated(extra);
        partial.defeated(new UUID(4, 1));
        check(partial.shared() == 12, "locked total includes future spawns, excludes duplicates and reinforcements");
        check(partial.markAssisted() && !partial.markAssisted(), "one warning even after repeated losses");
        check(partial.shared() == 36, "early loss switches to progress compensation");
        for (int i = 2; i <= 8; i++) {
            var id = new UUID(2, i);
            partial.spawned(id, false);
            if (i != 8) partial.defeated(id);
        }
        check(partial.common() == 258 && partial.progress().contains("7/8"), "later kills still advance progress");
        check(partial.claim(player, boosted, 1200) == 258 && partial.claim(offline, plain, 0) == 258,
                "same compensation for all members without double or perks");
        check(partial.claim(offline, boosted, 1800) == 0, "offline payout cannot be repeated");
        check(WaveReward.addCredits(1800, partial.shared()) == 2058, "emergency credits retained");
        for (int[] row : new int[][]{{8,0,0}, {8,2,73}, {8,4,147}, {8,6,221}, {8,7,258}, {8,8,295},
                {10,9,265}, {14,13,273}, {17,16,277}}) {
            var payout = wave(2, row[0], row[1], 590, true, true);
            payout.markAssisted();
            check(payout.claim(player, boosted, Integer.MAX_VALUE) == row[2],
                    "assisted ratio " + row[1] + "/" + row[0]);
        }
        var next = wave(3, 10, 10, 660, false, true);
        check(next.claim(player, plain, 1200) == 720 && next.claim(offline, boosted, 1200) == 1624,
                "the next wave pays normally, including perks");
        var last = wave(10, 24, 24, 1150, false, false);
        check(last.progress().isEmpty() && last.claim(player, plain, 1200) == 0, "no rest after finite final wave");
        last.markAssisted();
        check(last.claim(offline, boosted, 1200) == 0, "extraction does not pay compensation");
        check(wave(10, 24, 24, 1150, false, true).claim(player, plain, 1200) == 1170, "endless cycle pays");
        var invalid = wave(2, 0, 0, 590, false, true);
        invalid.markAssisted();
        check(invalid.shared() == 0, "invalid denominator");
        var excess = wave(2, 1, 1, 590, false, true);
        excess.spawned(extra, false);
        excess.defeated(extra);
        check(excess.shared() == 0, "invalid original count never increases payout");
        check(WaveReward.addCredits(Integer.MAX_VALUE - 1, 600) == Integer.MAX_VALUE, "supply cap");
    }

    private static WaveReward wave(int wave, int initial, int kills, int base, boolean doubled, boolean rest) {
        var payout = new WaveReward(wave, initial, base, doubled, rest);
        for (int i = 0; i < initial; i++) {
            var enemy = new UUID(wave, i);
            payout.spawned(enemy, false);
            if (i < kills) payout.defeated(enemy);
        }
        return payout;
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
