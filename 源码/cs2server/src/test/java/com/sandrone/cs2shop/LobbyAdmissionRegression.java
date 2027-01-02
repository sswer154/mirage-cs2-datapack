package com.sandrone.cs2shop;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import com.sandrone.cs2shop.LobbyMenu.Mode;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.scores.ScoreHolder;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.scores.criteria.ObjectiveCriteria;

import java.util.ArrayList;
import java.util.List;

final class LobbyAdmissionRegression {
    private static void check(boolean pass, String label) {
        if (!pass) throw new AssertionError(label);
    }

    static void verify() throws CommandSyntaxException {
        roster();
        check(LobbyMenu.canEditBots(0, false) && LobbyMenu.canEditBots(7, false), "idle lobby bot controls");
        check(!LobbyMenu.canEditBots(8, false), "deathmatch spectator or participant without OP cannot edit bots");
        check(LobbyMenu.canEditBots(8, true), "deathmatch OP can edit bots");
        for (int state : List.of(1, 2, 3, 4, 5, 6, 9))
            check(!LobbyMenu.canEditBots(state, false) && !LobbyMenu.canEditBots(state, true),
                    "bot controls closed outside lobby and deathmatch " + state);
        for (String mode : List.of("standard", "endless", "weekly", "campaign")) {
            for (String difficulty : List.of("hard", "hell")) {
                String text = String.join(" ", LobbyMenu.difficultyDesc(difficulty, mode));
                check(text.contains("无限波次") == mode.equals("endless"), "endless wave description");
                check(text.contains("终端") == mode.equals("campaign"), "relay belongs to campaign");
                check(text.contains("撤离") == mode.equals("campaign"), "evacuation belongs to campaign");
            }
        }
        for (String key : List.of("cs2lobby click ", "cs2lobby click hunt ")) {
            check(LobbyMenu.startButton(32, 1, List.of(key + "ready")), "right click starts");
            check(!LobbyMenu.startButton(32, 0, List.of(key + "ready")), "left click still toggles ready");
            check(LobbyMenu.startButton(34, 0, List.of(key + "start")), "explicit start button");
            check(!LobbyMenu.startButton(34, 0, List.of(key + "start extra"))
                    && !LobbyMenu.startButton(32, 1, List.of(key + "ready", "other"))
                    && !LobbyMenu.startButton(34, 1, List.of(key + "ready")), "exact commands and slots only");
        }
        commands();
        RainportLobbyRegression.verify();
        offlineWaiting();
        System.out.println("Lobby admission regression passed (roster, reasons, single start and offline waiting)");
    }

    private static void roster() {
        var config = new CompoundTag();
        check(!LobbyAdmission.configured(config), "unconfigured lobby keeps the manual queue");
        for (String key : List.of("mode", "map")) {
            config.putString(key, "chosen");
            check(LobbyAdmission.configured(config), "configured even with only " + key);
            config.remove(key);
        }
        for (Mode mode : List.of(Mode.PVE, Mode.TEAM_DM, Mode.SOLO_DM)) {
            check(LobbyAdmission.rosterSide(mode, 0, 1) == 1, "lost identity still requires a preflight");
            check(LobbyAdmission.rosterSide(mode, 0, 2) == 2, "spectator keeps the reserved column");
            check(LobbyAdmission.rosterSide(mode, 1, 0) == 1, "online player waiting to ready");
            check(LobbyAdmission.rosterSide(mode, 0, 0) == 0, "unrelated bystander");
        }
        check(LobbyAdmission.rosterSide(Mode.BOMB, 0, 1) == 0, "bomb team is authoritative");
        for (String action : List.of("team 0", "team 1", "team 2"))
            check(action.equals(LobbyMenu.teamAction(List.of("cs2lobby click " + action))), "team button " + action);
        check(LobbyMenu.teamAction(List.of("cs2lobby click start")) == null
                && LobbyMenu.teamAction(List.of("cs2lobby click team 1", "extra")) == null
                && LobbyMenu.teamAction(List.of("cs2lobby click team 2 extra")) == null, "only exact team buttons");
        check(LobbyMenu.bombTeam("cs2_t") && LobbyMenu.bombTeam("cs2_ct")
                && !LobbyMenu.bombTeam("cs2_cast") && !LobbyMenu.bombTeam("guild")
                && !LobbyMenu.bombTeam("cs2_town"), "restored outside team is not a bomb slot");
    }

