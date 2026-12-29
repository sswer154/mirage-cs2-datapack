package com.sandrone.cs2fairplay;

import java.util.Collection;
import java.util.Locale;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;

/** Optional reflection bridge that reports Tidal Station Hard+ clears to cs2ai. */
final class TerminalClearBridge {
    private TerminalClearBridge() {}

    static boolean qualifiesTidalHardPlus(String mapId, String displayMap, boolean expedition,
                                          ChallengeDifficulty difficulty, boolean victory) {
        if (!victory || expedition) return false;
        if (difficulty != ChallengeDifficulty.HARD && difficulty != ChallengeDifficulty.HELL) return false;
        String id = mapId == null ? "" : mapId.trim().toLowerCase(Locale.ROOT);
        String name = displayMap == null ? "" : displayMap.trim();
        return id.equals("tidal_station") || id.equals("tidal") || id.contains("tidal")
                || id.contains("潮汐") || name.contains("潮汐");
    }

    static void recordTidalClear(MinecraftServer server, Collection<UUID> players) {
        if (server == null || players == null || players.isEmpty()) return;
        try {
            var method = Class.forName("com.sandrone.cs2ai.TerminalAccess")
                    .getMethod("recordHardPlusClear", MinecraftServer.class, UUID.class, String.class);
            for (var playerId : players) {
                method.invoke(null, server, playerId, "tidal");
            }
        } catch (ReflectiveOperationException | LinkageError unavailable) {
            // Optional cross-mod integration when cs2ai is absent.
        }
    }
}
