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
        check(team.partners(a.id(), c.id()) && team.partners(c.id(), a.id()), "nearest pair");
        check(team.duty(a.id()) == SEARCH && team.duty(c.id()) == HOLD, "complementary roles");
        check(team.partners(b.id(), d.id()) && team.duty(b.id()) == SEARCH
                && team.duty(d.id()) == HOLD, "second pair");
        check(team.duty(e.id()) == SEARCH && team.duty(f.id()) == SEARCH
                && !team.partners(e.id(), f.id()), "odd members cannot cross zones");
        team.leave(a.id());
        team.leave(a.id());
        check(team.duty(a.id()) == NONE && team.partners(c.id(), e.id()) && team.partners(b.id(), d.id()),
                "repair only broken pair");
        team.leave(b.id());
        check(team.duty(d.id()) == SEARCH, "surviving guard takes over");
        team.leave(c.id());
        check(team.partners(e.id(), d.id()) && team.duty(e.id()) != team.duty(d.id()), "regroup survivors");
        team.leave(e.id());
        team.leave(d.id());
        team.leave(f.id());
        for (int id = 1; id <= 6; id++) check(team.duty(new UUID(1, id)) == NONE, "cleanup");
        check(new RaidPairs().duty(a.id()) == NONE, "separate raid");
        var deck = new RaidPairs();
        var above = new RaidPairs.Member(e.id(), BLACK_DIV, a.home().add(0, 4, 0));
        deck.form("hall", List.of(a, above, b, c), (x, y) -> y == c ? 125 : 15);
        check(deck.partners(a.id(), b.id()), "same deck and supporting lane first");
        check(!deck.handoff(a.id(), 5), "no handoff to absent guard");
        deck.support(b.id(), 7);
        check(deck.handoff(a.id(), 8) && deck.duty(a.id()) == HOLD && deck.duty(b.id()) == SEARCH,
                "exchange roles");
        check(deck.team(a.id()).equals(deck.team(b.id())), "stable pair queue");
        deck.support(a.id(), 9);
        check(!deck.handoff(b.id(), 10) && !deck.handoff(b.id(), 70), "cooldown and stale guard");
        deck.support(a.id(), 80);
        check(deck.handoff(b.id(), 81), "relay again");
        System.out.println("Raid pairs regression passed (nearest, odd, loss, regroup, isolation)");
    }
}
