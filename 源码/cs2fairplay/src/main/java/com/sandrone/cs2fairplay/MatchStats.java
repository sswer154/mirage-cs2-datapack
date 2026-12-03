package com.sandrone.cs2fairplay;

import net.minecraft.commands.Commands;
import net.minecraft.server.MinecraftServer;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

import java.util.List;
import java.util.UUID;

final class MatchStats {
    private MatchStats() {}

    static void registerCommands(RegisterCommandsEvent event) {
        MatchReview.register(event);
        event.getDispatcher().register(Commands.literal("cs2stats").requires(source -> source.hasPermission(2))
                .then(Commands.literal("begin").executes(ctx -> BombMatchTracker.begin(ctx.getSource().getServer())))
                .then(Commands.literal("round_start").executes(ctx -> BombMatchTracker.roundStart(ctx.getSource().getServer())))
                .then(Commands.literal("round_end").executes(ctx -> {
                    var server = ctx.getSource().getServer();
                    RoundBloodDecals.clean(server);
                    return BombMatchTracker.roundEnd(server);
                }))
                .then(Commands.literal("round_rollback").executes(ctx -> {
                    var server = ctx.getSource().getServer();
                    RoundBloodDecals.clean(server);
                    return BombMatchTracker.roundRollback(server);
                }))
                .then(Commands.literal("abort").executes(ctx -> {
                    var server = ctx.getSource().getServer();
                    RoundBloodDecals.clean(server);
                    return BombMatchTracker.abort(server);
                }))
                .then(Commands.literal("announce_top_kills").executes(ctx -> BombMatchTracker.announceAndExport(ctx.getSource().getServer()))));
    }

    static void recordResult(MinecraftServer server, String mode, UUID player, int kills, int deaths, boolean topKills) {
        recordResult(server, mode, player, kills, deaths, topKills, null);
    }

    static void recordResult(MinecraftServer server, String mode, UUID player, int kills, int deaths,
                             boolean topKills, WeaponStats weapons) {
        recordResult(server, mode, player, kills, deaths, topKills, weapons, null);
    }

    static void recordResult(MinecraftServer server, String mode, UUID player, int kills, int deaths,
                             boolean topKills, WeaponStats weapons, net.minecraft.nbt.CompoundTag details) {
        var commands = server.getCommands();
        if (commands.getDispatcher().findNode(List.of("cs2history", "record", mode)) == null) return;
        String command = "cs2history record " + mode + " " + player + " " + kills + " " + deaths + " " + topKills;
        if (weapons != null && commands.getDispatcher()
                .findNode(List.of("cs2history", "record", mode, "player", "kills", "deaths", "top_kills", "weapon_stats")) != null) {
            var payload = weapons.save();
            if (details != null) payload.put("$Match", details);
            command += " " + payload;
        }
        commands.performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(), command);
    }
}
