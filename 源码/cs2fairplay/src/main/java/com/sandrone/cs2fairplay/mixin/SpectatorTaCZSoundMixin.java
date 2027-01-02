package com.sandrone.cs2fairplay.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.sandrone.cs2fairplay.SpectatorHands;
import com.tacz.guns.client.sound.GunSoundInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;

@Pseudo
@Mixin(targets = "com.tacz.guns.client.sound.SoundPlayManager", remap = false)
abstract class SpectatorTaCZSoundMixin {
    @WrapMethod(method = "playClientSound(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/resources/ResourceLocation;FFIZIZZ)Lcom/tacz/guns/client/sound/GunSoundInstance;", require = 0)
    private static GunSoundInstance cs2fairplay$useObservedShotSound(Entity shooter, ResourceLocation sound,
            float volume, float pitch, int distance, boolean attenuate, int limit, boolean follow, boolean relative,
            Operation<GunSoundInstance> original) {
        if (attenuate && follow && !relative && sound != null) {
            var replacement = SpectatorHands.shotSound(shooter, sound);
            if (replacement != null)
                return original.call(shooter, replacement.sound(), replacement.volume(), pitch, distance,
                        false, limit, false, true);
        }
        return original.call(shooter, sound, volume, pitch, distance, attenuate, limit, follow, relative);
    }
}
