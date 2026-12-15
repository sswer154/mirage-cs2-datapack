package com.sandrone.cs2fairplay;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSourceStack;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

final class LobbyModeGate {
    private LobbyModeGate() {}

    static boolean ready(CommandSourceStack source, String mode) {
        return run(source, "check_start", " " + mode) != 0;
    }

    static boolean queued(net.minecraft.server.level.ServerPlayer player) {
        return run(player.createCommandSourceStack(), "queued", "") != 0;
    }

    // An unconfigured lobby returns -1. A configured lobby with zero humans can be a bot-only DM.
    // Never merge manual queues into a configured lobby or silently filter a missing player.
    static List<ServerPlayer> roster(CommandSourceStack source, Set<UUID> queue) {
        var server = source.getServer();
        var dispatcher = server.getCommands().getDispatcher();
        int expected = -1;
        if (dispatcher.getRoot().getChild("cs2lobby") != null) {
            try {
                if (dispatcher.findNode(List.of("cs2lobby", "roster_size")) == null
                        || dispatcher.findNode(List.of("cs2lobby", "queued")) == null) {
                    source.sendFailure(Component.literal("大厅缺少全员入场检查，请同步更新 cs2shop。"));
                    return null;
                }
                expected = dispatcher.execute("cs2lobby roster_size", source.withPermission(2));
            } catch (CommandSyntaxException e) {
                source.sendFailure(Component.literal("无法核对大厅名单，请重新准备。"));
                return null;
            }
        }
        var players = new ArrayList<ServerPlayer>();
        if (expected == -1) {
            for (UUID id : queue) {
                var p = server.getPlayerList().getPlayer(id);
                if (p != null) players.add(p);
            }
        } else {
            for (var p : server.getPlayerList().getPlayers()) if (queued(p)) players.add(p);
            if (players.size() != expected) {
                source.sendFailure(Component.literal("已准备名单与入场人数不符，请核对队员状态并重新准备。"));
                return null;
            }
        }
        return players;
    }

    static void consume(CommandSourceStack source) {
        run(source, "consume_ready", "");
    }

    private static int run(CommandSourceStack source, String action, String arguments) {
        var dispatcher = source.getServer().getCommands().getDispatcher();
        if (dispatcher.findNode(List.of("cs2lobby", action)) == null) return 1;
        try {
            return dispatcher.execute("cs2lobby " + action + arguments, source.withPermission(2));
        } catch (CommandSyntaxException e) {
            Cs2FairPlay.LOGGER.warn("Could not check lobby action {}", action, e);
            return 0;
        }
    }
}
