package com.sandrone.cs2fairplay.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.sandrone.cs2fairplay.SpectatorHands;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

@Pseudo
@Mixin(targets = "com.tacz.guns.client.model.BedrockAttachmentModel", remap = false)
abstract class SpectatorTaCZScopeMixin {
    @ModifyExpressionValue(method = "renderOcularAndDivision", at = @At(value = "INVOKE", target =
            "Lcom/tacz/guns/api/client/gameplay/IClientPlayerGunOperator;getClientAimingProgress(F)F"), require = 0)
    private float cs2fairplay$observedScopeAim(float localAim) {
        return SpectatorHands.scopeAim(localAim);
    }
}
