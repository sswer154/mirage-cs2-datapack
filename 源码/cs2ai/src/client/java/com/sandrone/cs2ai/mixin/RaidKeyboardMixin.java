package com.sandrone.cs2ai.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.mojang.blaze3d.platform.InputConstants;
import com.sandrone.cs2ai.RaidVision;
import com.sandrone.cs2ai.RaidVisionClient;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.KeyboardHandler;
import org.lwjgl.glfw.GLFW;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(KeyboardHandler.class)
abstract class RaidKeyboardMixin {
    @Shadow private long debugCrashKeyTime;
    @Shadow private boolean handledDebugKey;
    @Unique private boolean cs2ai$ignoreRelease;

    @Inject(method = "keyPress", at = @At("HEAD"), cancellable = true)
    private void cs2ai$debugKey(long window, int key, int scan, int action, int modifiers, CallbackInfo ci) {
        boolean playing = RaidVisionClient.blockDebug();
        // Do not swallow a fresh press outside a raid if a focus change lost the old release.
        if (key == GLFW.GLFW_KEY_F3 && action == GLFW.GLFW_PRESS) cs2ai$ignoreRelease = false;
        if (key == GLFW.GLFW_KEY_F3 && (playing || cs2ai$ignoreRelease)) {
            cs2ai$ignoreRelease = action != GLFW.GLFW_RELEASE;
            handledDebugKey = false;
            debugCrashKeyTime = -1L;
            if (!cs2ai$ignoreRelease) KeyMapping.set(InputConstants.getKey(key, scan), false);
            ci.cancel();
        } else if (playing && action != GLFW.GLFW_RELEASE && RaidVision.debugChord(key)
                && InputConstants.isKeyDown(window, GLFW.GLFW_KEY_F3)) {
            ci.cancel();
        }
    }

    // F3 is polled directly before vanilla dispatches chords (including Esc and C).
    // Mask the poll as well, including when F3 was already held on entry.
    @ModifyExpressionValue(method = "keyPress", at = @At(value = "INVOKE", ordinal = 0,
            target = "Lcom/mojang/blaze3d/platform/InputConstants;isKeyDown(JI)Z"))
    private boolean cs2ai$debugModifier(boolean held) {
        return held && !RaidVisionClient.blockDebug();
    }

    @Inject(method = "tick", at = @At("HEAD"))
    private void cs2ai$clearCrashCountdown(CallbackInfo ci) {
        if (RaidVisionClient.blockDebug()) debugCrashKeyTime = -1L;
    }
}
