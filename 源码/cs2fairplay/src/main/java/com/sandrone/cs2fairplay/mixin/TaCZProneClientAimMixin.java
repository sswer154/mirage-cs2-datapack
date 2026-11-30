package com.sandrone.cs2fairplay.mixin;

import com.sandrone.cs2fairplay.ProneClient;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "com.tacz.guns.client.gameplay.LocalPlayerAim", remap = false)
abstract class TaCZProneClientAimMixin {
    @Shadow(remap = false) @Final private LocalPlayer player;

    @Inject(method = "aim(Z)V", at = @At("HEAD"), cancellable = true)
    private void cs2fairplay$blockAim(boolean aim, CallbackInfo ci) {
        if (aim && ProneClient.blocksHands(player)) ci.cancel();
    }

    @Inject(method = "getClientAimingProgress(F)F", at = @At("HEAD"), cancellable = true)
    private void cs2fairplay$clearScope(float partialTick, CallbackInfoReturnable<Float> ci) {
        if (ProneClient.blocksHands(player)) ci.setReturnValue(0f);
    }
}
