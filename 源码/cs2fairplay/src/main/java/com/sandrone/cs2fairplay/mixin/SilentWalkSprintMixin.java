package com.sandrone.cs2fairplay.mixin;

import com.sandrone.cs2fairplay.SilentWalk;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LivingEntity.class)
abstract class SilentWalkSprintMixin {
    // Also covers double-tap sprint after the input event and server-side START_SPRINTING.
    @Inject(method = "setSprinting", at = @At("HEAD"), cancellable = true)
    private void cs2fairplay$blockSprint(boolean sprinting, CallbackInfo callback) {
        if (sprinting && (Object) this instanceof Player player && SilentWalk.active(player)) callback.cancel();
    }
}