    private static LiteralArgumentBuilder<String> literal(String value) {
        return LiteralArgumentBuilder.literal(value);
    }

    private static void commands() throws CommandSyntaxException {
        var dispatcher = new CommandDispatcher<String>();
        check(LobbyAdmission.launch(dispatcher, "op", Mode.PVE, "hunt", "hell") == 0, "never launch hunt via challenge");
        var checks = new ArrayList<String>();
        var starts = new ArrayList<String>();
        check(LobbyAdmission.rejection(dispatcher, "a", Mode.PVE).contains("cs2fairplay"), "old module fails closed");
        check(LobbyAdmission.rejection(dispatcher, "a", Mode.BOMB) == null, "bomb has its own gate");
        var pve = literal("start").requires("op"::equals).executes(ctx -> {
            starts.add(ctx.getInput());
            return 1;
        });
        for (String variant : List.of("campaign", "endless", "weekly"))
            pve.then(literal(variant).executes(ctx -> {
                starts.add(ctx.getInput());
                return 1;
            }));
        dispatcher.register(literal("cs2challenge").then(pve).then(literal("check_join").executes(ctx -> {
            checks.add(ctx.getSource());
            if ("b".equals(ctx.getSource())) throw new SimpleCommandExceptionType(Component.literal("请先复活")).create();
            return "c".equals(ctx.getSource()) ? 0 : 1;
        })));
        dispatcher.register(literal("cs2dm")
                .then(literal("check_join").executes(ctx -> 1))
                .then(literal("start").executes(ctx -> {
                    starts.add(ctx.getInput());
                    return 0;
                }))
                .then(literal("start_team").executes(ctx -> {
                    starts.add(ctx.getInput());
                    return 1;
                })));

        var failures = LobbyAdmission.failures(List.of("a", "b", "c", "d"),
                player -> LobbyAdmission.rejection(dispatcher, player, Mode.PVE));
        check(checks.equals(List.of("a", "b", "c", "d")) && failures.size() == 2
                && failures.get("b").equals("请先复活") && failures.get("c").startsWith("入场检查")
                && starts.isEmpty(), "check every seat and preserve rejection details");
        check(LobbyAdmission.failures(List.<String>of(), ignored -> "bad").isEmpty(), "bot-only lobby has zero human seats");
        check(LobbyAdmission.rejection(dispatcher, "b", Mode.TEAM_DM) == null
                && LobbyAdmission.rejection(dispatcher, "c", Mode.SOLO_DM) == null, "independent DM checks");
        try {
            LobbyAdmission.launch(dispatcher, "viewer", Mode.PVE, "standard");
            throw new AssertionError("start command gained elevated permission");
        } catch (CommandSyntaxException expected) {
            check(starts.isEmpty(), "unauthorized start");
        }
        for (String variant : Mode.PVE.editableSubmodes)
            check(LobbyAdmission.launch(dispatcher, "op", Mode.PVE, variant) == 1, "start " + variant);
        check(LobbyAdmission.launch(dispatcher, "op", Mode.SOLO_DM, "standard") == 0, "propagate failed start");
        check(LobbyAdmission.launch(dispatcher, "op", Mode.TEAM_DM, "infinite_he") == 1, "team deathmatch");
        check(starts.equals(List.of("cs2challenge start", "cs2challenge start campaign", "cs2challenge start endless",
                "cs2challenge start weekly", "cs2challenge start", "cs2dm start", "cs2dm start_team")),
                "one start per mode, no per-player joins");

        // Difficulty dispatch & backwards-compatible fallback
        starts.clear();
        check(LobbyMenu.effectiveChallengeDifficulty("weekly", "hell").equals("hard"), "weekly locks to hard");
        check(LobbyMenu.effectiveChallengeDifficulty("weekly", "normal").equals("hard"), "weekly normal locks to hard");
        check(LobbyMenu.effectiveChallengeDifficulty("campaign", "hell").equals("hell"), "campaign allows hell");
        check(LobbyMenu.effectiveChallengeDifficulty("standard", "bad").equals("normal"), "invalid falls back to normal");
        // Without difficulty subcommands on old cs2fairplay, falls back to base command without crashing
        check(LobbyAdmission.launch(dispatcher, "op", Mode.PVE, "campaign", "hell") == 1, "fallback on old fairplay");
        check(starts.equals(List.of("cs2challenge start campaign")), "old fairplay fallback command");

        // With difficulty subcommands registered (cs2fairplay 0.7.8+)
        starts.clear();
        var diffDispatcher = new CommandDispatcher<String>();
        var pve2 = literal("start").requires("op"::equals).executes(ctx -> { starts.add(ctx.getInput()); return 1; });
        for (String d : List.of("normal", "hard", "hell"))
            pve2.then(literal(d).executes(ctx -> { starts.add(ctx.getInput()); return 1; }));
        for (String variant : List.of("campaign", "endless", "weekly")) {
            var v = literal(variant).executes(ctx -> { starts.add(ctx.getInput()); return 1; });
            for (String d : List.of("normal", "hard", "hell"))
                v.then(literal(d).executes(ctx -> { starts.add(ctx.getInput()); return 1; }));
            pve2.then(v);
        }
        diffDispatcher.register(literal("cs2challenge").then(pve2));
        check(LobbyAdmission.launch(diffDispatcher, "op", Mode.PVE, "standard", "normal") == 1, "normal survival");
        check(LobbyAdmission.launch(diffDispatcher, "op", Mode.PVE, "standard", "hard") == 1, "hard survival");
        check(LobbyAdmission.launch(diffDispatcher, "op", Mode.PVE, "campaign", "hell") == 1, "hell campaign");
        check(LobbyAdmission.launch(diffDispatcher, "op", Mode.PVE, "endless", "hell") == 1, "hell endless");
        check(LobbyAdmission.launch(diffDispatcher, "op", Mode.PVE, "weekly", "hell") == 1, "weekly ignores hell");
        check(LobbyAdmission.launch(diffDispatcher, "op", Mode.PVE, "expedition", "hell") == 1, "expedition ignores hell");
        check(starts.equals(List.of("cs2challenge start", "cs2challenge start hard",
                "cs2challenge start campaign hell", "cs2challenge start endless hell",
                "cs2challenge start weekly", "cs2challenge start")), "difficulty-aware dispatch");
    }

    private static void offlineWaiting() {
        var board = new Scoreboard();
        LobbyAdmission.clearBombWaiting(board);
        var waiting = board.addObjective("cs2_ready_team", ObjectiveCriteria.DUMMY,
                Component.literal("waiting"), ObjectiveCriteria.RenderType.INTEGER, false, null);
        var other = board.addObjective("cs2_team", ObjectiveCriteria.DUMMY,
                Component.literal("team"), ObjectiveCriteria.RenderType.INTEGER, false, null);
        var offline = ScoreHolder.forNameOnly("offline");
        var another = ScoreHolder.forNameOnly("another");
        board.getOrCreatePlayerScore(offline, waiting).set(1);
        board.getOrCreatePlayerScore(offline, other).set(2);
        board.getOrCreatePlayerScore(another, waiting).set(1);
        LobbyAdmission.clearBombWaiting(board);
        check(board.getPlayerScoreInfo(offline, waiting) == null && board.getPlayerScoreInfo(another, waiting) == null
                && board.getPlayerScoreInfo(offline, other).value() == 2, "offline rejoin must use the normal restore path");
    }
}
