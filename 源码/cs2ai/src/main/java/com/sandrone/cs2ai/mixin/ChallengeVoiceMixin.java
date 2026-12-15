package com.sandrone.cs2ai.mixin;

import com.sandrone.cs2ai.BotConfig;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Zombie;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Fair Play uses vanilla zombies and husks for challenge waves. Match only its session-owned mobs. */
@Mixin(LivingEntity.class)
abstract class ChallengeVoiceMixin {
    @Inject(method = "makeSound", at = @At("HEAD"), cancellable = true)
    private void cs2ai$challengeVoices(SoundEvent sound, CallbackInfo callback) {
        if (!((Object) this instanceof Zombie mob) || BotConfig.vanillaVoices()) return;
        if (sound != SoundEvents.ZOMBIE_AMBIENT && sound != SoundEvents.ZOMBIE_HURT && sound != SoundEvents.ZOMBIE_DEATH
                && sound != SoundEvents.HUSK_AMBIENT && sound != SoundEvents.HUSK_HURT && sound != SoundEvents.HUSK_DEATH) return;
        if (mob.getPersistentData().hasUUID("Cs2ChallengeSession")) callback.cancel();
    }
}
