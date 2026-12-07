package com.sandrone.cs2ai.mixin;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.sandrone.cs2ai.BotConfig;
import net.minecraft.world.entity.LivingEntity;
import org.slf4j.Logger;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(LivingEntity.class)
abstract class BotDeathLogMixin {
    @WrapWithCondition(method = "die", at = @At(value = "INVOKE",
            target = "Lorg/slf4j/Logger;info(Ljava/lang/String;Ljava/lang/Object;Ljava/lang/Object;)V"))
    private boolean cs2ai$logNamedDeath(Logger logger, String message, Object entity, Object deathMessage) {
        return !(entity instanceof LivingEntity living && living.getTags().contains("cs2_training_bot"))
                || BotConfig.debugLogging();
    }
}
