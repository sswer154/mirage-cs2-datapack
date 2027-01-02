package com.sandrone.cs2fairplay.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.sandrone.cs2fairplay.ChallengeGuns;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

@Pseudo
@Mixin(targets = "com.tacz.guns.client.gameplay.LocalPlayerShoot", remap = false)
abstract class TaCZChallengeClientMixin {
    @Shadow(remap = false) @Final private LocalPlayer player;

    @ModifyExpressionValue(method = "doShoot", at = @At(value = "INVOKE",
            target = "Lcom/tacz/guns/resource/pojo/data/gun/GunData;getBurstShootInterval()J"), require = 0)
    private long cs2fairplay$localBurstStep(long millis) {
        return ChallengeGuns.rules(player).burstInterval(millis);
    }

    @ModifyExpressionValue(method = "getCoolDown", at = @At(value = "INVOKE",
            target = "Lcom/tacz/guns/resource/pojo/data/gun/BurstData;getMinInterval()D"), require = 0)
    private double cs2fairplay$localBurstGroup(double seconds) {
        return ChallengeGuns.rules(player).burstSeconds(seconds);
    }
}
