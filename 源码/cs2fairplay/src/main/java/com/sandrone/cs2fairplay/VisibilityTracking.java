package com.sandrone.cs2fairplay;

import net.minecraft.server.level.ServerPlayer;

public final class VisibilityTracking {
    public interface Chunk {
        void cs2fairplay$refresh(ServerPlayer viewer, ServerPlayer target);
    }

    public interface Entry {
        void cs2fairplay$refresh(ServerPlayer viewer);
    }

    private VisibilityTracking() {}

    static void refresh(ServerPlayer viewer, ServerPlayer target) {
        if (!viewer.isRemoved() && !target.isRemoved() && viewer.level() == target.level()) {
            ((Chunk) viewer.serverLevel().getChunkSource().chunkMap).cs2fairplay$refresh(viewer, target);
        }
    }
}
