package com.sandrone.cs2fairplay.mixin;

import com.sandrone.cs2fairplay.ProneServer;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerGamePacketListenerImpl.class)
abstract class ProneMovementMixin {
    @Shadow public ServerPlayer player;

    @Inject(method = "handleMovePlayer", at = @At("RETURN"))
    private void cs2fairplay$trackProneMovement(ServerboundMovePlayerPacket packet, CallbackInfo callback) {
        if (player.getServer().isSameThread()) ProneServer.moved(player);
    }
}
