package com.sandrone.cs2fairplay.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.sandrone.cs2fairplay.ChallengeGuns;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

@Pseudo
@Mixin(targets = "com.tacz.guns.entity.shooter.LivingEntityAmmoCheck", remap = false)
abstract class TaCZFrenzyAmmoMixin {
    @Shadow(remap = false) @Final private LivingEntity shooter;

    @ModifyReturnValue(method = "consumesAmmoOrNot", at = @At("RETURN"), require = 0)
    private boolean cs2fairplay$frenzyNoAmmoConsume(boolean original) {
        return original && !ChallengeGuns.rules(shooter).noAmmoConsume();
    }
}
