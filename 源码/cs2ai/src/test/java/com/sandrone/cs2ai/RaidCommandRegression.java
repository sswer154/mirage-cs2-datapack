package com.sandrone.cs2ai;

import java.util.UUID;
import net.minecraft.world.phys.Vec3;

final class RaidCommandRegression {
    private static final UUID A = new UUID(0, 1), B = new UUID(0, 2), C = new UUID(0, 3);
    private static final UUID WEDGE = new UUID(1, 1), SCOUT = new UUID(1, 2);
    private static final UUID FRONT = new UUID(2, 1), REAR = new UUID(2, 2);
    private static final Vec3 EDGE = new Vec3(15, 68, -7);
    private static final Vec3 OTHER = new Vec3(-12, 68, 8);

    static void verify() {
        memory();
        movement();
        cover();
        focus();
        directives();
        var board = new RaidOrders();
        board.report(A, EDGE, 20);
        board.command(WEDGE, A, Vec3.ZERO, 20);
        check(board.pin(FRONT, A, 39), "old pair pins A");
        board.report(B, OTHER, 40, SCOUT, false, true, false);
        board.command(WEDGE, B, Vec3.ZERO, 40);
        check(!board.pin(FRONT, A, 40) && board.pin(REAR, B, 40), "new focus releases stale pin");
        System.out.println("RaidCommandRegression passed (per-target memory, peeks, threats, orders and expiry)");
    }

    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }

    private static void memory() {
        var board = new RaidOrders();
        board.report(A, EDGE, 10, SCOUT, false, false, false);
        board.heardShot(A, OTHER, 30);
        board.report(B, OTHER, 220, WEDGE, false, false, true);
        board.report(A, OTHER, 9, WEDGE, true, true, true);
        var a = board.recentIntel(A, 250);
        check(a != null && a.point().equals(EDGE) && a.tick() == 10 && a.observer().equals(SCOUT),
                "Wedge still searches A's observation after 240 ticks, ignoring B and a late report");
        check(board.recentIntel(B, 250).point().equals(OTHER) && board.recentIntel(C, 250) == null,
                "distinct contacts, never borrow another player's sighting");
        check(!board.reloading(A, 10) && board.recentIntel(A, 9) == null, "no future or stale observations");
        check(board.recentIntel(A, 270) != null && board.recentIntel(A, 271) == null,
                "bounded target intel lifetime");
        check(board.reloading(B, 235) && !board.reloading(B, 236), "short observed reload window");
        board.report(B, OTHER, 237, SCOUT, false, false, true);
        board.report(B, OTHER, 238, SCOUT, false, false, false);
        check(!board.reloading(B, 238), "a fresh view cancels an interrupted reload");
        check(new RaidOrders().recentIntel(B, 238) == null, "no intel across zone boards");
        board.forget(B);
        check(board.recentIntel(B, 239) == null, "down or disconnect purges a player's record");
    }

    private static void movement() {
        var board = new RaidOrders();
        board.report(A, EDGE, 5);
        board.report(A, EDGE.add(.25, .5, 0), 6);
        check(board.recentIntel(A, 6).motion().equals(new Vec3(.25, 0, 0)), "horizontal observed step");
        board.report(A, OTHER, 7);
        check(board.recentIntel(A, 7).motion().equals(Vec3.ZERO), "teleport cannot create a prediction");
        board.report(A, OTHER.add(.1, 0, 0), 10);
        check(board.recentIntel(A, 10).motion().equals(Vec3.ZERO), "gaps cannot supply hidden velocity");
    }

    private static void cover() {
        var board = new RaidOrders();
        for (int t = 1; t <= 30; ++t) {
            board.report(A, EDGE, t, WEDGE, false, false, false);
            board.report(A, EDGE, t, SCOUT, false, false, false);
        }
        check(!board.repeatedCover(A, EDGE, 30), "same-frame observers and continuous exposure are not peeks");
        board.report(A, EDGE, 34, SCOUT, false, false, false);
        board.occluded(A, SCOUT, 35);
        check(!board.repeatedCover(A, EDGE, 34), "ignore a brief visibility flicker");
        board.report(A, EDGE.add(.5, 0, 0), 40);
        check(board.repeatedCover(A, EDGE, 40) && !board.repeatedCover(B, EDGE, 40)
                && !board.repeatedCover(A, OTHER, 40), "peek attributed to one player and one location");
        board.report(A, EDGE, 41);
        check(board.repeatedCover(A, EDGE, 140) && !board.repeatedCover(A, EDGE, 141),
                "remaining visible does not renew a peek");
        board.report(A, EDGE, 160);
        check(!board.repeatedCover(A, EDGE, 160), "long absence starts a new track");
        board.report(A, EDGE.add(0, 2, 0), 170);
        check(!board.repeatedCover(A, EDGE, 170), "another deck cannot create a peek");
        board.report(A, EDGE, 180, SCOUT, false, false, false);
        board.report(A, EDGE, 190, SCOUT, false, false, false);
        check(!board.repeatedCover(A, EDGE, 190), "a blind observer or skipped scans are not proof of cover");
        board.occluded(A, WEDGE, 191);
        board.report(A, EDGE, 196, SCOUT, false, false, false);
        check(!board.repeatedCover(A, EDGE, 196), "an unrelated observer cannot create a peek");
        board.occluded(A, SCOUT, 197);
        board.report(A, EDGE, 197, WEDGE, false, false, false);
        board.report(A, EDGE, 204, WEDGE, false, false, false);
        check(!board.repeatedCover(A, EDGE, 204), "a teammate still seeing cancels the loss");
        board.occluded(A, WEDGE, 205);
        board.report(A, EDGE, 210);
        check(board.repeatedCover(A, EDGE, 210), "real occlusion followed by a peek");
        board.report(A, OTHER, 211);
        check(!board.repeatedCover(A, EDGE, 211), "moving out of the area invalidates the old cover");
        board.report(A, OTHER, 220);
        board.forget(A);
        check(!board.repeatedCover(A, OTHER, 220), "down erases the remembered angle");
    }

    private static void focus() {
        var board = new RaidOrders();
        board.report(A, EDGE, 30, SCOUT, false, false, false);
        board.report(B, EDGE.add(1, 0, 0), 30, WEDGE, false, false, false);
        board.report(C, OTHER, 30, SCOUT, false, false, false);
        board.command(WEDGE, A, Vec3.ZERO, 30);
        check(C.equals(board.focus(30)), "prefer isolated contact");
        board.report(A, EDGE, 31, SCOUT, true, false, false);
        board.command(WEDGE, A, Vec3.ZERO, 31);
        check(C.equals(board.focus(31)), "avoid focus thrashing within the command interval");
        board.report(A, EDGE, 50, SCOUT, true, false, false);
        board.report(B, EDGE.add(1, 0, 0), 50, WEDGE, false, false, false);
        board.report(C, OTHER, 50, SCOUT, false, false, true);
        board.command(WEDGE, B, Vec3.ZERO, 50);
        check(A.equals(board.focus(50)), "visually identified sniper outranks an isolated reloader");
        board.report(C, OTHER, 70, SCOUT, true, false, false);
        board.report(B, EDGE, 70, WEDGE, false, true, false);
        board.command(WEDGE, C, Vec3.ZERO, 70);
        check(B.equals(board.focus(70)), "interrupt rescue in preference to an isolated sniper");
        board.report(C, OTHER, 90, SCOUT, true, false, false);
        board.command(WEDGE, C, Vec3.ZERO, 90);
        check(C.equals(board.focus(90)), "rescue is time-limited evidence");
        board.report(A, EDGE, 125);
        board.command(WEDGE, A, Vec3.ZERO, 125);
        check(A.equals(board.focus(125)), "sighting retained for search cannot direct fresh focus");
        board.forget(A);
        check(board.focus(126) == null, "losing a player clears their order immediately");
        board.command(WEDGE, A, Vec3.ZERO, 127);
        check(board.focus(127) == null, "no order from an absent sighting");

        board.report(A, EDGE, 200, SCOUT, true, false, false);
        board.command(WEDGE, A, Vec3.ZERO, 200);
        board.report(B, OTHER, 212);
        board.command(WEDGE, B, Vec3.ZERO, 212);
        check(A.equals(board.focus(259)) && board.focus(260) == null,
                "another contact cannot prolong an order against an unseen target");
    }

    private static void directives() {
        var board = new RaidOrders();
        var search = RaidPairs.Duty.SEARCH;
        var hold = RaidPairs.Duty.HOLD;
        board.report(A, EDGE, 10);
        check(board.directive(FRONT, A, search, 10) == RaidOrders.Directive.NONE, "no commander");
        board.command(WEDGE, A, Vec3.ZERO, 10);
        check(board.directive(FRONT, A, hold, 10) == RaidOrders.Directive.PIN
                && board.directive(FRONT, A, search, 10) == RaidOrders.Directive.PIN,
                "front pair engages");
        check(board.directive(REAR, A, hold, 11) == RaidOrders.Directive.BLOCK
                && board.directive(REAR, A, search, 11) == RaidOrders.Directive.FLANK,
                "second pair controls exit and circles");
        check(board.directive(REAR, B, hold, 12) == RaidOrders.Directive.NONE, "do not direct the wrong contact");
        check(board.directive(FRONT, B, search, 12) == RaidOrders.Directive.NONE
                && board.directive(FRONT, A, hold, 12) == RaidOrders.Directive.PIN,
                "front searcher switching to a close threat does not inherit the partner's pin");
        board.report(A, EDGE, 12, SCOUT, false, false, true);
        check(board.directive(FRONT, A, search, 12) == RaidOrders.Directive.FLANK
                && board.directive(FRONT, A, hold, 12) == RaidOrders.Directive.BLOCK,
                "observed reload opens a coordinated push");
        board.occluded(A, SCOUT, 13);
        board.report(A, EDGE, 18);
        check(board.directive(FRONT, A, hold, 18) == RaidOrders.Directive.BLOCK, "counter repeated use of an angle");
        board.withdraw(19);
        check(board.directive(REAR, A, search, 20) == RaidOrders.Directive.PIN, "withdrawal has priority");
        check(board.directive(REAR, A, search, 70) == RaidOrders.Directive.NONE, "order timeout");
        board.report(A, EDGE, 80);
        board.command(WEDGE, A, Vec3.ZERO, 80);
        board.withdraw(80);
        board.forget(WEDGE);
        check(board.focus(81) == null && board.directive(FRONT, A, search, 81) == RaidOrders.Directive.NONE,
                "commander death returns pairs to autonomy");
    }
}
