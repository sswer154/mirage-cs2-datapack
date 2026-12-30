package com.sandrone.cs2pve;

import com.sandrone.cs2pve.hunt.HuntDifficulty;

/** Verify Rainport and Hunt Hard+ clear gating for Alpha-1 unlock reporting. */
public final class TerminalClearBridgeRegression {
    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }

    public static void main(String[] args) {
        check(!TerminalClearBridge.qualifiesRainportHardPlus("win", 0), "rainport normal rejected");
        check(TerminalClearBridge.qualifiesRainportHardPlus("win", 1), "rainport hard qualifies");
        check(TerminalClearBridge.qualifiesRainportHardPlus("win", 2), "rainport hell qualifies");
        check(!TerminalClearBridge.qualifiesRainportHardPlus("loss", 2), "rainport loss rejected");
        check(!TerminalClearBridge.qualifiesRainportHardPlus("abort", 1), "rainport abort rejected");

        check(!TerminalClearBridge.qualifiesHuntHardPlus("metro_zero", false, HuntDifficulty.NORMAL), "hunt normal rejected");
        check(TerminalClearBridge.qualifiesHuntHardPlus("metro_zero", false, HuntDifficulty.HARD), "hunt hard qualifies");
        check(TerminalClearBridge.qualifiesHuntHardPlus("metro_zero", false, HuntDifficulty.HELL), "hunt hell qualifies");
        check(!TerminalClearBridge.qualifiesHuntHardPlus("metro_zero", true, HuntDifficulty.HELL), "hunt debug run rejected");
        check(!TerminalClearBridge.qualifiesRainportHardPlus("win", 3), "unknown difficulty rejected");
        for (var map : new String[] {null, "whitebox_test", "metro_zero_preview", "custom"}) {
            check(!TerminalClearBridge.qualifiesHuntHardPlus(map, false, HuntDifficulty.HARD), "other map " + map);
        }
        System.out.println("TerminalClearBridgeRegression PASS (rainport & hunt Hard+ gating)");
    }
}
