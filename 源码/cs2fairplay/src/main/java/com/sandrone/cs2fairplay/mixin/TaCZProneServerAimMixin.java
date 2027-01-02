package com.sandrone.cs2fairplay.mixin;

import com.sandrone.cs2fairplay.ProneServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "com.tacz.guns.entity.shooter.LivingEntityAim", remap = false)
abstract class TaCZProneServerAimMixin {
    @Shadow(remap = false) @Final private LivingEntity shooter;

    @Inject(method = "aim(Z)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void cs2fairplay$blockAim(boolean aiming, CallbackInfo ci) {
        if (aiming && shooter instanceof ServerPlayer player && ProneServer.blocksHands(player)) ci.cancel();
    }
}
