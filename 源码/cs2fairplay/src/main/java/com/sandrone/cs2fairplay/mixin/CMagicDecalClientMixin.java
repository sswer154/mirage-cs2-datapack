package com.sandrone.cs2fairplay.mixin;

import java.util.ArrayDeque;
import java.util.Map;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "com.pltaube.cmagic.data.render.decal.DecalLayerHolder", remap = false)
abstract class CMagicDecalClientMixin {
    @Shadow @Final private Map<?, ArrayDeque<?>> backing;

    @Inject(method = "popLayerFromServerSync", at = @At("HEAD"), cancellable = true, require = 0)
    private void cs2fairplay$ignoreMissingPop(@Coerce Object face, CallbackInfo callback) {
        if (!backing.containsKey(face)) callback.cancel();
    }

    @Inject(method = "updateTopLayerFromServerSync", at = @At("HEAD"), cancellable = true, require = 0)
    private void cs2fairplay$ignoreMissingUpdate(@Coerce Object face, @Coerce Object decal, CallbackInfo callback) {
        if (!backing.containsKey(face)) callback.cancel();
    }
}
