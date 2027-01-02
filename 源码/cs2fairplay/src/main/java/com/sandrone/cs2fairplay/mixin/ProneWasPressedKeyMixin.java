package com.sandrone.cs2fairplay.mixin;

import com.sandrone.cs2fairplay.ProneClient;
import com.sandrone.cs2fairplay.ProneServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "net.mcreator.pronewaspressed.network.ProneMessage", remap = false)
abstract class ProneWasPressedKeyMixin {
    @Inject(method = "pressAction(Lnet/minecraft/world/entity/player/Player;II)V", at = @At("HEAD"), cancellable = true, require = 0)
    private static void cs2fairplay$redirectKey(Player player, int event, int pressedMillis, CallbackInfo ci) {
        if (player == null || event != 0 && event != 1) return;
        boolean handled = player instanceof ServerPlayer server ? ProneServer.nativeRequest(server, event == 0)
                : player.level().isClientSide && ProneClient.requestFromKey(player, event == 0);
        if (handled) ci.cancel();
    }
}
