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

    private static AimEscalation headAim(boolean icebreaker) {
        var aim = new AimEscalation();
        var player = new Object();
        for (int t = 0; t <= 40; t++) aim.tick(player, t, true, true, 5, icebreaker);
        check(aim.ready(40) && aim.stage() == AimEscalation.Stage.HEAD, "Wedge reached level four");
        return aim;
    }

    private static void wedgeHandoff() {
        var aim = headAim(true);
        var tactics = new RaidTactics();
        tactics.beginHide(41, 26);
        check(!tactics.beginSlide(41, BotRole.BLACK_DIV_ELITE, aim.stage()), "elite waits");
        check(!tactics.beginSlide(41, BotRole.WEDGE, AimEscalation.Stage.CHEST), "level three waits");
        check(tactics.beginSlide(41, BotRole.WEDGE, aim.stage()) && tactics.phase().equals("SLIDE"),
                "level four exits hide immediately");
        tactics.beginPeek(46, 18, 5);
        check(tactics.phase().equals("PEEK"), "peek on arrival");
        int progress = aim.progress();
        check(aim.releaseTarget(true, true, false, false), "down during combat");
        tactics.beginReturn(50, true);
        check(tactics.phase().equals("RETURN"), "cut short the active peek");
        tactics.beginHide(55, 16);
        var next = new Object();
        for (int t = 50; t < 90; t++) {
            aim.tick(t < 65 ? null : next, t, false, true, 8, true);
            check(!aim.ready(t) && aim.stage() == AimEscalation.Stage.HEAD && aim.progress() == progress,
                    "neither waiting nor an ally report spends the switch buffer");
            check(!tactics.beginSlide(t, BotRole.WEDGE, aim.stage()), "forced hide includes tick 39");
        }
        check(tactics.beginSlide(90, BotRole.WEDGE, aim.stage()), "forced hide expires at 40 ticks");
        aim.tick(next, 90, true, true, 8, true);
        check(aim.stage() == AimEscalation.Stage.HEAD && aim.ready(90) && aim.turnFraction(90) == 1,
                "level four resumes on first confirmed contact after forced retreat");

        // The earlier exploration rules still spend the entire switch buffer.
        var legacy = headAim(false);
        check(legacy.releaseTarget(true, true, false, false), "legacy transfer");
        float facing = 0;
        for (int t = 90; t <= 95; t++) {
            legacy.tick(next, t, true, true, 8);
            facing += (180 - facing) * legacy.turnFraction(t);
            check(Math.abs(facing - (t - 89) * 30) < .001, "turn toward the next player over the buffer");
            check(legacy.stage() == AimEscalation.Stage.HEAD && legacy.ready(t) == (t == 95),
                    "new contact keeps HEAD and pays exactly five ticks");
        }
        for (int cause = 0; cause < 4; cause++) {
            var lost = headAim(true);
            check(!lost.releaseTarget(cause != 0, cause != 1, cause == 2, cause == 3),
                    "ordinary loss, distance, blindness/gas and HE override handoff");
            check(lost.stage() == AimEscalation.Stage.ACQUIRING && lost.progress() == 0,
                    "interruption clears aim");
        }
        check(aim.releaseTarget(true, true, false, false), "second down");
        aim.reset();
        aim.tick(new Object(), 130, true, true, 8, true);
        check(aim.stage() == AimEscalation.Stage.AIR && aim.progress() == 76 && !aim.ready(130),
                "interruption while waiting clears retained aim and switch buffer");

        for (int samples : new int[]{1, 4, 5, 13, 25}) {
            var level = new AimEscalation();
            var old = new Object();
            for (int t = 0; t < samples; t++) level.tick(old, t, true, true, 8, true);
            check(level.releaseTarget(true, true, false, false), "Wedge retains a confirmed stage");
            int retained = level.progress();
            for (int t = 35; t < 75; t++) level.tick(next, t, false, true, 8, true);
            check(level.progress() == retained && !level.ready(74), "reports cannot advance retained progress");
            level.tick(next, 75, true, true, 8, true);
            check(level.ready(75) == (samples >= 4), "first observation can reach or inherit level two " + samples);
            if (samples == 1) {
                check(level.stage() == AimEscalation.Stage.AIR && level.turnFraction(75) < 1, "low stage keeps reaction");
                for (int t = 76; t <= 78; t++) level.tick(next, t, true, true, 8, true);
                check(level.stage() == AimEscalation.Stage.LIMB && level.ready(78),
                        "upgrade during reaction cancels remaining wait");
            }
        }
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

    private static void icebreakerOrders() {
        UUID a = new UUID(0, 1), b = new UUID(0, 2), c = new UUID(0, 3), d = new UUID(0, 4);
        var board = new RaidOrders();
        var lanes = new UUID[]{a, b, c, d};
        var counts = new int[4];
        var times = new java.util.ArrayDeque<Integer>();
        int last = -10;
        for (int now = 0; now < 400; now++) {
            for (int i = 0; i < 4; i++) {
                if (!board.permit(lanes[i], lanes[i], now, false)) continue;
                board.fired(lanes[i], lanes[i], now, 5, false);
                check(now - last >= 2, "no simultaneous shots");
                last = now;
                counts[i]++;
                while (!times.isEmpty() && now - times.getFirst() >= 20) times.removeFirst();
                times.addLast(now);
                check(times.size() <= 8, "rolling cap");
            }
        }
        for (int count : counts) check(count >= 35, "no lane starvation");
        var fire = new RaidOrders();
        check(fire.permit(a,a,0,false), "trigger rejected by weapon");
        check(fire.permit(b,b,0,false), "failed attempt does not spend slot");
        fire.fired(b,b,0,5,false);
        check(!fire.permit(b,c,2,false), "partners still share gap");
        check(fire.permit(a,a,2,false), "next group");
        fire.fired(a,a,2,5,false);
        check(fire.permit(d,d,2,true), "Wedge separate");
        fire.fired(d,d,2,3,true);
        check(!fire.permit(d,d,3,true), "Wedge cooldown");
        check(new RaidOrders().permit(a,b,1,false), "other zone");
        board.report(a, Vec3.ZERO, 50);
        board.report(b, new Vec3(1, 0, 1), 50);
        board.report(c, new Vec3(10, 0, 0), 50);
        board.command(d, a, Vec3.ZERO, 50);
        check(board.clustered(a, 50) && board.focus(50).equals(c), "focus isolated contact");
        check(board.pin(a, c, 50) && !board.pin(b, c, 50), "pin and circle");
        check(!board.pin(a, b, 64), "switching targets releases this member from the pin");
        check(board.pin(b, c, 65), "replace lost front");
        var safer = new RaidOrders();
        safer.attacked(a, 100);
        check(safer.retaliate(a, 459) && !safer.retaliate(a, 460)
                && !safer.retaliate(b, 100) && !board.retaliate(a, 100), "bounded zone retaliation");
        safer.attacked(a, 240);
        safer.heardShot(a, Vec3.ZERO, 590);
        check(safer.retaliate(a, 599) && !safer.retaliate(a, 600)
                && !safer.retaliate(b, 599) && !board.retaliate(a, 599),
                "only damage refreshes the victim zone's 360 ticks");
        for (var role : BotRole.values()) {
            check(RaidCombat.hearingRange(role, Cs2Ai.NoiseKind.STEP, true) == 0, role + " silent crouch");
            check(RaidCombat.hearingRange(role, Cs2Ai.NoiseKind.STEP, false) == role.stepHear, role + " footstep");
            check(RaidCombat.hearingRange(role, Cs2Ai.NoiseKind.STEP, false, true) == 0,
                    role + " silent walking does not alert a raid");
            for (var action : BotSteps.Action.values()) {
                boolean cue = switch (action) {
                    case JUMP, LANDING, PRONE_DOWN, PRONE_UP -> true;
                    default -> false;
                };
                check(action.kind().footstep() && RaidCombat.hearingRange(role, action.kind(), false, true)
                        == (cue ? role.stepHear : 0), role + " distinct footstep action " + action);
            }
            check(RaidCombat.hearingRange(role, Cs2Ai.NoiseKind.SHOT, false, true) == role.gunshotHear,
                    role + " no silent gunshots");
            check(RaidCombat.hearingRange(role, Cs2Ai.NoiseKind.SHOT, true) == role.gunshotHear, role + " shot");
            for (var blast : java.util.List.of(Cs2Ai.NoiseKind.EXPLOSION, Cs2Ai.NoiseKind.VANILLA_EXPLOSION))
                check(RaidCombat.hearingRange(role, blast, false) == role.gunshotHear + 10, role + " blast");
            check(RaidCombat.hearingRange(role, Cs2Ai.NoiseKind.DOOR, false) <= 18, role + " door");
        }
        check(BotRole.ROGUE.visionRange < BotRole.KNIGHT.visionRange
                && BotRole.KNIGHT.visionRange < BotRole.BLACK_DIV.visionRange
                && BotRole.BLACK_DIV.visionRange < BotRole.BLACK_DIV_ELITE.visionRange
                && BotRole.BLACK_DIV_ELITE.visionRange < BotRole.WEDGE.visionRange, "tiered vision range");
        check(BotRole.BLACK_DIV.gunshotHear > BotRole.KNIGHT.gunshotHear
                && BotRole.KNIGHT.gunshotHear > BotRole.ROGUE.gunshotHear, "tiered hearing range");
        check(BotRole.BLACK_DIV.darkImmune && BotRole.BLACK_DIV_ELITE.darkImmune && BotRole.WEDGE.darkImmune
                && !BotRole.ROGUE.darkImmune && !BotRole.KNIGHT.darkImmune, "blackfox night-vision immunity");
        check(RaidCombat.sightStep(BotRole.BLACK_DIV, 36, false, false, false, 0) == 1.0, "close instant spot");
        check(RaidCombat.sightStep(BotRole.BLACK_DIV, 400, true, false, false, 15) < 0, "no eyes behind head");
        check(RaidCombat.sightStep(BotRole.BLACK_DIV, 400, true, true, false, 0)
                == RaidCombat.sightStep(BotRole.BLACK_DIV, 400, true, true, false, 15), "blackfox ignores darkness");
        check(RaidCombat.sightStep(BotRole.ROGUE, 400, true, true, false, 0)
                < RaidCombat.sightStep(BotRole.ROGUE, 400, true, true, false, 15), "rogue slowed in darkness");
        safer.forget(a);
        check(!safer.retaliate(a, 599), "down clears shared retaliation");
        check(!safer.loss(Vec3.ZERO, 1) && safer.loss(new Vec3(6, 0, 0), 200), "repeat casualty");
        check(safer.dangerous(Vec3.ZERO, 399) && !safer.dangerous(Vec3.ZERO, 400), "danger expires");
        check(!safer.loss(Vec3.ZERO, 400), "old loss does not retrigger");
        safer.report(a, Vec3.ZERO, 30);
        safer.report(b, new Vec3(1, 0, 0), 31);
        safer.report(c, new Vec3(15, 0, 0), 33);
        safer.report(d, new Vec3(25, 0, 0), 32);
        check(new Vec3(15, 0, 0).equals(safer.recentIntel(193)) && safer.recentIntel(194) == null,
                "newest squad sighting expires after eight seconds");
        safer.command(b, a, new Vec3(24, 0, 0), 33);
        check(safer.focus(33).equals(c), "newest isolated first");
        safer.report(c, new Vec3(15, 0, 0), 53);
        safer.report(d, new Vec3(25, 0, 0), 53);
        safer.command(b, a, new Vec3(24, 0, 0), 53);
        check(safer.focus(53).equals(d), "nearest isolated tie");
        check(safer.permit(a, a, 70, false), "paired before shot");
        safer.disband(a);
        safer.fired(a, a, 70, 5, false);
        check(!safer.permit(b, b, 71, false) && safer.permit(b, b, 72, false), "late shot still counts");
        safer.disband(b);
        var throwing = new RaidThrow();
        throwing.observe(a, Vec3.ZERO, new Vec3(0,0,1), 1.62, 10);
        throwing.observe(a, new Vec3(.25,0,0), new Vec3(0,0,1), 1.62, 11);
        check(throwing.fresh(a,31) && !throwing.fresh(a,32) && !throwing.fresh(b,11), "throw sight expiry");
        check(throwing.lead(11, 20, p -> true).x == 5.25 && throwing.lead(11, 80, p -> true).x == 6.25
                && throwing.lead(11, 80, p -> p.x <= 2).x == 2, "fuse, max lead, blocked passage");
        var bend = new net.minecraft.world.phys.AABB(100, 36, -134, 151, 40, -86);
        for (int side : new int[]{-1, 1}) {
            int entry = RaidZones.bendStep(bend, new Vec3(125 + side * 16, 36, -92), 0);
            int cross = RaidZones.bendStep(bend, new Vec3(125, 36, -116), entry);
            check(entry == side && cross == 2 * side, "translated B1 crossing");
            check(RaidZones.bendStep(bend, new Vec3(125, 44, -116), entry) == entry, "helipad excluded");
            check(RaidZones.bendStep(bend, new Vec3(125 - side * 16, 40, -87), entry) == 0, "shortcut rejected");
            check(RaidZones.bendStep(bend, new Vec3(125 + side * 16, 40, -87), cross) == 0, "turn back");
            check(RaidZones.bendStep(bend, new Vec3(125 - side * 16, 40, -87), cross) == 3, "opposite exit");
        }
        board.withdraw(66);
        check(board.covering(67) && !board.covering(106), "withdrawal cover");
        check(!board.clustered(a, 76) && board.focus(110) == null, "orders expire");
        board.forget(d);
        check(!board.covering(70) && board.focus(70) == null, "commander removed");
        board.heardShot(a, Vec3.ZERO, 10);
        board.heardShot(a, Vec3.ZERO, 10);
        board.heardShot(a, Vec3.ZERO, 15);
        check(!board.fortified(a, Vec3.ZERO, 15), "same volley deduplicated");
        board.heardShot(a, Vec3.ZERO, 20);
        check(board.fortified(a, Vec3.ZERO, 20) && !board.fortified(a, Vec3.ZERO, 80), "firing position memory");
        check(!board.fortified(a, new Vec3(10, 0, 0), 22), "memory location");
        for (int tick : new int[]{100,185,196,202}) board.heardShot(b, Vec3.ZERO, tick);
        check(board.fortified(b, Vec3.ZERO, 202), "fourth shot retains the last three");
        for (int tick = 207; tick < 605; tick += 5) {
            board.heardShot(b, Vec3.ZERO, tick);
            check(board.fortified(b, Vec3.ZERO, tick), "continuous fire across windows");
        }
        board.heardShot(b, new Vec3(10,0,0), 620);
        check(!board.fortified(b, new Vec3(10,0,0), 620), "moved to a new position");
        var area = new net.minecraft.world.phys.AABB(0, 0, 0, 10, 6, 10);
        var edge = RaidCombat.edge(area, new Vec3(2, 1, 2), new Vec3(-4, 13, 20));
        check(area.contains(edge) && edge.equals(new Vec3(.5, 1, 9.5)), "pursuit stays inside");
        check(!RaidCombat.canRetaliate(null, 1) && RaidCombat.canRetaliate(120, 119)
                && !RaidCombat.canRetaliate(120, 120), "only current aggressors");
    }

    public static void main(String[] args) {
        icebreakerOrders();
        RaidContactsRegression.verify();
        RaidPerceptionRegression.verify();
        RaidCommandRegression.verify();
        RaidBudgetRegression.verify();
        RaidManeuverRegression.verify();
        RaidInvestigationRegression.verify();
        RaidPairsRegression.verify();
        RaidViewpointRegression.verify();
        RaidExitPredictionRegression.verify();
        RaidRoamRegression.verify();
        cadence();
        wedgeHandoff();
        stagger();
        flankAndUtility();
        System.out.println("Raid tactics regression passed");
    }
}
