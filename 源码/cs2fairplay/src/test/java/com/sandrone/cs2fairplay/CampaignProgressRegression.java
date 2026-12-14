package com.sandrone.cs2fairplay;

import java.util.List;

final class CampaignProgressRegression {
    private static final class Player {
        double x;
        Player(double x) { this.x = x; }
    }

    private static void check(boolean ok, String scenario) {
        if (!ok) throw new AssertionError(scenario);
    }

    static void verify() {
        var progress = new CampaignProgress<Integer, Player>((point, player) -> {
            double distance = point - player.x;
            return distance * distance;
        });
        var a = new Player(2.5);
        var b = new Player(20);
        var team = List.of(a, b);
        var points = List.of(0, 10);
        for (int tick = 1; tick <= 60; tick++) {
            // Another player stepping closer to the second relay must not reset the first.
            b.x = tick % 2 == 0 ? 10 : 20;
            var relay = progress.relay(tick, points, team);
            check(relay.point() == 0 && relay.ticks() == tick, "continuous relay controls HUD");
            check((relay.ticks() >= CampaignProgress.RELAY_TICKS) == (tick == 60), "relay threshold");
        }
        b.x = 0;
        check(progress.relay(61, points, List.of(b)).ticks() == 1, "no relay handoff");
        b.x = 10;
        check(progress.relay(62, points, List.of(b)).ticks() == 1, "different relay");
        check(progress.relay(64, points, List.of(b)).ticks() == 1, "break after skipped relay tick");
        b.x = 13;
        var hint = progress.relay(65, points, List.of(b));
        check(hint.ticks() == 0 && hint.point() == 10, "nearest idle relay");
        b.x = 10;
        check(progress.relay(66, points, List.of(b)).ticks() == 1, "relay radius re-entry");
        progress.reset();
        check(progress.relay(67, points, List.of(b)).ticks() == 1, "new wave clears relay");

        a.x = b.x = 0;
        for (int tick = 1; tick <= 99; tick++) {
            var gathering = progress.evacuate(tick, points, team, 2);
            check(gathering.ticks() < CampaignProgress.EXIT_TICKS, "no early exit");
        }
        a.x = b.x = 10;
        var moved = progress.evacuate(100, points, team, 2);
        check(moved.ticks() == 1 && moved.point() == 10, "switch exits on last tick");
        a.x = 0;
        check(progress.evacuate(101, points, team, 2).ticks() == 0, "split across exits");
        b.x = 0;
        check(progress.evacuate(102, points, team, 2).ticks() == 1, "regroup");
        check(progress.evacuate(103, points, List.of(a), 2).ticks() == 0, "disconnected survivor");
        check(progress.evacuate(104, points, team, 2).ticks() == 1, "reconnected survivor");
        check(progress.evacuate(105, points, List.of(a), 1).ticks() == 1, "changed roster");
        check(progress.evacuate(107, points, List.of(a), 1).ticks() == 1, "break after skipped exit tick");
        check(progress.evacuate(108, points, List.of(), 0).ticks() == 0, "no empty team");

        var overlapping = List.of(0, 6);
        for (int tick = 1; tick <= 100; tick++) {
            a.x = b.x = tick % 2 == 0 ? 6 : 2;
            var gathering = progress.evacuate(tick, overlapping, tick % 2 == 0 ? List.of(b, a) : team, 2);
            check(gathering.ticks() == tick, "track overlapping exits despite player order");
            if (tick > 1) check(gathering.point() == 6, "display longest uninterrupted exit");
            check((gathering.ticks() >= CampaignProgress.EXIT_TICKS) == (tick == 100), "exit threshold");
        }
        progress.reset();
        check(progress.evacuate(101, overlapping, team, 2).ticks() == 1, "new run clears exits");
    }
}
