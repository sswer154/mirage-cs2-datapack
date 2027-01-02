package com.sandrone.cs2fairplay;

import java.util.List;

/** No server bootstrap required. Exercises the same admission and recovery decisions as Deathmatch. */
public final class DeathmatchTeamRegression {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    static void run() {
        var data = new net.minecraft.nbt.CompoundTag();
        for (var tag : List.of("cs2_raid_member", "cs2_icebreaker", "cs2_terminal_member", "cs2_terminal",
                "cs2_rainport_member", "cs2_hunt_member")) {
            check(ModeOwnership.occupied(java.util.Set.of(tag), data), "protect " + tag);
        }
        for (var key : List.of("cs2scorchwing:entry_inventory", "cs2hunt:entry_inventory")) {
            data.put(key, new net.minecraft.nbt.CompoundTag());
            check(ModeOwnership.occupied(java.util.Set.of(), data), "pending return after tag loss " + key);
            data.remove(key);
            check(!ModeOwnership.occupied(java.util.Set.of(), data), "release " + key);
        }
        check(!ModeOwnership.occupied(java.util.Set.of("cs2_terminal_casting"), data), "caster does not own a kit");
        var direct = new Deathmatch.EntryCheck(true, false, true, false, false, false, true, false, false);
        var lobby = new Deathmatch.EntryCheck(true, false, true, false, false, true, false, true, true);
        check(direct.problem() == null && lobby.problem() == null, "free or external team, lobby team with saved bag");
        check(new Deathmatch.EntryCheck(true, false, true, false, false, true, false, false, true).problem() == null,
                "legacy waiting player with saved inventory");
        var rejected = List.of(
                new Deathmatch.EntryCheck(false, false, true, false, false, false, true, false, false),
                new Deathmatch.EntryCheck(true, true, true, false, false, true, false, true, true),
                new Deathmatch.EntryCheck(true, false, false, false, false, true, false, true, true),
                new Deathmatch.EntryCheck(true, false, true, true, false, false, true, false, false),
                new Deathmatch.EntryCheck(true, false, true, false, true, true, false, true, true),
                new Deathmatch.EntryCheck(true, false, true, false, false, true, false, true, false),
                new Deathmatch.EntryCheck(true, false, true, false, false, false, false, false, false),
                new Deathmatch.EntryCheck(true, false, true, false, false, false, true, true, false),
                new Deathmatch.EntryCheck(true, false, true, false, false, false, true, false, true));
        for (var state : rejected) {
            check(state.problem() != null && !state.problem().isBlank(), "explicit rejection for " + state);
        }
        check(Deathmatch.Recovery.plan(true, true, false, true, true) == Deathmatch.Recovery.NONE,
                "same-match reconnect keeps assigned team");
        check(Deathmatch.Recovery.plan(false, true, false, false, false) == Deathmatch.Recovery.MATCH,
                "match ended offline, temporary team already removed");
        check(Deathmatch.Recovery.plan(false, true, true, true, true) == Deathmatch.Recovery.MATCH,
                "match snapshot owns recovery before old lobby data");
        check(Deathmatch.Recovery.plan(false, false, true, true, false) == Deathmatch.Recovery.WAITING,
                "lobby disconnected, no seat after reconnect");
        check(Deathmatch.Recovery.plan(false, false, true, false, false) == Deathmatch.Recovery.WAITING,
                "retry saved external team without current team");
        check(Deathmatch.Recovery.plan(false, false, false, true, false) == Deathmatch.Recovery.WAITING,
                "stale temporary team after restart");
        check(Deathmatch.Recovery.plan(false, false, false, false, true) == Deathmatch.Recovery.WAITING,
                "legacy orphaned score");
        check(Deathmatch.Recovery.plan(false, false, false, false, false) == Deathmatch.Recovery.NONE,
                "ordinary players and completed recovery untouched");
        // Deathmatch K/D settlement summary (#1268)
        check("0.00".equals(Deathmatch.formatKd(0, 0)), "0/0 KD");
        check("5.00".equals(Deathmatch.formatKd(5, 0)), "zero death KD");
        check("1.50".equals(Deathmatch.formatKd(3, 2)), "fractional KD");
        var soloLines = Deathmatch.buildKdSummary(false, null, "死斗结束 · Alice 获胜 · 20 分", List.of(
                new Deathmatch.KdRow("Bob", null, 4, 2, 2, 10, false, false),
                new Deathmatch.KdRow("Alice", null, 6, 0, 0, 20, false, true),
                new Deathmatch.KdRow("Bot1", null, 2, 0, 4, 5, true, false)))
                .stream().map(net.minecraft.network.chat.Component::getString).toList();
        check(soloLines.getFirst().contains("死斗 K/D 结算"), "solo header");
        check(soloLines.get(2).startsWith("#1 Alice") && soloLines.get(2).contains("K/D 6.00"), "solo rank 1");
        check(soloLines.get(3).startsWith("#2 Bob") && soloLines.get(3).contains("AI杀 2"), "solo separates AI kills");
        check(soloLines.get(4).startsWith("#3 Bot1 [AI]"), "solo bot tag");
        var tickets = Deathmatch.buildKdSummary(false, null, null, List.of(
                new Deathmatch.KdRow("Out", null, 8, 1, 4, 12, false, false),
                new Deathmatch.KdRow("Survivor", null, 1, 0, 0, 1, false, true)));
        check(tickets.get(1).getString().startsWith("#1 Survivor"), "last survivor wins even with fewer points");
        var tied = Deathmatch.buildKdSummary(false, null, null, List.of(
                new Deathmatch.KdRow("A", null, 3, 1, 4, 6, false, true),
                new Deathmatch.KdRow("B", null, 6, 0, 1, 6, false, true),
                new Deathmatch.KdRow("C", null, 2, 1, 2, 4, false, false)));
        check(tied.get(1).getString().startsWith("#1 ") && tied.get(2).getString().startsWith("#1 ")
                && tied.get(3).getString().startsWith("#3 "), "joint score winners");
        var teamLines = Deathmatch.buildKdSummary(true, Deathmatch.Side.CT, "团队死斗结束 · CT 获胜", List.of(
                new Deathmatch.KdRow("T1", Deathmatch.Side.T, 3, 1, 5, 6, false, false),
                new Deathmatch.KdRow("CT1", Deathmatch.Side.CT, 8, 0, 2, 16, false, true)))
                .stream().map(net.minecraft.network.chat.Component::getString).toList();
        check(teamLines.getFirst().contains("团队死斗 K/D 结算"), "team header");
        check(teamLines.get(2).startsWith("[CT 队]") && teamLines.get(4).startsWith("[T 队]"), "winning team first");
        check(teamLines.get(4).contains("AI 击杀 1"), "team summary includes AI kills separately");
        System.out.println("DeathmatchTeamRegression PASS (admission, stale teams, reconnect, return ownership, KD summary)");
    }

    public static void main(String[] args) { run(); }
}
