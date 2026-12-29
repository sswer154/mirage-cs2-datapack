package com.sandrone.cs2fairplay;

/** Verify Tidal Station Hard+ clear gating for Alpha-1 unlock reporting. */
public final class TerminalClearBridgeRegression {
    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }

    public static void main(String[] args) {
        check(TerminalClearBridge.qualifiesTidalHardPlus("tidal_station", "潮汐研究站", false, ChallengeDifficulty.HARD, true),
                "tidal hard victory qualifies");
        check(TerminalClearBridge.qualifiesTidalHardPlus("tidal_station", "潮汐研究站", false, ChallengeDifficulty.HELL, true),
                "tidal hell victory qualifies");
        check(TerminalClearBridge.qualifiesTidalHardPlus("custom_1", "潮汐研究站", false, ChallengeDifficulty.HARD, true),
                "display name match qualifies");
        check(!TerminalClearBridge.qualifiesTidalHardPlus("tidal_station", "潮汐研究站", false, ChallengeDifficulty.NORMAL, true),
                "normal rejected");
        check(!TerminalClearBridge.qualifiesTidalHardPlus("tidal_station", "潮汐研究站", true, ChallengeDifficulty.HELL, true),
                "expedition rejected");
        check(!TerminalClearBridge.qualifiesTidalHardPlus("tidal_station", "潮汐研究站", false, ChallengeDifficulty.HARD, false),
                "non-victory rejected");
        check(!TerminalClearBridge.qualifiesTidalHardPlus("warehouse", "仓库", false, ChallengeDifficulty.HELL, true),
                "other map rejected");
        System.out.println("TerminalClearBridgeRegression PASS (tidal Hard+ gating)");
    }
}
