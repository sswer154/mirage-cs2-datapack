package com.sandrone.cs2fairplay.mixin;

import com.sandrone.cs2fairplay.FairPlayClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "com.tacz.guns.client.gameplay.LocalPlayerMelee", remap = false)
abstract class TaCZMeleeCooldownMixin {
    @Inject(method = "lambda$prepareMelee$1(Lcom/tacz/guns/api/entity/IGunOperator;)Z", at = @At("HEAD"), cancellable = true, require = 0)
    private static void cs2fairplay$clearRespawnMelee(CallbackInfoReturnable<Boolean> ci) {
        if (FairPlayClient.recentRespawn()) ci.setReturnValue(false);
    }
}
