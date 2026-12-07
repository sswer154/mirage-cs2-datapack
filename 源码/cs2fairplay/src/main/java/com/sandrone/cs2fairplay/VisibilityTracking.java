package com.sandrone.cs2fairplay;

import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;

public final class VisibilityTracking {
    private static final ResourceLocation LOBBY = ResourceLocation.fromNamespaceAndPath("cs2", "lobby");
    private static final Map<MinecraftServer, Boolean> HIDE_BOMB_LABELS = new WeakHashMap<>();
    public interface Chunk {
        void cs2fairplay$refresh(ServerPlayer viewer, ServerPlayer target);
        void cs2fairplay$refreshBombLabels(java.util.List<ServerPlayer> viewers);
    }

    public interface Entry {
        void cs2fairplay$refresh(ServerPlayer viewer);
        boolean cs2fairplay$isBombLabel();
    }

    private VisibilityTracking() {}

    public static boolean isBombLabel(Entity entity) {
        return entity instanceof Display.TextDisplay
                && entity.getTags().stream().anyMatch(tag -> tag.equals("cs2_site_a_text") || tag.equals("cs2_site_b_text")
                    || tag.startsWith("cs2_map_") && (tag.endsWith("_site_a_text") || tag.endsWith("_site_b_text")));
    }

    public static boolean hideBombLabel(Entity entity, ServerPlayer viewer) {
        return entity instanceof Display.TextDisplay && Boolean.TRUE.equals(HIDE_BOMB_LABELS.get(viewer.getServer()))
                && isBombLabel(entity);
    }

    static void refreshBombLabels(MinecraftServer server) {
        String mode = server.getCommandStorage().get(LOBBY).getString("mode");
        boolean hidden = Deathmatch.inProgress(server)
                || !MatchFairPlay.active(server) && (mode.equals("team_dm") || mode.equals("solo_dm"));
        var previous = HIDE_BOMB_LABELS.put(server, hidden);
        if (previous != null && previous == hidden || previous == null && !hidden) return;
        for (var level : server.getAllLevels()) {
            ((Chunk) level.getChunkSource().chunkMap).cs2fairplay$refreshBombLabels(level.players());
        }
    }

    static void refresh(ServerPlayer viewer, ServerPlayer target) {
        if (!viewer.isRemoved() && !target.isRemoved() && viewer.level() == target.level()) {
            ((Chunk) viewer.serverLevel().getChunkSource().chunkMap).cs2fairplay$refresh(viewer, target);
        }
    }
}
