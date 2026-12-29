package com.sandrone.cs2pve;

import com.sandrone.cs2pve.hunt.HuntDifficulty;
import java.util.Collection;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;

/** Optional reflection bridge that reports Rainport and Hunt Hard+ clears to cs2ai. */
public final class TerminalClearBridge {
    private TerminalClearBridge() {}

    public static boolean qualifiesRainportHardPlus(String outcome, int difficulty) {
        return "win".equals(outcome) && difficulty >= 1;
    }

    public static boolean qualifiesHuntHardPlus(boolean debugMode, HuntDifficulty difficulty) {
        return !debugMode && (difficulty == HuntDifficulty.HARD || difficulty == HuntDifficulty.HELL);
    }

    public static void recordClear(MinecraftServer server, Collection<UUID> players, String source) {
        if (server == null || players == null || players.isEmpty() || source == null || source.isBlank()) return;
        try {
            var method = Class.forName("com.sandrone.cs2ai.TerminalAccess")
                    .getMethod("recordHardPlusClear", MinecraftServer.class, UUID.class, String.class);
            for (var playerId : players) {
                method.invoke(null, server, playerId, source);
            }
        } catch (ReflectiveOperationException | LinkageError unavailable) {
            // Optional cross-mod integration when cs2ai is absent.
        }
    }
}
