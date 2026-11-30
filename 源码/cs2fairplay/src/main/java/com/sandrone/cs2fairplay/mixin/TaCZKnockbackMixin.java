package com.sandrone.cs2fairplay.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.sandrone.cs2fairplay.GunImpact;
import net.neoforged.neoforge.event.entity.living.LivingKnockBackEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

@Pseudo
@Mixin(targets = "com.tacz.guns.event.KnockbackChange", remap = false)
abstract class TaCZKnockbackMixin {
    @WrapOperation(method = "onKnockback", at = @At(value = "INVOKE", target =
            "Lnet/neoforged/neoforge/event/entity/living/LivingKnockBackEvent;setStrength(F)V"), require = 0)
    private static void cs2fairplay$scaleGunImpact(LivingKnockBackEvent event, float strength, Operation<Void> original) {
        original.call(event, GunImpact.adjust(event, strength));
    }
}
