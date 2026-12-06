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
        if (com.sandrone.cs2fairplay.FairPlayClient.recentRespawn()) {
            try {
                var mod = Class.forName("com.tacz.guns.entity.sync.ModSyncedEntityData");
                var dataType = Class.forName("com.tacz.guns.entity.sync.core.SyncedEntityData");
                Object data = dataType.getMethod("instance").invoke(null);
                var set = dataType.getMethod("set", net.minecraft.world.entity.Entity.class,
                        Class.forName("com.tacz.guns.entity.sync.core.SyncedDataKey"), Object.class);
                for (String key : new String[]{"SHOOT_COOL_DOWN_KEY", "DRAW_COOL_DOWN_KEY", "MELEE_COOL_DOWN_KEY"}) {
                    set.invoke(data, player, mod.getField(key).get(null), 0L);
                }
            } catch (Throwable ignored) {
            }
        }
        if (ProneClient.blocksHands(player)) {
            var result = ProneTaCZ.rejectedShot();
            if (result != null) ci.setReturnValue(result);
        }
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
