package com.sandrone.cs2fairplay.mixin;

import com.sandrone.cs2fairplay.ProneClient;
import com.sandrone.cs2fairplay.ProneServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LivingEntity.class)
abstract class ProneJumpMixin {
    @Inject(method = "jumpFromGround", at = @At("HEAD"), cancellable = true)
    private void cs2fairplay$blockJumpFromProne(CallbackInfo ci) {
        var living = (LivingEntity) (Object) this;
        if (living instanceof ServerPlayer player && ProneServer.blocksJump(player)
                || living.level().isClientSide && ProneClient.blocksLocalJump(living)) {
            ci.cancel();
        }
    }
}
