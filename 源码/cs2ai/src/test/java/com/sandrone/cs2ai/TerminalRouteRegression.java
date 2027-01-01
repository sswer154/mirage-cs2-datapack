package com.sandrone.cs2ai;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/** Geometry, event and slot regressions run on both presets and an elevated origin. */
final class TerminalRouteRegression {
    private static void check(boolean ok, String error) { if (!ok) throw new AssertionError(error); }

    private static void assembly(TerminalSite.Group team) {
        var at = team.spawn().getFirst();
        var player = at.offset(40, 0, 64); // exactly on the fourth chunk, including translated sites
        var players = List.of(player);
        var used = new HashSet<BlockPos>();
        var route = team.paths().getFirst();
        for (int age : List.of(0, 30, 99)) {
            check(TerminalDeployment.choose(team, 0, players, false, used, p -> !p.equals(at), 4, false, age) == null
                    && used.isEmpty(), "cold assembly skipped the origin");
        }
        var full = TerminalDeployment.choose(team, 0, players, false, used, p -> true, 4, false, 50);
        check(full != null && full.at().equals(at) && full.path().equals(route), "assembly did not resume");

        used.clear();
        var late = TerminalDeployment.choose(team, 0, players, false, used, p -> !p.equals(at), 4, false, 100);
        check(late != null && !late.at().equals(at) && route.contains(late.at()), "assembly waited forever");
        used.clear();
        var back = TerminalDeployment.choose(team, 0, players, false, used, p -> !p.equals(at), 4, true, 0);
        check(late.equals(back), "a returning slot waited for the initial rollout");

        // At three chunks, the origin never ticks. Later posts are already
        // usable while the first reachable one is still coming online.
        java.util.function.Predicate<BlockPos> inRange = p -> (p.getZ() >> 4) >= (player.getZ() >> 4) - 3
                && Math.abs((p.getX() >> 4) - (player.getX() >> 4)) <= 3;
        used.clear();
        var first = TerminalDeployment.choose(team, 0, players, false, used, inRange, 3, false, 0);
        check(first != null && !first.at().equals(at) && !first.path().isEmpty(), "short radius lost the column");
        used.clear();
        var cold = TerminalDeployment.choose(team, 0, players, false, used,
                p -> inRange.test(p) && !p.equals(first.at()), 3, false, 20);
        check(cold == null && used.isEmpty(), "skipped the first reachable post");
        var warm = TerminalDeployment.choose(team, 0, players, false, used, inRange, 3, false, 40);
        check(first.equals(warm) && used.size() == 1, "assembly shifted on retry");
    }

