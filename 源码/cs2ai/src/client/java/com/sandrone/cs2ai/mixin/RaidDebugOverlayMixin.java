package com.sandrone.cs2ai.mixin;

import com.sandrone.cs2ai.RaidVisionClient;
import net.minecraft.client.gui.components.DebugScreenOverlay;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(DebugScreenOverlay.class)
abstract class RaidDebugOverlayMixin {
    @Inject(method = "showDebugScreen", at = @At("HEAD"), cancellable = true)
    private void cs2ai$raidDebug(CallbackInfoReturnable<Boolean> cir) {
        if (RaidVisionClient.blockDebug()) cir.setReturnValue(false);
    }
}
