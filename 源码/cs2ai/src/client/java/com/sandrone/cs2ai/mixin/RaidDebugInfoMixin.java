package com.sandrone.cs2ai.mixin;

import com.sandrone.cs2ai.RaidVisionClient;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Minecraft.class)
abstract class RaidDebugInfoMixin {
    @Inject(method = "showOnlyReducedInfo", at = @At("HEAD"), cancellable = true)
    private void cs2ai$raidDebug(CallbackInfoReturnable<Boolean> cir) {
        if (RaidVisionClient.blockDebug()) cir.setReturnValue(true);
    }
}