    static void run(TerminalSite site, Map<String, TerminalSite.Group> groups, BlockPos offset) {
        for (var samples : List.of(List.of(1, 23, 24, 24, 47, 48, 51),
                List.of(23, 25, 47, 49, 50), List.of(23, 63, 64))) {
            var pumped = new java.util.ArrayList<Integer>();
            int done = 0;
            for (int age : samples) {
                done = TerminalGates.drainThrough(done, age, pumped::add);
                check(pumped.equals(age < 24 ? List.of() : age < 48 ? List.of(24) : List.of(24, 48))
                        && done == pumped.size() * 24, "missed or repeated drain step at " + age);
            }
        }
        for (int i = 0; i < 2; i++) {
            var door = site.point("d3").above(i);
            check(TerminalGates.reader(site, door) && TerminalGates.reader(site, door.west())
                    && TerminalGates.reader(site, site.point("reader").above(i))
                    && !TerminalGates.reader(site, door.east()), "D3 reader or leaf");
        }
        check(!TerminalGates.reader(site, site.point("d3").above(2))
                && !TerminalGates.reader(site, site.point("d3").west().above(2))
                && !TerminalGates.reader(site, site.point("reader").above(2)), "lintel must not authenticate");
        check(site.local(site.point("body")).equals(new BlockPos(765, 65, 261)), "A porch guaranteed key");
        var fronts = new HashSet<BlockPos>();
        for (int i = 1; i <= 10; i++) {
            String key = "locker" + i;
            var pos = site.point(key);
            var front = site.approach(key);
            boolean west = i <= 5;
            check(site.local(pos).equals(new BlockPos(west ? 754 : 759, 65, 269 + (i - 1) % 5))
                    && front.equals(west ? pos.east() : pos.west())
                    && !pos.above().equals(site.point("alpha1")), "facing banks " + key);
            check(fronts.add(front) && front.getY() == pos.getY() && front.distManhattan(pos) == 1
                    && TerminalGates.facesLocker(site, key, front.getBottomCenter())
                    && !TerminalGates.facesLocker(site, key, pos.offset(pos.subtract(front)).getBottomCenter()),
                    "locker rear exposed " + key);
        }
        check(site.fittings.containsKey("gear") && site.fittings.containsKey("card"), "missing cabinet or case");
        var hatch = site.point("heavy");
        int push = 0, plant = 0;
        for (int y = 64; y <= 70; y++) for (int z = 263; z <= 273; z++) {
            var at = new BlockPos(494, y, z).offset(offset);
            if (TerminalGates.push(hatch, at)) push++;
            if (TerminalGates.leaf(hatch, at)) plant++;
        }
        check(push == 45 && plant == 2, "hatch versus heavy gate");
        var deck = site.feet("exit");
        for (double x : new double[]{-2.5, -2.49, 2.49}) for (double z : new double[]{-2.5, 2.49}) {
            check(site.aboard(deck.add(x, -.25, z)) && site.aboard(deck.add(x, 1.99, z)), "green corner");
        }
        check(!site.aboard(deck.add(2.5, 0, 0)) && !site.aboard(deck.add(0, 0, -2.51))
                && !site.aboard(deck.add(0, 2, 0)) && !site.aboard(deck.add(0, -.26, 0))
                && !site.aboard(deck.add(-1, 0, 3)) && site.aboard(deck.add(-2.3, 0, 2.3)), "deck edge");
        check(site.dock(site.feet("ramp")) && !site.aboard(site.feet("ramp")) && !site.dock(deck), "ramp is not deck");
        check(!TerminalGates.pastCheckpoint(new Vec3(76.5, 65, 553.29))
                && TerminalGates.pastCheckpoint(new Vec3(76.5, 65, 554)), "door swing clearance");
        for (int x = 365; x <= 367; x++) for (int i = 0; i <= 6; i++) {
            for (int z : new int[]{251 + i, 273 - i}) {
                var tread = new BlockPos(x, 65 + Math.min(5, i), z).offset(offset).getBottomCenter();
                check(site.barbed(tread) && site.barbed(tread.add(0, -.5, 0)), "wire strip");
                if (i >= 4) check(!site.barbed(tread.add(0, -4, 0)), "wire under stairs");
                if (x == 366) for (int side : new int[]{-2, 2})
                    check(!site.barbed(tread.add(side, 0, 0)), "wire beside stairs");
            }
        }
        check(!site.barbed(new BlockPos(366, 70, 262).offset(offset).getBottomCenter()), "wire on bridge");
        var guard = groups.get("garrison7");
        var ahead = new BlockPos(226, 64, 648).offset(offset);
        for (int x : new int[]{176, 180, 184}) {
            var wait = new BlockPos(x, 64, 648).offset(offset);
            var taken = new HashSet<BlockPos>();
            for (int slot = 0; slot < 3; slot++) {
                for (int tick = 10; tick <= 180; tick += 10)
                    check(TerminalDeployment.choose(guard, slot, List.of(wait), false, taken) == null, "early guard");
                check(TerminalDeployment.choose(guard, slot, List.of(wait, ahead), false, taken) != null, "missing guard");
            }
        }
        for (var p : List.of("screening", "fuel", "pier", "armory", "armory_east", "north", "sheds")) {
            var g = groups.get(p);
            var bounds = TerminalRoutes.bounds(site, g);
            for (var path : g.paths()) check(path.stream().allMatch(at -> bounds.contains(at.getBottomCenter())), "path bounds " + p);
        }
        var fire = groups.get("screening");
        var post = TerminalRoutes.post(site, fire, fire.center());
        var outside = new BlockPos(770, 65, 209).offset(offset).getBottomCenter();
        check(post.sight().contains(outside) && !post.movement().contains(outside)
                && post.movement().contains(post.pursuit(fire.center().getBottomCenter(), outside)), "screening pursuit");
        var landing = new BlockPos(771, 68, 198).offset(offset).getBottomCenter();
        var step = post.limit(landing, new Vec3(.22, -.1, .7));
        check(post.movement().contains(landing.add(step)) && step.x == .22 && step.y == -.1
                && step.z > 0 && step.z < .2, "screening stair overrun");
        check(post.limit(landing.add(step), new Vec3(.15, 0, -.5)).z == -.5, "guard cannot return");
        var fuel = groups.get("fuel");
        var split = List.of(new BlockPos(267, 65, 150).offset(offset), new BlockPos(362, 65, 252).offset(offset));
        var stillLoading = new HashSet<BlockPos>();
        var foot = fuel.spawn().get(1);
        for (int i = 0; i < 6; i++) {
            check(TerminalDeployment.choose(fuel, 1, split, false, stillLoading, p -> !p.equals(foot), 4, false) == null,
                    "premature insertion past wire");
        }
        check(stillLoading.isEmpty(), "loading consumed fuel slot");
        var march = TerminalDeployment.choose(fuel, 1, split, false, stillLoading, p -> true, 4, false);
        check(march != null && march.at().equals(foot) && march.path().equals(fuel.paths().get(1)),
                "lost the approach while loading the origin");
        var away = TerminalDeployment.choose(fuel, 1, List.of(split.getFirst()), false, new HashSet<>(),
                p -> !p.equals(foot), 4, false);
        check(away != null && !away.at().equals(foot) && away.at().getY() == foot.getY(),
                "remote reinforcement waits for an untracked chunk");
        // The trailing player moves out of range as soon as the second
        // fighter re-enters. Its insertion must not rely on that player.
        var pump = new BlockPos(268, 65, 152).offset(offset);
        var rear = new BlockPos(275, 65, 171).offset(offset);
        var used = new HashSet<BlockPos>();
        for (var players : List.of(List.of(pump, rear), List.of(rear, pump))) {
            used.clear();
            for (int slot = 0; slot < 2; slot++) {
                var next = TerminalDeployment.choose(fuel, slot, players, false, used, p -> true, 4, true);
                check(next != null && Math.abs((next.at().getX() >> 4) - (pump.getX() >> 4)) < 4
                        && Math.abs((next.at().getZ() >> 4) - (pump.getZ() >> 4)) < 4
                        && players.stream().noneMatch(p -> p.distSqr(next.at()) <= 26 * 26),
                        "pump approach depending on the retreating player");
            }
            check(used.size() == 2, "duplicate tank slot after regroup");
        }
        used.clear();
        for (int slot = 0; slot < 2; slot++) {
            var candidate = TerminalDeployment.choose(fuel, slot, List.of(site.approach("drain")), false, used);
            check(candidate != null && !site.barbed(candidate.at().getBottomCenter()), "distant fuel deployment");
            var destination = fuel.paths().get(slot).getLast();
            var sector = TerminalRoutes.post(site, fuel, destination);
            var threshold = site.point("pump_gate").getBottomCenter().add(0, 0, -.6);
            var approach = new BlockPos(278, 66, 178).offset(offset).getBottomCenter();
            var report = threshold.add(1, 0, -1);
            check(sector.approachPump(approach, report) && sector.approachPump(approach, site.feet("drain"))
                    && sector.approachPump(new BlockPos(274, 65, 153).offset(offset).getBottomCenter(), report)
                    && !sector.approachPump(destination.getBottomCenter(), report)
                    && !sector.approachPump(threshold, report)
                    && !sector.approachPump(approach, foot.getBottomCenter())
                    && !sector.approachPump(approach, null) && !post.approachPump(approach, report),
                    "pump guard must leave the tank stair only for a remote pump report");
            var path = fuel.paths().get(slot).stream().map(BlockPos::getBottomCenter).toList();
            var road = new BlockPos(274, 65, 158).offset(offset).getBottomCenter();
            var sound = new RaidInvestigation();
            check(sound.offer(RaidInvestigation.Event.FIGHT, sector.pursuit(road, site.feet("drain")), 10)
                    && sector.approachPump(approach, sound.evidence(13))
                    && !sector.approachPump(approach, sound.evidence(1000)),
                    "pump noise must use outside cover only until it expires");
            int rejoin = sector.resumePumpRoute(road, path, 0);
            check(rejoin > 0 && path.get(rejoin).distanceToSqr(road) <= 16
                    && sector.resumePumpRoute(road, path, rejoin) == rejoin
                    && sector.resumePumpRoute(road, path, path.size()) == path.size()
                    && sector.resumePumpRoute(approach, path, 0) == 0
                    && post.resumePumpRoute(road, path, 0) == 0, "investigation rewound the tank route");
            for (var local : List.of(new BlockPos(322, 64, 217), new BlockPos(275, 66, 203), new BlockPos(350, 64, 226))) {
                Vec3 toe = local.offset(offset).getBottomCenter();
                Vec3 inland = sector.pursuit(road, toe);
                check(sector.sight().contains(toe) && sector.blocks(toe.x, toe.y, toe.z)
                        && !sector.blocks(inland.x, inland.y, inland.z), "stranded at the bank " + local);
            }
            var crest = new BlockPos(315, 68, 212).offset(offset).getBottomCenter().add(0, 0, .4);
            var along = sector.limit(crest, new Vec3(.1, -.2, .2));
            check(along.x == .1 && along.y == -.2 && along.z == 0, "shoved onto the bank");
            for (int x = 365; x <= 367; x++) {
                Vec3 lane = new BlockPos(x, 70, 261).offset(offset).getBottomCenter();
                check(!sector.blocks(lane.x, lane.y, lane.z), "closed pipe lane " + x);
            }
            var slide = sector.limit(threshold, new Vec3(.16, .25, .35));
            check(slide.x == .16 && slide.y == .25 && slide.z == 0, "pump entry by side step");
            for (var node : fuel.paths().get(slot)) {
                var pos = node.getBottomCenter();
                check(!sector.blocks(pos.x, pos.y, pos.z), "fuel path intersects building " + node);
            }
            for (var point : List.of(new BlockPos(267, 65, 149), new BlockPos(260, 63, 168),
                    new BlockPos(254, 63, 185))) {
                var pos = point.offset(offset).getBottomCenter();
                check(sector.blocks(pos.x, pos.y, pos.z)
                        && sector.pursuit(candidate.at().getBottomCenter(), pos).equals(destination.getBottomCenter()),
                        "fuel entered pump " + point);
            }
            var inside = site.feet("drain");
            check(sector.blocks(inside.x, inside.y, inside.z)
                    && sector.pursuit(candidate.at().getBottomCenter(), inside).equals(destination.getBottomCenter()),
                    "fuel patrol inside pump");
        }
        check(fuel.paths().get(1).stream().anyMatch(p -> site.local(p).getY() == 68
                && site.local(p).getX() < 280 && !site.barbed(p.getBottomCenter())), "plain tank landing");
        check(fuel.paths().get(0).stream().noneMatch(p -> site.barbed(p.getBottomCenter()))
                && fuel.paths().get(1).stream().filter(p -> site.barbed(p.getBottomCenter())).count() >= 10, "two approaches");
        var armory = groups.get("armory");
        check(armory.delay() < groups.get("armory_east").delay(), "armory cohorts");
        check(armory.paths().stream().filter(path -> path.contains(new BlockPos(724, 65, 230).offset(offset))).count() == 2,
                "breach and street approaches");
        var nearLockers = List.of(site.approach("locker10"));
        var reserved = new HashSet<BlockPos>();
        var flank = groups.get("armory_east");
        for (var team : List.of(armory, flank)) {
            assembly(team);
            for (int i = 0; i < 4; i++) {
                var origin = site.local(team.spawn().get(i));
                check(origin.getZ() < 220 && origin.getX() <= 736, "assembly behind the broken wall");
                var placement = TerminalDeployment.choose(team, i, nearLockers, false, reserved,
                        p -> site.local(p).getZ() >= 218, 2, false);
                check(placement != null && !TerminalDeployment.nearby(placement.at(), nearLockers, 26)
                        && team.paths().get(i).contains(placement.at())
                        && placement.path().getLast().equals(team.paths().get(i).getLast()), "armory simulation range");
            }
        }
        check(reserved.size() == 8, "armory fallback positions");
        for (var path : flank.paths()) {
            int vehicle = path.indexOf(new BlockPos(769, 65, 244).offset(offset));
            int corner = path.indexOf(new BlockPos(766, 65, 267).offset(offset));
            check(vehicle > 0 && corner > vehicle
                    && site.local(path.getLast()).distManhattan(new BlockPos(752, 65, 271)) <= 5,
                    "outer flank approaches C from the same road");
        }
        check(groups.get("north").spawn().size() == 4 && groups.get("sheds").spawn().size() == 4
                && !groups.containsKey("west") && !groups.containsKey("pier_end"), "duplicate flankers");
        var pier = groups.get("pier");
        check(pier.spawn().size() == 3, "pier slots");
        var first = TerminalDeployment.choose(pier, 0, List.of(new BlockPos(76, 65, 554).offset(offset)), false, new HashSet<>());
        var late = TerminalDeployment.choose(pier, 0, List.of(new BlockPos(177, 64, 648).offset(offset)), true, new HashSet<>());
        check(first != null && first.path().size() == 1 && late != null && site.local(late.at()).getX() > 205, "pier transfer");
        var entry = List.of(new BlockPos(76, 65, 554).offset(offset));
        var taken = new HashSet<BlockPos>();
        for (int i = 0; i < 3; i++) {
            check(TerminalDeployment.choose(pier, i, entry, false, taken, p -> false, 4, false) == null, "non-ticking actor");
            var ready = TerminalDeployment.choose(pier, i, entry, false, taken, p -> site.local(p).getZ() < 624, 4, false);
            check(ready != null && site.local(ready.path().getFirst()).getZ() < 624, "T5 simulation distance");
        }
        check(taken.size() == 3, "failed spawn consumed a reservation");
        search(site);
        signals();
    }

