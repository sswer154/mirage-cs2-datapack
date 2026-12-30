package com.sandrone.cs2pve;

import com.mojang.logging.LogUtils;
import com.sandrone.cs2pve.hunt.HuntDifficulty;
import com.sandrone.cs2pve.hunt.HuntMapDef;
import java.util.Collection;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;

/** Optional reflection bridge that reports Rainport and Hunt Hard+ clears to cs2ai. */
public final class TerminalClearBridge {
    private TerminalClearBridge() {}

    public static boolean qualifiesRainportHardPlus(String outcome, int difficulty) {
        return "win".equals(outcome) && (difficulty == 1 || difficulty == 2);
    }

    public static boolean qualifiesHuntHardPlus(String mapId, boolean debugMode, HuntDifficulty difficulty) {
        return !debugMode && HuntMapDef.isMetroZero(mapId)
                && (difficulty == HuntDifficulty.HARD || difficulty == HuntDifficulty.HELL);
    }

    public static void recordClear(MinecraftServer server, Collection<UUID> players, String source) {
        if (server == null || players == null || players.isEmpty() || source == null || source.isBlank()) return;
        final java.lang.reflect.Method method;
        try {
            method = Class.forName("com.sandrone.cs2ai.TerminalAccess")
                    .getMethod("recordHardPlusClear", MinecraftServer.class, UUID.class, String.class);
        } catch (ClassNotFoundException absent) {
            return; // cs2ai is optional.
        } catch (ReflectiveOperationException | LinkageError failure) {
            LogUtils.getLogger().error("Cannot register Terminal progress for {}", source, failure);
            return;
        }
        // An unavailable account must not suppress the remaining teammates' clears.
        for (var playerId : players) {
            try {
                method.invoke(null, server, playerId, source);
            } catch (ReflectiveOperationException | LinkageError failure) {
                LogUtils.getLogger().error("Cannot record {} clear for {}", source, playerId, failure);
            }
        }
    }
}
