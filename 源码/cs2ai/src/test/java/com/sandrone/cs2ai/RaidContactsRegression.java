package com.sandrone.cs2ai;

import java.util.UUID;
import net.minecraft.world.phys.Vec3;

final class RaidContactsRegression {
    private static void check(boolean pass, String msg) {
        if (!pass) throw new AssertionError(msg);
    }

    static void verify() {
        var a = new UUID(1, 0);
        var b = new UUID(2, 0);
        var scout = new UUID(3, 0);
        var peer = new UUID(4, 0);
        var left = new Vec3(12, 20, 1);
        var right = new Vec3(-20, 20, 0);
        var local = new RaidContacts();
        var other = new RaidContacts();
        var board = new RaidOrders();
        local.see(a, left, 2, scout, 1, true);
        var a3 = local.see(a, left.add(.25, 0, 0), 3, scout, 8, true);
        check(other.receive(a3.relayed(), 4) && other.sight(a) == null, "reports cannot authorize sight");
        check(local.recentZoneSight(a, 62) && !local.recentZoneSight(a, 63)
                && !local.recentZoneSight(b, 4) && !other.recentZoneSight(a, 4),
                "60 ticks only for the observing unit and the witnessed player");
        var heard = other.search(a, 4, 400, null);
        check(heard.player().equals(a) && heard.observer().equals(scout) && heard.tick() == 3
                && heard.parts() == 8 && heard.point().equals(a3.point()) && heard.motion().x == .25,
                "report keeps identity, timestamp, location, parts and motion");
        check(!other.receive(a3.relayed(), 5) && !other.receive(a3, 5), "no duplicate or fake sight");
        check(!other.receive(RaidContacts.Fix.signal(b, right, 6, peer, RaidContacts.Source.HIT), 5),
                "future alert");
        local.see(b, right, 20, scout, 2, true);
        board.report(b, right, 213, peer, false, false, false);
        check(local.search(a, 214, 900, board) == a3, "B cannot redirect A, even beyond 160 ticks");
        board.report(a, left, 9, peer, false, false, false);
        var latest = local.search(a, 245, 1100, board);
        check(latest.point().equals(left) && latest.tick() == 9 && latest.observer().equals(peer)
                && latest.source() == RaidContacts.Source.REPORT, "use A's more recent squad record");
        check(local.receive(RaidContacts.Fix.signal(b, right, 230, peer, RaidContacts.Source.SOUND), 246)
                && local.sweep(latest, 246).equals(Vec3.ZERO), "B sound independent");
        check(local.receive(RaidContacts.Fix.signal(a, left.add(0, 0, 4), 244, peer, RaidContacts.Source.SOUND), 246)
                && local.sweep(latest, 246).z == 4 && local.search(a, 246, 1100, board).point().equals(left),
                "sound suggests direction but cannot relocate last sight");
        check(!local.receive(RaidContacts.Fix.signal(a, right, 244, peer, RaidContacts.Source.SOUND), 247)
                && !local.receive(RaidContacts.Fix.signal(a, right, 243, scout, RaidContacts.Source.SOUND), 247),
                "duplicate radio and out-of-order sound cannot relocate the sweep");
        check(local.sweep(latest, 405).equals(Vec3.ZERO) && other.search(a, 405, 400, null) == null,
                "expired sound and report");
        var jumped = local.see(a, right, 406, scout, 3, true);
        check(jumped.motion().equals(Vec3.ZERO) && local.see(a, left, 407, scout, 3, false).motion().equals(Vec3.ZERO),
                "no extrapolation after gap or teleport");
        check(RaidCombat.impact(left, new Vec3(2, -1, 0), null).equals(left.add(-6, 0, 0))
                && RaidCombat.impact(left, null, right).equals(right)
                && RaidCombat.impact(left, null, null).equals(left), "impact uses approach, blast, or victim");
        check(local.receive(RaidContacts.Fix.signal(a, left, 408, peer, RaidContacts.Source.SOUND), 408),
                "simultaneous sound");
        check(local.receive(RaidContacts.Fix.signal(a, right, 408, peer, RaidContacts.Source.HIT), 408)
                && local.search(a, 409, 1100, board).point().equals(left), "delayed hit is not a sighting");
        check(local.recentZoneSight(a, 465) && !local.recentZoneSight(a, 466)
                && !other.recentZoneSight(a, 408), "outside sight, sound and hit cannot renew personal contact");
        other.see(b, right, 408, peer, 2, false);
        check(!other.recentZoneSight(b, 408), "outside sight alone cannot start a window");
        local.see(b, right, 408, scout, 2, true);
        local.forget(a);
        board.forget(a);
        check(local.search(a, 408, 1100, board) == null && local.sight(b) != null
                && !local.recentZoneSight(a, 409) && local.recentZoneSight(b, 409), "player removal is scoped");
        local.clear();
        check(local.sight(b) == null && !local.recentZoneSight(b, 409), "reset for next round");
    }
}
