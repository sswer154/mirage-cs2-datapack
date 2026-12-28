package com.sandrone.cs2shop;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.sandrone.cs2shop.LobbyMenu.Mode;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.scores.Scoreboard;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** 大厅只校验席位，实际组队和开赛由对应模式一次完成。 */
final class LobbyAdmission {
    private LobbyAdmission() {}

    static boolean configured(CompoundTag config) {
        return config.contains("mode") || config.contains("map");
    }

    static int rosterSide(Mode mode, int side, int reservedSide) {
        // 选边后身份发生变化时仍须复检，不能只把还在原阵营的玩家送进比赛。
        return side == 0 && mode != Mode.BOMB ? reservedSide : side;
    }

    static <P> Map<P, String> failures(List<P> players, Function<P, String> check) {
        var failures = new LinkedHashMap<P, String>();
        for (var player : players) {
            String reason = check.apply(player);
            if (reason != null) failures.put(player, reason);
        }
        return failures;
    }

    static <S> String rejection(CommandDispatcher<S> dispatcher, S source, Mode mode) {
        if (mode == Mode.BOMB) return null;
        String command = mode == Mode.PVE ? "cs2challenge" : "cs2dm";
        var check = dispatcher.findNode(List.of(command, "check_join"));
        if (check == null || check.getCommand() == null)
            return "无法校验入场资格，请联系管理员检查 cs2fairplay 版本。";
        try {
            return dispatcher.execute(command + " check_join", source) == 1
                    ? null : "入场检查未通过，请重新选边或联系管理员。";
        } catch (CommandSyntaxException error) {
            return error.getRawMessage().getString();
        }
    }

    static <S> int launch(CommandDispatcher<S> dispatcher, S source, Mode mode, String submode)
            throws CommandSyntaxException {
        return launch(dispatcher, source, mode, submode, "normal");
    }

    static <S> int launch(CommandDispatcher<S> dispatcher, S source, Mode mode, String submode, String difficulty)
            throws CommandSyntaxException {
        if (mode == Mode.PVE && HuntLobby.MODE.equals(submode)) return 0;
        String command = mode == Mode.PVE && List.of("campaign", "endless", "weekly").contains(submode)
                ? mode.start + " " + submode : mode.start;
        if (mode == Mode.PVE && !"expedition".equals(submode) && !"weekly".equals(submode)
                && ("hard".equals(difficulty) || "hell".equals(difficulty))) {
            List<String> path = List.of("campaign", "endless").contains(submode)
                    ? List.of("cs2challenge", "start", submode, difficulty)
                    : List.of("cs2challenge", "start", difficulty);
            if (dispatcher.findNode(path) != null) {
                command = command + " " + difficulty;
            }
        }
        return dispatcher.execute(command, source);
    }

    static void clearBombWaiting(Scoreboard board) {
        // 已离线的爆破队员也需在重连时走退场恢复，不能再命中 on_join 的等候分支。
        var objective = board.getObjective("cs2_ready_team");
        if (objective == null) return;
        for (var holder : List.copyOf(board.getTrackedPlayers())) {
            var score = board.getPlayerScoreInfo(holder, objective);
            if (score != null && score.value() == 1) board.resetSinglePlayerScore(holder, objective);
        }
    }
}
