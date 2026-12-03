package com.sandrone.cs2fairplay;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSourceStack;

import java.util.List;

final class LobbyModeGate {
    private LobbyModeGate() {}

    static boolean ready(CommandSourceStack source, String mode) {
        return run(source, "check_start", " " + mode) != 0;
    }

    static boolean queued(net.minecraft.server.level.ServerPlayer player) {
        return run(player.createCommandSourceStack(), "queued", "") != 0;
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