    private static void search(TerminalSite site) {
        for (int party = 1; party <= 3; party++) {
            var seen = new HashSet<Set<String>>();
            for (int i = 0; i < 5; i++) for (int j = 0; j < 4; j++) {
                final int first = i, second = j;
                var list = TerminalSearch.failures(party, n -> n == 5 ? first : second);
                check(list.size() == (party == 3 ? 2 : 1) && list.stream().distinct().count() == list.size()
                        && List.of("ep1", "ep2", "ep3", "ep4", "ep5").containsAll(list), "wrong fault pool");
                seen.add(Set.copyOf(list));
            }
            check(seen.size() == (party == 3 ? 10 : 5), "missing fault combination");
        }
        var notice = site.point("diagram");
        for (int i = 0; i <= 2; i++)
            check(TerminalBriefing.readable("diagram", notice, notice.above(i)), "unreadable pump board");
        check(!TerminalBriefing.readable("diagram", notice, site.point("ep1").above())
                && !TerminalBriefing.readable("note1", notice, notice.above(2)), "adjacent cabinet or wall read");
        check(TerminalBriefing.hint("diagram", true, true).contains("右键红灯")
                && TerminalBriefing.hint("diagram", true, false).contains("受伤"), "panel safety hint");
        for (int i = 1; i <= 10; i++) check(TerminalBriefing.location("ep" + i).startsWith("EP%02d ".formatted(i)), "EP labels");
        for (int percent : new int[]{0, 100}) {
            var search = new TerminalSearch(site.groups, percent, n -> 0);
            var spot = site.point("armory_a").getBottomCenter().add(.15, .5, -.2);
            search.fallen("screening", 1, spot);
            search.fallen("armory", 0, spot);
            check(search.drop() == null && !search.hasCard(), "off-squad drop");
            search.fallen("armory", 1, spot);
            check(!search.hasCard() && (percent == 0 ? search.drop() == null : BlockPos.containing(spot).equals(search.drop())), "unclaimed card");
            if (percent == 100) check(search.sprite().equals(spot.add(0, .48, 0)), "card buried in a stair");
            search.collect();
            search.fallen("armory", 1, spot);
            check(search.hasCard() && search.drop() == null, "second card");
        }
    }

