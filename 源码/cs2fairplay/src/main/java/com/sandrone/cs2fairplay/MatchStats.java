package com.sandrone.cs2fairplay;

import net.minecraft.ChatFormatting;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.scores.ScoreHolder;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

final class MatchStats {
    private MatchStats() {}

    static void registerCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("cs2stats").requires(source -> source.hasPermission(2))
                .then(Commands.literal("announce_top_kills").executes(ctx -> announce(ctx.getSource().getServer()))));
    }

    static void recordResult(MinecraftServer server, String mode, UUID player, int kills, int deaths, boolean topKills) {
        var commands = server.getCommands();
        if (commands.getDispatcher().findNode(List.of("cs2history", "record", mode)) == null) return;
        commands.performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(),
                "cs2history record " + mode + " " + player + " " + kills + " " + deaths + " " + topKills);
    }

    private static int announce(MinecraftServer server) {
        var board = server.getScoreboard();
        var inMatch = board.getObjective("cs2_inmatch");
        if (inMatch == null) return 0;
        int winner = score(board, ScoreHolder.forNameOnly("#winner"), "cs2_counts");
        int count = announceTitle(server, board, "cs2_kills", 3, winner,
                "本场击杀王：", "本场没有产生击杀王（需至少 3 杀）。");
        announceTitle(server, board, "cs2_grenade_kills", 1, winner, "最佳掷弹兵：", null);
        announceTitle(server, board, "cs2_melee_kills", 1, winner, "近战之王：", null);
        announceTitle(server, board, "cs2_headshot_kills", 1, winner, "枪王之王：", null);
        return count;
    }

    private static int announceTitle(MinecraftServer server, net.minecraft.world.scores.Scoreboard board,
                                     String objectiveName, int minCount, int winner,
                                     String title, String emptyText) {
        var inMatch = board.getObjective("cs2_inmatch");
        var objective = board.getObjective(objectiveName);
        if (inMatch == null || objective == null) {
            if (emptyText != null) broadcast(server, board, Component.literal(emptyText).withStyle(ChatFormatting.GRAY));
            return 0;
        }
        int best = minCount - 1;
        List<String> leaders = new ArrayList<>();
        for (var entry : board.listPlayerScores(inMatch)) {
            if (entry.value() != 1 || entry.owner().startsWith("#")) continue;
            var score = board.getPlayerScoreInfo(ScoreHolder.forNameOnly(entry.owner()), objective);
            if (score == null || score.value() < minCount || score.value() < best) continue;
            if (score.value() > best) {
                best = score.value();
                leaders.clear();
            }
            leaders.add(entry.owner());
        }
        if (leaders.size() > 1) {
            if (winner != 1 && winner != 2) {
                leaders.clear();
            } else {
                leaders.removeIf(name -> score(board, ScoreHolder.forNameOnly(name), "cs2_team") != winner);
            }
        }
        if (leaders.isEmpty()) {
            if (emptyText != null) broadcast(server, board, Component.literal(emptyText).withStyle(ChatFormatting.GRAY));
            return 0;
        }
        leaders.sort(Comparator.naturalOrder());
        var message = Component.literal(title).withStyle(ChatFormatting.GOLD);
        for (int i = 0; i < leaders.size(); i++) {
            if (i != 0) message.append(Component.literal("、").withStyle(ChatFormatting.GRAY));
            String name = leaders.get(i);
            var player = server.getPlayerList().getPlayerByName(name);
            message.append(player == null ? Component.literal(name).withStyle(ChatFormatting.YELLOW) : player.getDisplayName());
        }
        message.append(Component.literal("  " + best + " 杀").withStyle(ChatFormatting.GOLD));
        broadcast(server, board, message);
        return leaders.size();
    }

    private static void broadcast(MinecraftServer server, net.minecraft.world.scores.Scoreboard board, Component message) {
        var inMatch = board.getObjective("cs2_inmatch");
        for (var player : server.getPlayerList().getPlayers()) {
            var score = inMatch == null ? null : board.getPlayerScoreInfo(player, inMatch);
            boolean caster = player.getTeam() != null && "cs2_cast".equals(player.getTeam().getName());
            if ((score != null && score.value() == 1) || caster) player.sendSystemMessage(message);
        }
    }

    private static int score(net.minecraft.world.scores.Scoreboard board, ScoreHolder holder, String name) {
        var objective = board.getObjective(name);
        if (objective == null) return 0;
        var info = board.getPlayerScoreInfo(holder, objective);
        return info == null ? 0 : info.value();
    }
}
