package com.sandrone.cs2fairplay.mixin;

import com.sandrone.cs2fairplay.FairPlayClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "com.tacz.guns.mixin.client.LocalPlayerMixin", remap = false)
abstract class TaCZMeleeCooldownMixin {
    @Inject(method = "getSynMeleeCoolDown()J", at = @At("HEAD"), cancellable = true, require = 0)
    private void cs2fairplay$clearRespawnMelee(CallbackInfoReturnable<Long> ci) {
        if (FairPlayClient.recentRespawn()) ci.setReturnValue(0L);
    }
}
