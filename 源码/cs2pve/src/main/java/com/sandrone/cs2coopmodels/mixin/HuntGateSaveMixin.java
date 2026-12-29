package com.sandrone.cs2coopmodels.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.sandrone.cs2pve.hunt.HuntGates;
import java.util.concurrent.CompletableFuture;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.ChunkAccess;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** Observe the real region write. Never schedule a second write or block the tick thread. */
@Mixin(ChunkMap.class)
public abstract class HuntGateSaveMixin {
    @Shadow @Final private ServerLevel level;

    @ModifyExpressionValue(method = "save(Lnet/minecraft/world/level/chunk/ChunkAccess;)Z",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ChunkMap;write(Lnet/minecraft/world/level/ChunkPos;Lnet/minecraft/nbt/CompoundTag;)Ljava/util/concurrent/CompletableFuture;"))
    private CompletableFuture<Void> cs2hunt$observeGateWrite(CompletableFuture<Void> write, ChunkAccess chunk) {
        HuntGates.saving(level, chunk.getPos(), write);
        return write;
    }
}
