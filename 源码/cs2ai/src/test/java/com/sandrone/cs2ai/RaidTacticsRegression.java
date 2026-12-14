package com.sandrone.cs2ai;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

/** Deterministic server-independent checks on the production scheduler. */
public final class RaidTacticsRegression {
    private static void check(boolean ok, String description) {
        if (!ok) throw new AssertionError(description);
    }

    private static void cadence() {
        var cycle = new PeekCycle();
        Set<Integer> delays = new HashSet<>(), windows = new HashSet<>(), bursts = new HashSet<>();
        for (int roll = -128; roll <= 128; roll++) {
            int delay = PeekCycle.wedgeHide(roll);
            int window = PeekCycle.wedgeWindow(roll);
            int budget = PeekCycle.wedgeBurst(roll);
            delays.add(delay);
            windows.add(window);
            bursts.add(budget);
            check(delay >= 16 && delay <= 26, "hide range");
            check(window >= 13 && window <= 18, "peek range");
            check(budget >= 3 && budget <= 5, "burst range");
            cycle.hide(100, delay);
            for (int t = 100; t < 100 + delay; t++) {
                check(cycle.hidden(t) && !cycle.mayFire(t), "concealment");
            }
            check(!cycle.hidden(100 + delay), "begin slide");
            int arrived = 100 + delay + 5;
            cycle.expose(arrived, window, budget);
            int actual = 0;
            for (int t = 0; t < window; t++) {
                check(cycle.visibleWindow(arrived + t), "fixed exposure after burst");
                if (t % 3 == 0 && cycle.mayFire(arrived + t)) {
                    cycle.fired();
                    actual++;
                }
            }
            check(actual == budget && !cycle.mayFire(arrived + window - 1), "burst cap");
            check(!cycle.visibleWindow(arrived + window), "withdraw");
        }
        check(delays.size() == 11 && windows.size() == 6 && bursts.size() == 3, "inclusive bounds");
    }

    private static void stagger() {
        var squad = new RaidSquad();
        var other = new RaidSquad();
        UUID[] bots = new UUID[8];
        int[] shots = new int[bots.length];
        for (int i = 0; i < bots.length; i++) bots[i] = new UUID(0, i + 1);
        for (int gap = 3; gap <= 7; gap++) {
            var pair = new RaidSquad();
            check(pair.permit(bots[0], 0), "first shot");
            pair.fired(bots[0], 0, gap);
            for (int t = 0; t < gap; t++) check(!pair.permit(bots[1], t), "stagger");
            check(pair.permit(bots[1], gap), "exact next slot");
        }
        int next = 0;
        for (int now = 0; now < 500; now++) {
            for (int i = 0; i < bots.length; i++) {
                int k = (i + now) % bots.length;
                if (!squad.permit(bots[k], now)) continue;
                if (k == 0) continue; // A bot with a failed trigger cannot starve the squad.
                check(now >= next && now <= next + 1, "no double-shot and no prolonged stall");
                int gap = 3 + now % 5;
                squad.fired(bots[k], now, gap);
                next = now + gap;
                shots[k]++;
            }
            check(other.permit(bots[0], now), "independent zone");
        }
        for (int i = 1; i < bots.length; i++) check(shots[i] > 0, "waiting shooter starved");
        squad.prioritize(bots[2], next);
        check(!squad.permit(bots[1], next) && squad.permit(bots[2], next), "Wedge priority");
        check(squad.permit(bots[1], next + 2), "expire unloaded boss priority");
    }

    private static void flankAndUtility() {
        var squad = new RaidSquad();
        UUID a = new UUID(0, 1), b = new UUID(0, 2);
        Vec3 front = new Vec3(0, 0, 1);
        check(!RaidSquad.nonFrontal(front.scale(4), front), "no direct charge");
        check(!RaidSquad.nonFrontal(new Vec3(1, 0, 2), front), "no near-frontal flank");
        check(RaidSquad.nonFrontal(new Vec3(4, 0, 1), front), "lateral route");
        squad.reserve(a, Vec3.ZERO);
        check(!squad.beginFlank(a, 0), "no solo flank");
        squad.reserve(b, front.scale(2));
        check(squad.occupied(b, Vec3.ZERO) && !squad.occupied(a, Vec3.ZERO), "post reservations");
        check(squad.beginFlank(a, 0) && !squad.beginFlank(b, 0), "one flanker");
        check(!squad.ownsFlank(a, 45) && squad.beginFlank(b, 45), "expire stale owner");
        squad.leave(b);
        squad.leave(a);
        check(squad.empty(), "zone cleanup");
        for (String kind : new String[]{"he", "flash", "teargas"}) {
            check(RaidSquad.permittedUtility("cs2", kind), "allowed " + kind);
        }
        for (String kind : new String[]{"impact", "smoke", "fire", "unknown"}) {
            check(!RaidSquad.permittedUtility("cs2", kind), "rejected " + kind);
        }
        check(!RaidSquad.permittedUtility("other", "he"), "unrecognized custom item");
    }

    public static void main(String[] args) {
        cadence();
        stagger();
        flankAndUtility();
        System.out.println("Raid tactics regression passed");
    }
}
