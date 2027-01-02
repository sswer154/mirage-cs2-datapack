package com.sandrone.cs2fairplay.mixin;

import com.sandrone.cs2fairplay.ProneClient;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import com.llamalad7.mixinextras.sugar.Local;
import java.util.function.Consumer;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "com.tacz.guns.client.gameplay.LocalPlayerCrawl", remap = false)
abstract class TaCZProneClientMixin {
    @Shadow(remap = false) @Final private LocalPlayer player;
    @Shadow(remap = false) private boolean isCrawling;
    @Unique private boolean cs2fairplay$wasControlled;

    @ModifyArg(method = "crawl(Z)V", at = @At(value = "INVOKE",
            target = "Ljava/util/Optional;ifPresent(Ljava/util/function/Consumer;)V"), index = 0, require = 0)
    private Consumer<Object> cs2fairplay$requestCrawl(Consumer<Object> crawl, @Local(argsOnly = true) boolean down) {
        return gun -> {
            if (!ProneClient.request(player, down)) crawl.accept(gun);
        };
    }

    @Inject(method = "tickCrawl()V", at = @At("HEAD"), cancellable = true, require = 0)
    private void cs2fairplay$useServerPose(CallbackInfo ci) {
        boolean controlled = ProneClient.controlled(player);
        if (controlled || cs2fairplay$wasControlled) isCrawling = controlled && ProneClient.low(player);
        cs2fairplay$wasControlled = controlled;
        if (controlled) ci.cancel();
    }
}
