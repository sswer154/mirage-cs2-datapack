package com.sandrone.cs2coopmodels.mixin;

import com.sandrone.cs2coopmodels.CoopEnemyTracker;
import net.minecraft.world.entity.monster.Zombie;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Prevents tracked Co-op Challenge zombies from burning in sunlight without requiring sunblock helmets. */
@Mixin(Zombie.class)
abstract class ZombieSunBurnMixin {
    @Inject(method = "isSunSensitive", at = @At("HEAD"), cancellable = true)
    private void cs2coopmodels$suppressSunBurn(CallbackInfoReturnable<Boolean> cir) {
        Zombie self = (Zombie) (Object) this;
        if (!self.level().isClientSide() && CoopEnemyTracker.suppressSunBurn(self)) {
            cir.setReturnValue(false);
        }
    }
}
