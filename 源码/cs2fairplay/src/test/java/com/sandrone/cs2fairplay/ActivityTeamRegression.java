package com.sandrone.cs2fairplay;

import java.util.List;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.TagParser;
import net.minecraft.world.scores.Scoreboard;

final class ActivityTeamRegression {
    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }

    private static String checkEntry(String team, boolean spectator, boolean saved) {
        return new ChallengeMode.EntryCheck(team, true, true, spectator, false, false, false, false, saved).problem();
    }

    static void run() throws Exception {
        for (String team : List.of("", "actor", "spectator", "event-2026", "cs2_spec", "cs2dm_staff")) {
            check(checkEntry(team, false, false) == null, team + " is not a match");
            check(checkEntry(team, true, false).contains("旁观"), "spectator mode still blocked");
            check(checkEntry(team, false, true).contains("背包"), "unreturned inventory");
        }
        for (String team : List.of("cs2_t", "cs2_ct", "cs2_cast", "cs2dm_lobby_t", "cs2dm_lobby_ct",
                "cs2dm_s_test", "cs2dm_t_test", "cs2dm_ct_test")) {
            check(checkEntry(team, false, false).contains(team), "specific team reason: " + team);
        }
        check(new ChallengeMode.EntryCheck("actor", true, true, false, true, false, false, false, false)
                .problem().equals("请先退出当前模式并完成背包返还。"), "campaign exclusion and return instructions");
        check(new ChallengeMode.EntryCheck("actor", true, true, false, false, false, false, true, false)
                .problem().contains("返还"), "pending challenge");
        for (var mode : ActivityTeams.Owner.values()) {
            var b = new Scoreboard();
            var id = UUID.randomUUID();
            var other = mode == ActivityTeams.Owner.BOMB ? ActivityTeams.Owner.DEATHMATCH : ActivityTeams.Owner.BOMB;
            var actor = b.addPlayerTeam("actor");
            var external = b.addPlayerTeam("spectator");
            var side = b.addPlayerTeam(mode == ActivityTeams.Owner.BOMB ? "cs2_t" : "cs2dm_lobby_t");
            var next = b.addPlayerTeam(mode == ActivityTeams.Owner.BOMB ? "cs2_cast" : "cs2dm_ct_x");
            var history = new CompoundTag();
            String player = "ActivityPlayer";
            check(ActivityTeams.change(b, history, id, player, mode, true) && history.isEmpty(), "no team");
            b.addPlayerToTeam(player, actor);
            b.addPlayerToTeam("Other", actor);
            check(ActivityTeams.change(b, history, id, player, mode, true), "first capture");
            b.addPlayerToTeam(player, side);
            check(ActivityTeams.change(b, history, id, player, mode, true), "swap");
            check(!ActivityTeams.change(b, history, id, player, other, true), "no cross-mode takeover");
            b.addPlayerToTeam(player, next);
            history = TagParser.parseTag(history.toString());
            check(!ActivityTeams.change(b, history, id, player, mode, false) && b.getPlayersTeam(player) == next,
                    "cannot steal an active seat");
            b.removePlayerFromTeam(player, next);
            ActivityTeams.change(b, history, id, player, other, false);
            check(!history.isEmpty() && b.getPlayersTeam(player) == null, "other mode cannot restore");
            check(ActivityTeams.change(b, history, id, player, mode, false)
                    && b.getPlayersTeam(player) == actor && b.getPlayersTeam("Other") == actor
                    && history.isEmpty(), "round trip");
            check(ActivityTeams.change(b, history, id, player, mode, false), "idempotent exit");
            ActivityTeams.change(b, history, id, player, mode, true);
            b.addPlayerToTeam(player, external);
            ActivityTeams.change(b, history, id, player, mode, false);
            check(b.getPlayersTeam(player) == external && history.isEmpty(), "admin reassignment wins");
            ActivityTeams.change(b, history, id, player, mode, true);
            b.addPlayerToTeam(player, side);
            b.removePlayerTeam(external);
            b.removePlayerFromTeam(player, side);
            check(ActivityTeams.change(b, history, id, player, mode, false)
                    && b.getPlayerTeam("spectator") == null && b.getPlayersTeam(player) == null
                    && history.isEmpty(), "deleted team stays deleted");
        }
        System.out.println("Activity team regression passed (eligibility, swap, persisted history, deletion, reassignment)");
    }
}
