package com.sandrone.cs2fairplay.mixin;

import com.sandrone.cs2fairplay.FairPlayClient;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Flushes NEB's outbound queue immediately after LocalPlayer.sendPosition during active Bomb/DM matches
 * so client movement updates do not sit behind the 20ms gate (#1251).
 */
@Mixin(LocalPlayer.class)
abstract class ClientMoveFlushMixin {
    @Inject(method = "sendPosition", at = @At("RETURN"))
    private void cs2fairplay$flushAfterPosition(CallbackInfo ci) {
        FairPlayClient.afterSendPosition((LocalPlayer) (Object) this);
    }
}
