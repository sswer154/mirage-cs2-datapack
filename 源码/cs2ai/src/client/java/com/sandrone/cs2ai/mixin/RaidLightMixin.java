package com.sandrone.cs2ai.mixin;

import com.sandrone.cs2ai.RaidVisionClient;
import net.minecraft.client.renderer.LightTexture;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LightTexture.class)
abstract class RaidLightMixin {
    @Shadow private boolean updateLightTexture;
    @Unique private boolean cs2ai$vision;

    @Inject(method = "updateLightTexture", at = @At("HEAD"))
    private void cs2ai$refresh(float partialTick, CallbackInfo ci) {
        boolean enabled = RaidVisionClient.enabled();
        if (cs2ai$vision != enabled) {
            cs2ai$vision = enabled;
            updateLightTexture = true;
        }
    }

    @ModifyArg(method = "updateLightTexture", index = 7, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/DimensionSpecialEffects;adjustLightmapColors(Lnet/minecraft/client/multiplayer/ClientLevel;FFFFIILorg/joml/Vector3f;)V"))
    private Vector3f cs2ai$nightVision(Vector3f color) {
        return cs2ai$vision ? com.sandrone.cs2ai.RaidVision.lift(color) : color;
    }
}
