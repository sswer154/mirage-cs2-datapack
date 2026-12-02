package com.sandrone.cs2grenade;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.scores.ScoreHolder;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

final class PracticeGrenadeReplay {
    private static final ScoreHolder STATE = ScoreHolder.forNameOnly("#state");
    private static final ScoreHolder SOLO = ScoreHolder.forNameOnly("#solo");
    private static final Map<UUID, Launch> LAST_THROWS = new HashMap<>();

    private PracticeGrenadeReplay() {}

    static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("cs2grenade")
                .then(Commands.literal("replay").executes(ctx -> replay(ctx.getSource())))
                .then(Commands.literal("clear_practice").requires(source -> source.hasPermission(2))
                        .executes(ctx -> {
                            var server = ctx.getSource().getServer();
                            if (!active(server)) return 0;
                            clear(server);
                            return 1;
                        }))
                .then(Commands.literal("forget_throw").requires(source -> source.hasPermission(2))
                        .executes(ctx -> {
                            forget(ctx.getSource().getPlayerOrException());
                            return 1;
                        })));
    }

    static void remember(ServerPlayer player, Launch launch) {
        if (canReplay(player)) LAST_THROWS.put(player.getUUID(), launch);
    }

    static void forget(ServerPlayer player) {
        LAST_THROWS.remove(player.getUUID());
    }

    static void clear(MinecraftServer server) {
        LAST_THROWS.clear();
        GrenadeManager.clearRoundGrenades(server);
    }

    static void clearRecords() {
        LAST_THROWS.clear();
    }

    private static int replay(CommandSourceStack source) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        if (!canReplay(player)) return fail(source, "训练准备阶段或回合进行中，存活的参赛者才能重投道具。");

        var launch = LAST_THROWS.get(player.getUUID());
        if (launch == null) return fail(source, "还没有投掷记录，请先投出一枚道具。");
        if (launch.level() != player.serverLevel() || !launch.level().isLoaded(BlockPos.containing(launch.origin()))) {
            return fail(source, "原投掷位置当前不可用，请回到原投掷区域。");
        }
        if (!GrenadeManager.spawnGrenade(player, launch)) return fail(source, "无法生成道具，请稍后重试。");

        player.displayClientMessage(Component.literal("已从原位置重投上一枚道具。"), true);
        return 1;
    }

    private static int fail(CommandSourceStack source, String message) {
        source.sendFailure(Component.literal(message));
        return 0;
    }

    private static boolean canReplay(ServerPlayer player) {
        var board = player.getScoreboard();
        int phase = score(board, STATE, "cs2_state");
        var team = player.getTeam();
        return active(player.getServer()) && phase >= 2 && phase <= 4
                && player.isAlive() && !player.isSpectator()
                && team != null && (team.getName().equals("cs2_t") || team.getName().equals("cs2_ct"))
                && score(board, player, "cs2_inmatch") == 1 && score(board, player, "cs2_alive") == 1;
    }

    static boolean active(MinecraftServer server) {
        var board = server.getScoreboard();
        int mode = score(board, SOLO, "cs2_counts");
        int phase = score(board, STATE, "cs2_state");
        return (mode == 1 || mode == 2) && phase >= 1 && phase <= 6;
    }

    private static int score(Scoreboard board, ScoreHolder holder, String objectiveName) {
        var objective = board.getObjective(objectiveName);
        var score = objective == null ? null : board.getPlayerScoreInfo(holder, objective);
        return score == null ? 0 : score.value();
    }

    record Launch(ServerLevel level, Vec3 origin, Vec3 velocity, int fuse, GrenadeType type) {}
}
