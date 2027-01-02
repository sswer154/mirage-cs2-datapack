package com.sandrone.cs2fairplay.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.sandrone.cs2fairplay.ChallengeGuns;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

@Pseudo
@Mixin(targets = "com.tacz.guns.resource.pojo.data.gun.GunData", remap = false)
abstract class TaCZChallengeRateMixin {
    // 1.1.8 clamps the cache to 1200 *after* AttachmentPropertyEvent. Preserve that clamp for everyone else.
    @ModifyExpressionValue(method = "getShootInterval", at = @At(value = "CONSTANT", args = "intValue=1200"), require = 0)
    private int cs2fairplay$challengeLimit(int original, @Local(argsOnly = true) LivingEntity shooter) {
        return ChallengeGuns.rules(shooter).rateLimit(original);
    }

    @ModifyReturnValue(method = "getShootInterval", at = @At("RETURN"), require = 0)
    private long cs2fairplay$minimumInterval(long millis, @Local(argsOnly = true) LivingEntity shooter) {
        return ChallengeGuns.rules(shooter).interval(millis);
    }
}
