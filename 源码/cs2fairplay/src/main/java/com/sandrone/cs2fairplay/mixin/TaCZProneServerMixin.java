package com.sandrone.cs2fairplay.mixin;

import com.sandrone.cs2fairplay.ProneServer;
import com.sandrone.cs2fairplay.ProneTaCZ;
import java.util.function.Supplier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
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
        "com.tacz.guns.entity.shooter.LivingEntityCrawl",
        "com.tacz.guns.entity.shooter.LivingEntityAim",
        "com.tacz.guns.entity.shooter.LivingEntityShoot"
}, remap = false)
abstract class TaCZProneServerMixin {
    @Shadow @Final private LivingEntity shooter;

    @Inject(method = "crawl(Z)V", at = @At("HEAD"), cancellable = true, require = 0, expect = 0)
    private void cs2fairplay$trackCrawlRequest(boolean down, CallbackInfo ci) {
        if (shooter instanceof ServerPlayer player && ProneServer.nativeRequest(player, down)) ci.cancel();
    }

    @Inject(method = "tickCrawling()V", at = @At("HEAD"), cancellable = true, require = 0, expect = 0)
    private void cs2fairplay$keepAuthoritativePose(CallbackInfo ci) {
        if (shooter instanceof ServerPlayer player && ProneServer.controlled(player)) ci.cancel();
    }

    @Inject(method = "aim(Z)V", at = @At("HEAD"), cancellable = true, require = 0, expect = 0)
    private void cs2fairplay$blockAim(boolean aiming, CallbackInfo ci) {
        if (aiming && shooter instanceof ServerPlayer player && ProneServer.blocksHands(player)) ci.cancel();
    }

    @Inject(method = "shoot(Ljava/util/function/Supplier;Ljava/util/function/Supplier;JFZ)Lcom/tacz/guns/api/entity/ShootResult;",
            at = @At("HEAD"), cancellable = true, require = 0, expect = 0)
    private void cs2fairplay$blockShot(Supplier<?> pitch, Supplier<?> yaw, long timestamp,
                                     float charge, boolean charged, CallbackInfoReturnable<Object> ci) {
        if (shooter instanceof ServerPlayer player && ProneServer.blocksHands(player)) {
            var result = ProneTaCZ.rejectedShot();
            if (result != null) ci.setReturnValue(result);
        }
    }
}
