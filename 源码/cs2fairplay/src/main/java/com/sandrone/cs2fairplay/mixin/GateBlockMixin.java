package com.sandrone.cs2fairplay.mixin;

import com.sandrone.cs2fairplay.ChallengeGates;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Level.class)
abstract class GateBlockMixin {
    // TaCZ 1.1.8 DestroyGlassBlock calls the three-argument LevelWriter default,
    // which delegates here without posting a player BreakEvent.
    @Inject(method = "destroyBlock(Lnet/minecraft/core/BlockPos;ZLnet/minecraft/world/entity/Entity;I)Z",
            at = @At("HEAD"), cancellable = true)
    private void cs2fairplay$protectGate(BlockPos pos, boolean drops, Entity owner, int recursion,
            CallbackInfoReturnable<Boolean> callback) {
        if ((Object) this instanceof ServerLevel level && ChallengeGates.protectedBlock(level, pos)) {
            callback.setReturnValue(false);
        }
    }
}
