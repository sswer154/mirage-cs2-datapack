package com.sandrone.cs2fairplay.mixin;

import com.sandrone.cs2fairplay.ProneServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "com.tacz.guns.entity.shooter.LivingEntityCrawl", remap = false)
abstract class TaCZProneServerCrawlMixin {
    @Shadow(remap = false) @Final private LivingEntity shooter;

    @Inject(method = "crawl(Z)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void cs2fairplay$trackCrawlRequest(boolean down, CallbackInfo ci) {
        if (shooter instanceof ServerPlayer player && ProneServer.nativeRequest(player, down)) ci.cancel();
    }

    @Inject(method = "tickCrawling()V", at = @At("HEAD"), cancellable = true, require = 0)
    private void cs2fairplay$keepAuthoritativePose(CallbackInfo ci) {
        if (shooter instanceof ServerPlayer player && ProneServer.controlled(player)) ci.cancel();
    }
}
