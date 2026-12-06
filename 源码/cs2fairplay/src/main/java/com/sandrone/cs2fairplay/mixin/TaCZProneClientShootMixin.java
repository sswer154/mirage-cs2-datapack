package com.sandrone.cs2fairplay.mixin;

import com.sandrone.cs2fairplay.ProneClient;
import com.sandrone.cs2fairplay.ProneTaCZ;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "com.tacz.guns.client.gameplay.LocalPlayerShoot", remap = false)
abstract class TaCZProneClientShootMixin {
    @Shadow(remap = false) @Final private LocalPlayer player;

    @Inject(method = "shoot()Lcom/tacz/guns/api/entity/ShootResult;", at = @At("HEAD"), cancellable = true)
    private void cs2fairplay$blockShot(CallbackInfoReturnable<Object> ci) {
        com.sandrone.cs2fairplay.Cs2FairPlay.LOGGER.info("[clientshoot] call held={} proneBlock={}",
                net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(player.getMainHandItem().getItem()),
                ProneClient.blocksHands(player));
        if (ProneClient.blocksHands(player)) {
            var result = ProneTaCZ.rejectedShot();
            if (result != null) ci.setReturnValue(result);
        }
    }

    @Inject(method = "shoot()Lcom/tacz/guns/api/entity/ShootResult;", at = @At("RETURN"), require = 0)
    private void cs2fairplay$logShotResult(CallbackInfoReturnable<Object> ci) {
        com.sandrone.cs2fairplay.Cs2FairPlay.LOGGER.info("[clientshoot] result={}", ci.getReturnValue());
    }

    @Inject(method = "chargeShoot(Z)Z", at = @At("HEAD"), cancellable = true)
    private void cs2fairplay$blockCharge(boolean down, CallbackInfoReturnable<Boolean> ci) {
        if (down && ProneClient.blocksHands(player)) ci.setReturnValue(false);
    }

    @Inject(method = "doShoot", at = @At("HEAD"), cancellable = true)
    private void cs2fairplay$blockQueuedShot(CallbackInfo ci) {
        if (ProneClient.blocksHands(player)) ci.cancel();
    }
}
