package com.sandrone.cs2fairplay.mixin;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(ChunkMap.class)
public abstract class VisibilityChunkMapMixin implements com.sandrone.cs2fairplay.VisibilityTracking.Chunk {
    @Shadow @Final private Int2ObjectMap<?> entityMap;

    @Override
    public void cs2fairplay$refreshBombLabels(java.util.List<ServerPlayer> viewers) {
        if (viewers.isEmpty()) return;
        for (var tracked : entityMap.values()) {
            if (tracked instanceof com.sandrone.cs2fairplay.VisibilityTracking.Entry entry && entry.cs2fairplay$isBombLabel()) {
                for (var viewer : viewers) entry.cs2fairplay$refresh(viewer);
            }
        }
    }

    @Override
    public void cs2fairplay$refresh(ServerPlayer viewer, ServerPlayer target) {
        if (entityMap.get(target.getId()) instanceof com.sandrone.cs2fairplay.VisibilityTracking.Entry entry) {
            entry.cs2fairplay$refresh(viewer);
        }
    }
}
