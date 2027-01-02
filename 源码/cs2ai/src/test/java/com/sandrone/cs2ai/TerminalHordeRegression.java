package com.sandrone.cs2ai;

import com.sandrone.cs2ai.TerminalMission.Step;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import net.minecraft.world.phys.Vec3;

final class TerminalHordeRegression {
    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }

    private static void visibility() {
        check(!TerminalDeployment.pastSector(1, 0, 90 * 90), "outside the playable sectors");
        check(!TerminalDeployment.pastSector(2, 1, 90 * 90), "teammate still behind");
        check(!TerminalDeployment.pastSector(2, 2, 90 * 90), "same sector");
        check(!TerminalDeployment.pastSector(2, 3, 48 * 48), "close pursuit");
        check(TerminalDeployment.pastSector(2, 3, 49 * 49), "passed the squad");
        var east = new Vec3(1, 0, 0);
        check(TerminalDeployment.foreground(new Vec3(24, 0, 0), east), "open street");
        check(TerminalDeployment.foreground(new Vec3(11, 0, 17), east), "close to edge of view");
        check(!TerminalDeployment.foreground(new Vec3(10, 0, 18), east), "side street");
        check(!TerminalDeployment.foreground(new Vec3(25, 0, 0), east), "distant approach");
        check(!TerminalDeployment.foreground(new Vec3(-18, 0, 0), east), "behind player");
    }

    private static void scheduling(TerminalSite site) {
        var draw = TerminalHorde.roll(site.groups, 0, bound -> 0);
        var opening = draw.get("scav1");
        var road = draw.get("scav2");
        var west = draw.get("scav3");
        var north = draw.get("scav3b");
        var station = draw.get("scav4");

        check(!west.due(false) && west.due(true), "first contact");
        check(!draw.get("scav3d").due(true), "fourth regular wave");
        for (int age = 0; age < north.delay(); age += 10) {
            check(!north.due(true), "early follow-up");
            if (age == 50) {
                for (int i = 0; i < 500; i++) check(!north.due(false), "timer advanced in empty sector");
            }
        }
        check(!north.due(false) && north.due(true), "follow-up lost on return");
        west.dispatched(500);
        check(west.ready(510) && !north.ready(510), "partial launch");
        west.dispatched(650);
        check(!north.ready(809) && north.ready(810), "backlog dumped");
        north.dispatched(810);
        check(!west.ready(820) && station.ready(820), "cross-sector throttle");
        opening.dispatched(810);
        check(!road.ready(889) && road.ready(890), "road spacing");
        var retry = TerminalHorde.roll(site.groups, 0, bound -> 0);
        check(retry.get("scav3").ready(0) && !retry.get("scav3b").due(true), "clock leaked into next run");
    }

    private static int defenders(TerminalSite site, Step step, boolean split) {
        return site.groups.stream().filter(g -> g.side().equals("fox")
                && TerminalEncounters.protect(g.id(), step, split)).mapToInt(g -> g.spawn().size()).sum();
    }

    private static void capacity(TerminalSite site) {
        int early = defenders(site, Step.KEY, false);
        int street = defenders(site, Step.KEY, true);
        check(early == 12 && street == 15, "protect columns and station before first scav");
        check(defenders(site, Step.LOADOUT, true) == street, "geared scout");
        check(!TerminalEncounters.protect("screening", Step.OFFICE, true)
                && TerminalEncounters.protect("armory_east", Step.OFFICE, true), "early card");
        check(!TerminalEncounters.protect("armory_east", Step.SAFE, true), "past lockers");
        check(defenders(site, Step.SAFE, false) == 8 && defenders(site, Step.HEAVY, false) == 6,
                "rail to depots to pump");
        check(defenders(site, Step.YARD, false) == 14 && defenders(site, Step.RAMP, true) == 3,
                "yard to pier");
        for (var encounter : site.bosses) {
            int boss = TerminalEncounters.roles(encounter).size();
            int background = site.cap - street - boss;
            check(background >= 4, "opening street cannot be empty");
            var road = new TerminalEncounters.Budget(site.cap, 4, early + boss);
            check(road.limit(0) >= 3, "opening garrison and first three attackers");
            var columns = new TerminalEncounters.Budget(site.cap, background, street + boss);
            check(columns.limit(0) == 0 && columns.limit(4) == 4, "filler cannot use protected slots");
            columns.admit(4, 4, 4);
            check(columns.limit(0) == 0 && columns.limit(4) == 4, "second column");
            columns.admit(4, 4, 4);
            check(columns.limit(4) == 0, "shared eight per pass");
            var station = new TerminalEncounters.Budget(site.cap, background + 8, 4 + 3 + boss);
            check(station.limit(4) == 4 && station.limit(0) == 0, "station at street saturation");
            var yard = new TerminalEncounters.Budget(site.cap, background + 12, 14 + boss);
            check(yard.limit(boss) == boss && yard.limit(0) == 0, "boss first despite older live squads");
            yard.admit(boss, boss, boss);
            check(yard.limit(3) == Math.min(8 - boss, 3), "whole fork must wait for next pass after Gluhar");
            var fork = new TerminalEncounters.Budget(site.cap, background + 12 + boss, 14);
            check(fork.limit(3) == 3 && fork.limit(4) == 3, "fork before later reinforcements");
        }
        var partial = new TerminalEncounters.Budget(26, 19, 6);
        check(partial.limit(2) == 3 && partial.unreserved() == 1, "two fresh and one survivor");
        partial.admit(2, 1, 2);
        check(partial.limit(0) == 0 && partial.limit(1) == 1, "survivor uses only shared slot");
        var casualty = new TerminalEncounters.Budget(26, 20, 5);
        check(casualty.limit(0) == 1, "do not reserve casualties again");
        casualty.admit(1, 1, 0);
        check(casualty.limit(0) == 0, "ordinary fresh arrival consumes shared slot");
    }

    static void run(TerminalSite site) {
        visibility();
        scheduling(site);
        capacity(site);
        var rng = new Random(1381);
        var combinations = new HashSet<Integer>();
        var totals = List.of(new HashSet<Integer>(), new HashSet<Integer>(), new HashSet<Integer>());
        var signals = new TerminalSignals();
        for (var id : List.of("scav3d", "scav4d")) check(!signals.ready(id, 54000), "late clock bypass");
        signals.visit(site.local(site.feet("gear")), 100);
        check(signals.ready("scav3d", 100) && !signals.ready("scav4d", 100), "armory surge");
        signals.visit(site.local(site.feet("card")), 200);
        check(signals.ready("scav4d", 200), "marine surge");

        for (int odds : new int[]{0, site.scavSurgePercent, 100}) {
            for (int sample = 0; sample < 1024; sample++) {
                var draw = TerminalHorde.roll(site.groups, odds, rng::nextInt);
                int[] sum = new int[4];
                int[] last = new int[4];
                int[] nonempty = new int[4];
                for (var g : site.groups) {
                    var order = draw.get(g.id());
                    int z = g.index();
                    check((order != null) == (z <= 3 && g.side().equals("scav")), "changed another faction");
                    if (order == null) continue;
                    check(order.firstSlot() >= 0 && order.firstSlot() < g.spawn().size(), "start index");
                    check(order.size() <= g.spawn().size() && (order.size() == 0 || order.size() >= 2),
                            "invalid wave strength");
                    if (!g.id().equals("scav1") && !g.id().equals("scav1b"))
                        check(order.size() < g.spawn().size(), "no spare approach");
                    if (order.size() == 0) continue;
                    if (g.delay() == 0) check(order.delay() == 0, "late opening");
                    else check(order.delay() >= last[z] + 80, "overlapping waves");
                    last[z] = order.delay();
                    sum[z] += order.size();
                    nonempty[z]++;
                }
                check(draw.get("scav1").size() == 3 && draw.get("scav1b").size() == 3, "barracks");
                int flags = 0;
                for (int z = 1; z <= 3; z++) {
                    if (sum[z] > (z == 1 ? 14 : z == 2 ? 16 : 10)) flags |= 1 << (z - 1);
                    totals.get(z - 1).add(sum[z]);
                    check(nonempty[z] == (z == 1 || (flags & 1 << (z - 1)) != 0 ? 4 : 3), "lane count");
                }
                if (odds == 0) check(flags == 0, "disabled surge");
                if (odds == 100) check(flags == 7, "forced surge");
                if (odds == 20) combinations.add(flags);
            }
        }
        check(combinations.size() == 8, "sector rolls must be independent");
        check(totals.get(0).equals(Set.of(10, 11, 12, 13, 14, 18)), "Z01 strengths");
        check(totals.get(1).equals(Set.of(12, 13, 14, 15, 16, 20, 21, 22, 23, 24)), "Z02 strengths");
        check(totals.get(2).equals(Set.of(6, 7, 8, 9, 10, 12, 13, 14, 15, 16)), "Z03 strengths");
    }
}
