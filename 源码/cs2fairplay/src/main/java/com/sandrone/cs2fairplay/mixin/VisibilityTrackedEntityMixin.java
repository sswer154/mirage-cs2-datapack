package com.sandrone.cs2fairplay.mixin;

import com.sandrone.cs2fairplay.InputAuditServer;
import com.sandrone.cs2fairplay.VisibilityTracking;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets = "net.minecraft.server.level.ChunkMap$TrackedEntity")
public abstract class VisibilityTrackedEntityMixin implements VisibilityTracking.Entry {
    @Shadow @Final private Entity entity;

    @Shadow public abstract void updatePlayer(ServerPlayer viewer);

    @Shadow public abstract void removePlayer(ServerPlayer viewer);

    @Override
    public void cs2fairplay$refresh(ServerPlayer viewer) {
        updatePlayer(viewer);
    }

    @Override
    public boolean cs2fairplay$isBombLabel() {
        return VisibilityTracking.isBombLabel(entity);
    }

    @Inject(method = "updatePlayer", at = @At("HEAD"), cancellable = true)
    private void cs2fairplay$filterOpponent(ServerPlayer viewer, CallbackInfo callback) {
        if (VisibilityTracking.hideBombLabel(entity, viewer)
                || entity instanceof ServerPlayer target && InputAuditServer.blockVisibility(viewer, target)) {
            removePlayer(viewer);
            callback.cancel();
        }
    }
}
