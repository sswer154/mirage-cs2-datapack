package com.sandrone.cs2ai;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.logging.LogUtils;
import net.minecraft.server.level.ServerPlayer;

/** A lobby claim lasts from successful registration through return of the original inventory. */
final class RaidOwnership {
    private static final String MEMBER = "cs2_raid_member";
    private RaidOwnership() {}

    static boolean available(ServerPlayer player) {
        var team = player.getTeam();
        if (team != null && team.getName().startsWith("cs2dm_")) return false;
        return optional(player, "cs2inventory", "can_raid") && optional(player, "cs2hunt", "seat_free");
    }

    static void returnToExtractions(ServerPlayer player) {
        player.closeContainer();
        var commands = player.server.getCommands();
        var lobby = commands.getDispatcher().getRoot().getChild("cs2lobby");
        if (lobby == null) return;
        var pve = lobby.getChild("pve");
        String destination = pve != null && pve.getChild("extraction") != null
                ? "cs2lobby pve extraction" : "cs2lobby";
        commands.performPrefixedCommand(player.createCommandSourceStack(), destination);
    }

    static void claim(ServerPlayer player) {
        player.addTag(MEMBER);
        optional(player, "cs2lobby", "clear_seat");
        optional(player, "cs2dm", "release_queue");
        optional(player, "cs2challenge", "release_queue");
    }

    static void release(ServerPlayer player) {
        player.removeTag(MEMBER);
    }

    // Never link class loaders of independently installed server mods.
    private static boolean optional(ServerPlayer player, String root, String command) {
        var dispatcher = player.server.getCommands().getDispatcher();
        var node = dispatcher.getRoot().getChild(root);
        if (node == null || node.getChild(command) == null) return true;
        try {
            var source = player.createCommandSourceStack().withPermission(2).withSuppressedOutput();
            return dispatcher.execute(root + " " + command, source) == 1;
        } catch (CommandSyntaxException error) {
            LogUtils.getLogger().warn("Cannot check raid ownership for {}", player.getUUID(), error);
            return false;
        }
    }
}
