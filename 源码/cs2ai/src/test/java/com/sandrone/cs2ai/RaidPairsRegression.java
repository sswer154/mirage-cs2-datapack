package com.sandrone.cs2ai;

import java.util.List;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;
import static com.sandrone.cs2ai.BotRole.*;
import static com.sandrone.cs2ai.RaidPairs.Duty.*;

final class RaidPairsRegression {
    private static void check(boolean ok, String why) {
        if (!ok) throw new AssertionError(why);
    }

    private static RaidPairs.Member unit(int n, BotRole role, int x) {
        return new RaidPairs.Member(new UUID(1, n), role, new Vec3(x, 72, -64));
    }

    static void verify() {
        var a = unit(1, BLACK_DIV, 0);
        var b = unit(2, BLACK_DIV, 12);
        var c = unit(3, BLACK_DIV_ELITE, 3);
        var d = unit(4, BLACK_DIV, 16);
        var e = unit(5, BLACK_DIV, 25);
        var f = unit(6, BLACK_DIV, 0);
        var team = new RaidPairs();
        team.form("hall", List.of(a, b, c, d, e, unit(7, WEDGE, 0), unit(8, KNIGHT, 2), unit(9, ROGUE, 6)));
        team.form("deck", List.of(f));
        for (int id = 7; id <= 9; id++) check(team.duty(new UUID(1, id)) == NONE, "independent role");
        var roster = List.of(a, b, c, d, e, f);
        check(team.partners(a.id(), c.id()) && team.partners(c.id(), a.id()), "nearest pair");
        check(team.duty(a.id()) == SEARCH && team.duty(c.id()) == HOLD, "complementary roles");
        check(team.partners(b.id(), d.id()) && team.duty(b.id()) == SEARCH
                && team.duty(d.id()) == HOLD, "second pair");
        check(team.duty(e.id()) == SEARCH && team.duty(f.id()) == SEARCH
                && !team.partners(e.id(), f.id()), "odd members cannot cross zones");
        team.leave(a.id());
        team.leave(a.id());
        team.repair("hall", roster, (x, y) -> x.home().distanceTo(y.home()));
        check(team.duty(a.id()) == NONE && team.partners(c.id(), e.id()) && team.partners(b.id(), d.id()),
                "repair only broken pair");
        team.leave(b.id());
        check(team.duty(d.id()) == SEARCH, "surviving guard takes over");
        team.leave(c.id());
        team.repair("hall", roster, (x, y) -> 1);
        check(team.partners(e.id(), d.id()) && team.duty(e.id()) != team.duty(d.id()), "regroup survivors");
        team.leave(e.id());
        team.leave(d.id());
        team.leave(f.id());
        for (int id = 1; id <= 6; id++) check(team.duty(new UUID(1, id)) == NONE, "cleanup");
        check(new RaidPairs().duty(a.id()) == NONE, "separate raid");
        var budget = new int[1];
        new RaidPairs().form("zone", roster, (x, y) -> {
            if (x == a) budget[0]++;
            return 1 + x.home().distanceToSqr(y.home());
        });
        check(budget[0] == 3, "only three nearby routes probed for the first member");
        var deck = new RaidPairs();
        var above = new RaidPairs.Member(e.id(), BLACK_DIV, a.home().add(0, 4, 0));
        deck.form("hall", List.of(a, above, b, c), (x, y) -> y == c ? 125 : 15);
        check(deck.partners(a.id(), b.id()), "same deck and supporting lane first");
        check(!deck.handoff(a.id(), 5, id -> false), "no handoff without a firing lane");
        check(deck.handoff(a.id(), 8, b.id()::equals) && deck.duty(a.id()) == HOLD && deck.duty(b.id()) == SEARCH,
                "exchange roles");
        check(deck.team(a.id()).equals(deck.team(b.id())), "stable pair queue");
        check(!deck.handoff(b.id(), 10, id -> true) && !deck.handoff(b.id(), 70, id -> false),
                "cooldown and live readiness");
        check(deck.handoff(b.id(), 81, a.id()::equals), "relay again");
        var survivors = new RaidPairs();
        // Seed three explicit teams. With equal route scores distance may leave c/e intact.
        survivors.form("ship", List.of(a,f,b,c,d,e), (x,y) ->
                x == a && y == f || x == b && y == c || x == d && y == e ? 1 : 2);
        check(survivors.partners(a.id(), f.id()) && survivors.partners(b.id(), c.id())
                && survivors.partners(d.id(), e.id()), "three independent casualties");
        survivors.leave(a.id());
        survivors.leave(b.id());
        survivors.leave(d.id());
        survivors.repair("ship", List.of(f, c, above), (x, y) -> 1);
        check(survivors.partners(f.id(), c.id()) && survivors.duty(e.id()) == SEARCH, "current deck");
        var blocked = new RaidPairs();
        blocked.form("ship", List.of(a,b,c));
        blocked.leave(a.id());
        blocked.repair("ship", List.of(c,b), (x,y) -> Double.POSITIVE_INFINITY);
        check(!blocked.partners(b.id(), c.id()) && !blocked.needsRepair("ship"), "no route, no repeated probes");
        var floors = new RaidPairs();
        floors.form("ship", List.of(a,b,e));
        floors.leave(a.id());
        floors.repair("ship", List.of(b,above), (x,y) -> 1);
        check(!floors.partners(b.id(), e.id()), "no forced cross-deck repair");
        System.out.println("Raid pairs regression passed (nearest, odd, loss, regroup, isolation)");
    }
}
