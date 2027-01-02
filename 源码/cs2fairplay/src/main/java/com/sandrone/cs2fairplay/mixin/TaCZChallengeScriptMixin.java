package com.sandrone.cs2fairplay.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.sandrone.cs2fairplay.ChallengeGuns;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

@Pseudo
@Mixin(targets = "com.tacz.guns.item.ModernKineticGunScriptAPI", remap = false)
abstract class TaCZChallengeScriptMixin {
    @Shadow(remap = false) private LivingEntity shooter;

    // Both defaultTickReload and the pack's Lua tick_reload read this same clock.
    @ModifyReturnValue(method = "getReloadTime()J", at = @At("RETURN"), require = 0)
    private long cs2fairplay$reloadProgress(long elapsed) {
        return ChallengeGuns.rules(shooter).reloadClock(elapsed);
    }

    @ModifyExpressionValue(method = "shootOnce", at = @At(value = "INVOKE",
            target = "Lcom/tacz/guns/resource/pojo/data/gun/GunData;getBurstShootInterval()J"), require = 0)
    private long cs2fairplay$burstStep(long interval) {
        return ChallengeGuns.rules(shooter).burstInterval(interval);
    }

    @ModifyExpressionValue(method = "getShootInterval", at = @At(value = "INVOKE",
            target = "Lcom/tacz/guns/resource/pojo/data/gun/BurstData;getMinInterval()D"), require = 0)
    private double cs2fairplay$burstGroup(double seconds) {
        return ChallengeGuns.rules(shooter).burstSeconds(seconds);
    }
}
