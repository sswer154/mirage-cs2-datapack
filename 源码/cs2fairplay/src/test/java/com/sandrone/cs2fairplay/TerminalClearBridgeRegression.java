package com.sandrone.cs2fairplay;

/** Verify Tidal Station Hard+ clear gating for Alpha-1 unlock reporting. */
public final class TerminalClearBridgeRegression {
    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }

    public static void main(String[] args) {
        check(TerminalClearBridge.qualifiesTidalHardPlus("tidal_station", false, ChallengeDifficulty.HARD, true),
                "tidal hard victory qualifies");
        check(TerminalClearBridge.qualifiesTidalHardPlus("tidal_station", false, ChallengeDifficulty.HELL, true),
                "tidal hell victory qualifies");
        check(TerminalClearBridge.qualifiesTidalHardPlus("tidal", false, ChallengeDifficulty.HARD, true),
                "exact legacy id");
        for (var other : new String[] {null, "", "custom_1", "潮汐研究站", "antiTidal", "not_tidal_training", "tidal_preview"}) {
            check(!TerminalClearBridge.qualifiesTidalHardPlus(other, false, ChallengeDifficulty.HARD, true),
                    "unrelated map " + other);
        }
        check(!TerminalClearBridge.qualifiesTidalHardPlus("tidal_station", false, ChallengeDifficulty.NORMAL, true),
                "normal rejected");
        check(!TerminalClearBridge.qualifiesTidalHardPlus("tidal_station", true, ChallengeDifficulty.HELL, true),
                "expedition rejected");
        check(!TerminalClearBridge.qualifiesTidalHardPlus("tidal_station", false, ChallengeDifficulty.HARD, false),
                "non-victory rejected");
        check(!TerminalClearBridge.qualifiesTidalHardPlus("warehouse", false, ChallengeDifficulty.HELL, true),
                "other map rejected");
        System.out.println("TerminalClearBridgeRegression PASS (tidal Hard+ gating)");
    }
}
