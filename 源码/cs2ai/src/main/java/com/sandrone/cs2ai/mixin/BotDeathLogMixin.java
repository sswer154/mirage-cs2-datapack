package com.sandrone.cs2ai.mixin;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.sandrone.cs2ai.BotConfig;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import org.slf4j.Logger;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(LivingEntity.class)
abstract class BotDeathLogMixin {
    @WrapWithCondition(method = "die", at = @At(value = "INVOKE",
            target = "Lorg/slf4j/Logger;info(Ljava/lang/String;Ljava/lang/Object;Ljava/lang/Object;)V"))
    private boolean cs2ai$logNamedDeath(Logger logger, String message, Object entity, Object deathMessage) {
        // Vanilla logs after death listeners have already removed the mob from live rosters.
        if (!(entity instanceof Mob mob) || BotConfig.debugLogging()) return true;
        var tags = mob.getTags();
        return !tags.contains("cs2_training_bot") && !tags.contains("rainport_unit")
                && !tags.contains("cs2_hunt_mob") && !tags.contains("cs2_hunt_boss")
                && !mob.getPersistentData().hasUUID("Cs2ChallengeSession");
    }
}