    private static void signals() {
        for (var entry : Map.of("armory", new int[][]{{818,301},{782,294}}, "scav3", new int[][]{{753,263}},
                "siding", new int[][]{{781,388},{784,399},{877,393},{871,404}},
                "screening", new int[][]{{774,226},{790,189}}, "depots", new int[][]{{636,356}},
                "fuel", new int[][]{{267,150},{268,152}}, "fork", new int[][]{{362,298},{340,310},{247,464},{199,463}},
                "pier", new int[][]{{76,554}}).entrySet()) {
            for (var point : entry.getValue()) {
                var flags = new TerminalSignals();
                check(!flags.ready(entry.getKey(), 0), "unset " + entry.getKey());
                flags.visit(new Vec3(point[0] + .5, 65, point[1] + .5), 10);
                check(flags.ready(entry.getKey(), 10), "missed " + entry.getKey() + " at " + point[0] + "/" + point[1]);
            }
        }
        var flags = new TerminalSignals();
        for (var p : List.of(new Vec3(774.5, 65, 250.5), new Vec3(270.5, 65, 148.5),
                new Vec3(263.5, 65, 421.5), new Vec3(316.5, 65, 311.5), new Vec3(76.5, 65, 550.5),
                new Vec3(640.5, 65, 362.5))) flags.visit(p, 10);
        for (var id : List.of("siding", "screening", "scav4", "fuel", "fork", "pier", "garrison7", "admin"))
            check(!flags.ready(id, 20), "premature " + id);
        check(flags.ready("admin", TerminalSignals.ADMIN) && flags.ready("fuel", TerminalSignals.FUEL)
                && flags.ready("fork", TerminalSignals.YARD) && !flags.movePier(40000), "mission clock");
        flags.visit(new Vec3(76, 65, 555), 30);
        flags.visit(new Vec3(78, 65, 558), 300);
        check(!flags.movePier(1229) && flags.movePier(1230) && flags.ready("garrison7", 30), "pier event reset");
    }
}
