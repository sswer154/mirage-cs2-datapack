package com.sandrone.cs2shop;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.sandrone.cs2shop.LobbyMaps.MapEntry;
import com.sandrone.cs2shop.LobbyMaps.Point;
import com.sandrone.cs2shop.LobbyMenu.Mode;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Exercise the optional command bridge without a server or a dependency on the Rainport JAR. */
final class RainportLobbyRegression {
    private static final String KEY = "rainport:campaign";
    private static final List<String> BRIDGE = List.of("check_client", "check_join", "lobby_ready", "lobby_active", "lobby_start");

    private static void check(boolean pass, String label) {
        if (!pass) throw new AssertionError(label);
    }

    public static void main(String[] args) throws CommandSyntaxException {
        verify();
    }

    static void verify() throws CommandSyntaxException {
        choices();
        compatibility();
        dispatch();
        roster();
        System.out.println("Rainport lobby regression passed (campaign card, compatibility, roster and difficulty routing)");
    }

    private static void roster() {
        var oldDispatcher = new CommandDispatcher<String>();
        oldDispatcher.register(literal("rainport").then(literal("lobby_active").executes(ctx -> 1)));
        check(!RainportLobby.inCampaign(oldDispatcher, "op", false, true), "0.9.4 inactive ignores stale inventory");
        check(!RainportLobby.inCampaign(oldDispatcher, "op", true, false), "0.9.4 bystander excluded");
        check(RainportLobby.inCampaign(oldDispatcher, "op", true, true), "0.9.4 fallback uses active + entry inventory");

        var newDispatcher = new CommandDispatcher<String>();
        newDispatcher.register(literal("rainport").then(literal("lobby_member").executes(ctx -> "member".equals(ctx.getSource()) ? 1 : 0)));
        check(RainportLobby.inCampaign(newDispatcher, "member", true, false), "0.9.5 lobby_member takes precedence (true)");
        check(!RainportLobby.inCampaign(newDispatcher, "bystander", true, true), "0.9.5 lobby_member takes precedence (false)");
    }

    private static void choices() {
        var tidal = new MapEntry("潮汐研究站", "pve", "standard", List.of(
                new Point("player", "minecraft:overworld", 1, 64, 1, 0, 0),
                new Point("enemy", "minecraft:overworld", 8, 64, 1, 0, 0)));
        var custom = new MapEntry("雨夜临港", "pve", "campaign", List.of());
        var originals = Map.of("tidal_station", tidal, "rainport", custom);
        var shown = RainportLobby.choices(originals, true);
        check(shown.size() == originals.size() + 1 && !originals.containsKey(KEY), "card is a view only");
        check(shown.get("tidal_station") == tidal && shown.get("rainport") == custom, "keep existing maps");
        check(LobbyMenu.mapMatches(tidal, Mode.PVE, "campaign") && LobbyMenu.mapMatches(tidal, Mode.PVE, "endless"),
                "old PvE map keeps its original modes");
        check(!RainportLobby.selected(Mode.PVE, "campaign", "tidal_station")
                && !RainportLobby.selected(Mode.PVE, "campaign", "rainport"), "no name or key aliasing");
        var card = shown.get(KEY);
        check(card != null && card.name().contains("雨夜临港") && card.points().isEmpty(), "virtual card has no spawn points");
        for (Mode mode : Mode.values()) {
            for (String submode : mode.submodes) {
                boolean campaign = mode == Mode.PVE && submode.equals("campaign");
                check(LobbyMenu.mapMatches(card, mode, submode) == campaign, "map filter " + mode + "/" + submode);
                check(RainportLobby.selected(mode, submode, KEY) == campaign, "route " + mode + "/" + submode);
            }
            if (mode != Mode.PVE) check(!RainportLobby.selected(mode, "campaign", KEY), "reject wrong mode");
        }
        check(RainportLobby.choices(originals, false).equals(originals), "uninstall restores original choices");
    }

    private static LiteralArgumentBuilder<String> literal(String name) {
        return LiteralArgumentBuilder.literal(name);
    }

    private static void compatibility() {
        check(!RainportLobby.installed(new CommandDispatcher<String>()), "no Rainport");
        for (String missing : BRIDGE) {
            var dispatcher = new CommandDispatcher<String>();
            var root = literal("rainport").then(literal("start").executes(ctx -> 1));
            for (String name : BRIDGE) {
                if (!name.equals(missing)) root.then(literal(name).executes(ctx -> 1));
            }
            dispatcher.register(root);
            check(!RainportLobby.installed(dispatcher), "old module missing " + missing);
            // A Brigadier argument node with the same name is not the required literal.
            dispatcher.register(literal("rainport").then(
                    RequiredArgumentBuilder.<String, String>argument(missing, StringArgumentType.word()).executes(ctx -> 1)));
            check(!RainportLobby.installed(dispatcher), "argument pretending to be " + missing);
        }
    }

    private static void dispatch() throws CommandSyntaxException {
        var dispatcher = new CommandDispatcher<String>();
        var calls = new ArrayList<String>();
        var root = literal("rainport");
        for (String name : List.of("check_client", "check_join", "lobby_ready", "lobby_active"))
            root.then(literal(name).executes(ctx -> 1));
        root.then(literal("lobby_start").requires("op"::equals).then(
                RequiredArgumentBuilder.<String, String>argument("difficulty", StringArgumentType.word()).executes(ctx -> {
                    calls.add(ctx.getInput());
                    return ctx.getArgument("difficulty", String.class).equals("hard") ? 0 : 1;
                })));
        dispatcher.register(root);
        dispatcher.register(literal("cs2challenge").then(literal("start").then(literal("campaign").executes(ctx -> {
            calls.add(ctx.getInput());
            return 1;
        }))));
        check(RainportLobby.installed(dispatcher), "complete Rainport bridge");
        try {
            RainportLobby.dispatch(dispatcher, "viewer", "normal");
            throw new AssertionError("unauthorized Rainport start");
        } catch (CommandSyntaxException expected) {
            check(calls.isEmpty(), "preserve original command permissions");
        }
        try {
            RainportLobby.dispatch(dispatcher, "op", "nightmare");
            throw new AssertionError("unknown difficulty accepted");
        } catch (IllegalArgumentException expected) {
            check(calls.isEmpty(), "reject invalid difficulty before dispatch");
        }
        var rescueSeconds = Map.of("normal", 30, "hard", 25, "hell", 20);
        for (String id : List.of("normal", "hard", "hell")) {
            String description = String.join(" ", RainportLobby.difficultyDesc(id));
            check(description.contains("15 波") && description.contains(rescueSeconds.get(id) + " 秒"),
                    "show Rainport wave count and rescue time " + id);
            check(RainportLobby.dispatch(dispatcher, "op", id) == (id.equals("hard") ? 0 : 1),
                    "preserve start result " + id);
        }
        check(calls.equals(List.of("rainport lobby_start normal", "rainport lobby_start hard", "rainport lobby_start hell")),
                "one start per choice, no fallback on rejection");
        check(LobbyAdmission.launch(dispatcher, "op", Mode.PVE, "campaign", "normal") == 1
                && calls.getLast().equals("cs2challenge start campaign"), "legacy campaign remains available");
    }
}
