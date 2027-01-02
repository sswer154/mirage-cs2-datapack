package com.sandrone.cs2ai.mixin;

import com.sandrone.cs2ai.Cs2Ai;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "com.tacz.guns.sound.SoundManager", remap = false)
abstract class TaCZSoundMixin {
    @Inject(method = "sendSoundToNearby", at = @At("TAIL"), require = 0)
    private static void cs2ai$broadcast(LivingEntity source, int radius, ResourceLocation gun,
                                        ResourceLocation display, String sound, float volume, float pitch, CallbackInfo ci) {
        if (volume > 0 && radius > 0) Cs2Ai.weaponSound(source, radius, sound);
    }
}
