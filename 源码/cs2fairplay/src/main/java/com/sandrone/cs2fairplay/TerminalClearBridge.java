package com.sandrone.cs2fairplay;

import com.mojang.logging.LogUtils;
import java.util.Collection;
import java.util.Locale;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;

/** Optional reflection bridge that reports Tidal Station Hard+ clears to cs2ai. */
final class TerminalClearBridge {
    private TerminalClearBridge() {}

    static boolean qualifiesTidalHardPlus(String mapId, boolean expedition,
                                          ChallengeDifficulty difficulty, boolean victory) {
        if (!victory || expedition) return false;
        if (difficulty != ChallengeDifficulty.HARD && difficulty != ChallengeDifficulty.HELL) return false;
        String id = mapId == null ? "" : mapId.trim().toLowerCase(Locale.ROOT);
        return id.equals("tidal_station") || id.equals("tidal");
    }

    static void recordTidalClear(MinecraftServer server, Collection<UUID> players) {
        if (server == null || players == null || players.isEmpty()) return;
        final java.lang.reflect.Method method;
        try {
            method = Class.forName("com.sandrone.cs2ai.TerminalAccess")
                    .getMethod("recordHardPlusClear", MinecraftServer.class, UUID.class, String.class);
        } catch (ClassNotFoundException absent) {
            return; // cs2ai is optional.
        } catch (ReflectiveOperationException | LinkageError failure) {
            LogUtils.getLogger().error("Cannot register Terminal progress for {}", "tidal", failure);
            return;
        }
        // An unavailable account must not suppress the remaining teammates' clears.
        for (var playerId : players) {
            try {
                method.invoke(null, server, playerId, "tidal");
            } catch (ReflectiveOperationException | LinkageError failure) {
                LogUtils.getLogger().error("Cannot record {} clear for {}", "tidal", playerId, failure);
            }
        }
    }
}
