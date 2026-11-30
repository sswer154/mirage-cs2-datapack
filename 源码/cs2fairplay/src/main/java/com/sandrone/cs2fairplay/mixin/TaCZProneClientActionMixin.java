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
@Mixin(targets = {
        "com.tacz.guns.client.gameplay.LocalPlayerAim",
        "com.tacz.guns.client.gameplay.LocalPlayerShoot"
}, remap = false)
abstract class TaCZProneClientActionMixin {
    @Shadow @Final private LocalPlayer player;

    @Inject(method = "aim(Z)V", at = @At("HEAD"), cancellable = true, require = 0, expect = 0)
    private void cs2fairplay$blockAim(boolean aim, CallbackInfo ci) {
        if (aim && ProneClient.blocksHands(player)) ci.cancel();
    }

    @Inject(method = "getClientAimingProgress(F)F", at = @At("HEAD"), cancellable = true, require = 0, expect = 0)
    private void cs2fairplay$clearScope(float partialTick, CallbackInfoReturnable<Float> ci) {
        if (ProneClient.blocksHands(player)) ci.setReturnValue(0f);
    }

    @Inject(method = "shoot()Lcom/tacz/guns/api/entity/ShootResult;", at = @At("HEAD"), cancellable = true, require = 0, expect = 0)
    private void cs2fairplay$blockShot(CallbackInfoReturnable<Object> ci) {
        if (ProneClient.blocksHands(player)) {
            var result = ProneTaCZ.rejectedShot();
            if (result != null) ci.setReturnValue(result);
        }
    }

    @Inject(method = "chargeShoot(Z)Z", at = @At("HEAD"), cancellable = true, require = 0, expect = 0)
    private void cs2fairplay$blockCharge(boolean down, CallbackInfoReturnable<Boolean> ci) {
        if (ProneClient.blocksHands(player)) ci.setReturnValue(false);
    }

    @Inject(method = "doShoot", at = @At("HEAD"), cancellable = true, require = 0, expect = 0)
    private void cs2fairplay$blockQueuedShot(CallbackInfo ci) {
        if (ProneClient.blocksHands(player)) ci.cancel();
    }
}
