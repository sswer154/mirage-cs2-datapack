package com.sandrone.cs2fairplay.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.sandrone.cs2fairplay.ChallengeGuns;
import com.tacz.guns.api.item.gun.FireMode;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

@Pseudo
@Mixin(targets = "com.tacz.guns.entity.shooter.LivingEntityShoot", remap = false)
abstract class TaCZChallengeCooldownMixin {
    @Shadow(remap = false) @Final private LivingEntity shooter;

    // TaCZ computes the burst-group cooldown inside a static lambda without the shooter.
    // Both branches unbox their result here with the shooter, mode and elapsed time still in scope.
    @ModifyExpressionValue(method = "getShootCoolDown(J)J", at = @At(value = "INVOKE",
            target = "Ljava/lang/Long;longValue()J"), require = 2)
    private long cs2fairplay$validateCooldown(long remaining, @Local FireMode mode, @Local(ordinal = 1) long elapsed) {
        return ChallengeGuns.rules(shooter).serverCooldown(remaining, elapsed, mode == FireMode.BURST);
    }
}
