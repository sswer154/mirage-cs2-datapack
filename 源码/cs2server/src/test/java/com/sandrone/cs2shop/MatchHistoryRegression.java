package com.sandrone.cs2shop;

import java.util.UUID;
import net.minecraft.nbt.CompoundTag;

public final class MatchHistoryRegression {
    private static void check(MatchHistory.Totals value, long wins, long losses, long draws, long clutch, long bots) {
        if (value.matchWins() != wins || value.matchLosses() != losses || value.matchDraws() != draws
                || value.clutchDefuses() != clutch || value.botKills() != bots) throw new AssertionError(value);
    }

    public static void main(String[] args) {
        var stats = new CompoundTag();
        stats.putLong("Kills", 17);
        stats.putLong("ClutchDefuses", 7);
        stats.putBoolean("TopDefuse", true);
        var last = MatchHistory.LastMatch.load(stats);
        var win = last.settle(2, 2, 11);
        check(win, 1, 0, 0, 7, 11);
        check(last.settle(2, 1, 0), 0, 1, 0, 7, 0);
        check(last.settle(0, 1, 0), 0, 0, 1, 7, 0);
        check(last.settle(-1, 2, 0), 0, 0, 0, 7, 0);
        check(last.settle(1, 0, 0), 0, 0, 0, 7, 0);
        var total = win;
        var empty = MatchHistory.LastMatch.EMPTY;
        for (int winner : new int[]{1, 2, 2, 2, 0, 0, 0, 0, 0}) total = total.plus(empty.settle(winner, 1, 0));
        check(total, 2, 3, 5, 7, 11);
        for (var mode : MatchHistory.Mode.values()) {
            var nbt = total.save(UUID.randomUUID(), mode);
            if (nbt.getLong("MatchWins") != 2 || nbt.getLong("MatchLosses") != 3 || nbt.getLong("MatchDraws") != 5
                    || nbt.getLong("ClutchDefuses") != 7 || nbt.getLong("BotKills") != 11
                    || nbt.getLong("TopPlant") != 0 || nbt.getLong("TopDefuse") != 1) throw new AssertionError(nbt);
            var loaded = MatchHistory.Totals.load(nbt);
            check(loaded, 2, 3, 5, 7, 11);
            if (!total.equals(loaded) || loaded.kills() != 17) throw new AssertionError(loaded);
            if (mode.isDeathmatch()) {
                nbt.remove("SeparateKills");
                if (MatchHistory.Totals.load(nbt).kills() != 6) throw new AssertionError("legacy deathmatch kills");
            }
        }
    }
}
