package com.sandrone.cs2fairplay;

import com.sandrone.cs2fairplay.ChallengeBoard.Score;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;

final class EndlessBoardRegression {
    private static void check(boolean valid, String scenario) {
        if (!valid) throw new AssertionError(scenario);
    }

    static void verify() throws IOException {
        var board = new ChallengeBoard();
        board.start("arena", "endless", "week", List.of(), 500);
        board.beginWave();
        board.defeated(new UUID(0, 1));
        board.cleared(1501);
        var resting = board.score(1, 1600, 6);
        check(resting.ticks() == 1001 && resting.defeated() == 0 && resting.total() == 0,
                "clear time is fixed and progress resets at rest");
        board.beginWave();
        check(board.score(1, 1990, 8).defeated() == 0, "spawn and cleanup alone never count as defeats");
        board.defeated(new UUID(0, 2));
        board.defeated(new UUID(0, 2));
        board.defeated(new UUID(0, 3));
        var progress = board.score(1, 2000, 10);
        check(progress.defeated() == 2 && progress.total() == 10, "unique defeats and pending reinforcements");
        check(progress.equals(board.score(1, 4000, 10)), "no penalty for surviving longer in an unfinished wave");
        board.cleared(4500);
        check(board.score(2, 6000, 10).ticks() == 4000, "use latest clear timestamp");
        board.start("arena", "campaign", "week", List.of(), 7000);
        board.beginWave();
        board.defeated(new UUID(0, 4));
        board.cleared(7100);
        var campaign = board.score(1, 7400, 6);
        check(campaign.ticks() == 400 && campaign.total() == 0, "campaign still includes extraction time");

        var faster = new Score("a", "A", 10, 1000, 1, 3);
        var tied = new Score("b", "B", 10, 1000, 2, 6);
        var slower = new Score("c", "C", 10, 1001, 3, 9);
        var fewer = new Score("d", "D", 10, 900, 3, 10);
        var further = new Score("e", "E", 11, 9999, 0, 8);
        var sorted = ChallengeBoard.ranked(List.of(slower, fewer, tied), faster);
        check(sorted.equals(List.of(faster, tied, slower, fewer)), "exact fractions before clear time");
        check(ChallengeBoard.ranked(sorted, further).getFirst().equals(further), "a whole wave beats partial progress");
        check(ChallengeBoard.ranked(sorted, new Score("a", "A", 10, 800, 1, 4)).equals(sorted),
                "a faster clear cannot replace the roster's better progress");
        var lines = ChallengeBoard.formatRows(sorted, true);
        check(lines.get(0).startsWith("1.") && lines.get(1).startsWith("1.") && lines.get(2).startsWith("3.")
                && lines.get(2).contains("50.05") && lines.get(3).contains("3/10"), "shared ranks and tick precision");

        var data = new CompoundTag();
        var old = new Score("legacy", "V1", 99, 250);
        var oldList = new ListTag();
        oldList.add(old.save());
        data.put("endless/arena/solo", oldList);
        var previous = new Score("previous", "V2", 80, 990, 3, 7);
        ChallengeBoard.store(data, "endless_v2/arena/solo", previous);
        var key = ChallengeBoard.key("arena", "endless", "week", false);
        var teamKey = ChallengeBoard.key("arena", "endless", "week", true);
        check(!key.equals(teamKey) && ChallengeBoard.read(data, key).isEmpty(), "fresh 1.0 board for new balance");
        check(!key.equals(ChallengeBoard.legacyKey("v2/arena", false)), "old map IDs cannot collide with 1.0");
        ChallengeBoard.store(data, key, tied);
        ChallengeBoard.store(data, key, faster);
        ChallengeBoard.store(data, teamKey, further);
        var bytes = new ByteArrayOutputStream();
        NbtIo.write(data, new DataOutputStream(bytes));
        var restored = NbtIo.read(new DataInputStream(new ByteArrayInputStream(bytes.toByteArray())));
        check(ChallengeBoard.read(restored, key).equals(List.of(faster, tied)), "1.0 NBT round trip");
        check(ChallengeBoard.read(restored, teamKey).equals(List.of(further)), "team board isolated");
        check(ChallengeBoard.read(restored, ChallengeBoard.previousKey("arena", "endless", "week", false))
                .equals(List.of(previous)), "pre-1.0 endless progress and clear time preserved");
        check(ChallengeBoard.read(restored, ChallengeBoard.legacyKey("arena", false)).equals(List.of(old)),
                "legacy scores and timing preserved");
        for (var mode : List.of("survival", "campaign", "weekly")) {
            String previousKey = ChallengeBoard.previousKey("arena", mode, "week", true);
            String currentKey = ChallengeBoard.key("arena", mode, "week", true);
            check(previousKey.equals(mode + "/arena/team" + (mode.equals("weekly") ? "/week" : "")),
                    "previous key " + mode);
            ChallengeBoard.store(restored, previousKey, old);
            check(ChallengeBoard.read(restored, currentKey).isEmpty(), "balance isolation " + mode);
            ChallengeBoard.store(restored, currentKey, faster);
            check(ChallengeBoard.read(restored, previousKey).equals(List.of(old)), "old board retained " + mode);
        }
    }
}
