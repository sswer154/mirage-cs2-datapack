package com.sandrone.cs2fairplay;

import net.minecraft.commands.Commands;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.scores.ScoreboardSaveData;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

import java.util.UUID;

/** A temporary competitive team borrows a player's scoreboard slot. Never create an outside team. */
public final class ActivityTeams {
    private ActivityTeams() {}

    // The scoreboard and these records are serialized together, including on an autosave during play.
    public interface Store {
        CompoundTag cs2fairplay$activityTeams();
    }

    enum Owner { BOMB, DEATHMATCH }

    static Owner owner(String name) {
        if ("cs2_t".equals(name) || "cs2_ct".equals(name) || "cs2_cast".equals(name)) return Owner.BOMB;
        if (name != null && Deathmatch.isDeathmatchTeam(name)) return Owner.DEATHMATCH;
        return null;
    }

    static String team(ServerPlayer player) {
        var team = player.getTeam();
        return team == null ? "" : team.getName();
    }

    static boolean compatible(ServerPlayer player) {
        return owner(team(player)) == null;
    }

    static void commands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("cs2team").requires(s -> s.hasPermission(2))
                .then(Commands.literal("save").executes(c -> {
                    var player = c.getSource().getPlayerOrException();
                    if (Deathmatch.hasPendingReturn(player) || ModeOwnership.occupied(player)
                            || ChallengeMode.hasReturn(player) || owner(team(player)) == Owner.DEATHMATCH) {
                        c.getSource().sendFailure(Component.literal("请先退出原对局并完成返还。"));
                        return 0;
                    }
                    return update(player, Owner.BOMB, true) ? 1 : 0;
                }))
                .then(Commands.literal("restore").executes(c ->
                        update(c.getSource().getPlayerOrException(), Owner.BOMB, false) ? 1 : 0)));
    }

    static boolean capture(ServerPlayer player) {
        return update(player, Owner.DEATHMATCH, true);
    }

    static boolean restore(ServerPlayer player) {
        return update(player, Owner.DEATHMATCH, false);
    }

    private static boolean update(ServerPlayer player, Owner mode, boolean capture) {
        if (ModeOwnership.occupied(player)) return false;
        try {
            var server = player.server;
            var board = server.getScoreboard();
            var data = server.overworld().getDataStorage().get(board.dataFactory(), ScoreboardSaveData.FILE_ID);
            if (!(data instanceof Store store)) throw new IllegalStateException("Missing scoreboard team history");
            var records = store.cs2fairplay$activityTeams();
            UUID id = player.getUUID();
            String key = id.toString();
            var previous = records.get(key);
            boolean ok = change(board, records, id, player.getScoreboardName(), mode, capture);
            if (previous != records.get(key)) data.setDirty();
            if (ok) return true;
        } catch (RuntimeException failure) {
            Cs2FairPlay.LOGGER.error("Cannot update activity team for {}", player.getUUID(), failure);
        }
        player.sendSystemMessage(Component.literal("原队伍记录暂不可用，请结束原对局或联系管理员核查。"));
        return false;
    }

    static boolean change(Scoreboard board, CompoundTag records, UUID id, String player,
                          Owner mode, boolean capture) {
        String key = id.toString();
        var current = board.getPlayersTeam(player);
        String name = current == null ? "" : current.getName();
        Owner currentOwner = owner(name);
        var saved = records.getCompound(key);
        boolean pending = records.contains(key);
        boolean sameMode = mode.name().equals(saved.getString("owner"));
        if (capture) {
            if (currentOwner != null && currentOwner != mode) return false;
            // Switching sides, waiting in the queue and rejoining cannot replace the first record.
            if (currentOwner != null || current == null) return !pending || sameMode;
            if (sameMode && name.equals(saved.getString("team"))) return true;
            var entry = new CompoundTag();
            entry.putString("owner", mode.name());
            entry.putString("team", name);
            records.put(key, entry);
            return true;
        }
        // Each mode releases its own team first. A generic login hook must not pull a live player out.
        if (!pending || !sameMode) return true;
        if (currentOwner != null) return false;
        String original = saved.getString("team");
        if (original.isBlank() || owner(original) != null) return false;
        var target = board.getPlayerTeam(original);
        if (current == null && target != null) {
            board.addPlayerToTeam(player, target);
            if (board.getPlayersTeam(player) != target) return false;
        }
        // A deleted team stays deleted and an administrator's new assignment takes precedence.
        records.remove(key);
        return true;
    }
}
