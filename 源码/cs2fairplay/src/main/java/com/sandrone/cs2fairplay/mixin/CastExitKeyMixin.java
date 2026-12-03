package com.sandrone.cs2fairplay.mixin;

import com.sandrone.cs2fairplay.FairPlayClient;
import net.minecraft.client.KeyboardHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(KeyboardHandler.class)
abstract class CastExitKeyMixin {
    @Inject(method = "keyPress", at = @At("HEAD"), cancellable = true)
    private void cs2fairplay$handleCastExit(long window, int key, int scanCode, int action, int modifiers, CallbackInfo callback) {
        if (FairPlayClient.handleCastExitKey(window, key, scanCode, action)) callback.cancel();
    }
}
