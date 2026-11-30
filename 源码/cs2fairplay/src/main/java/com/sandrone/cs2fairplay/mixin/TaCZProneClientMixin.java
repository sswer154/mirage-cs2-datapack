package com.sandrone.cs2fairplay.mixin;

import com.sandrone.cs2fairplay.ProneClient;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "com.tacz.guns.client.gameplay.LocalPlayerCrawl", remap = false)
abstract class TaCZProneClientMixin {
    @Shadow(remap = false) @Final private LocalPlayer player;
    @Shadow(remap = false) private boolean isCrawling;
    @Unique private boolean cs2fairplay$wasControlled;

    @Inject(method = "lambda$crawl$0(ZLcom/tacz/guns/client/resource/index/ClientGunIndex;)V",
            at = @At("HEAD"), cancellable = true)
    private void cs2fairplay$requestCrawl(boolean down, @Coerce Object gunIndex, CallbackInfo ci) {
        if (ProneClient.request(player, down)) ci.cancel();
    }

    @Inject(method = "tickCrawl()V", at = @At("HEAD"), cancellable = true)
    private void cs2fairplay$useServerPose(CallbackInfo ci) {
        boolean controlled = ProneClient.controlled(player);
        if (controlled || cs2fairplay$wasControlled) isCrawling = controlled && ProneClient.low(player);
        cs2fairplay$wasControlled = controlled;
        if (controlled) ci.cancel();
    }
}
