package com.sandrone.cs2ai.mixin;

import com.sandrone.cs2ai.RaidLoop;
import javax.annotation.Nullable;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundGameEventPacket;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerCommonPacketListenerImpl.class)
abstract class RaidAtmosphereMixin {
    // Preserve the game clock and send listener for both vanilla and NeoForge time updates.
    @ModifyVariable(method = "send(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketSendListener;)V",
            at = @At("HEAD"), argsOnly = true)
    private Packet<?> cs2ai$raidTime(Packet<?> packet) {
        if ((Object) this instanceof ServerGamePacketListenerImpl game
                && RaidLoop.interceptAtmospherePacket(game.player, packet)) {
            return RaidLoop.midnightPacket(packet);
        }
        return packet;
    }

    @Inject(method = "send(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketSendListener;)V",
            at = @At("HEAD"), cancellable = true)
    private void cs2ai$filterRaidAtmosphere(Packet<?> packet, @Nullable PacketSendListener listener, CallbackInfo ci) {
        if (packet instanceof ClientboundGameEventPacket
                && (Object) this instanceof ServerGamePacketListenerImpl game
                && RaidLoop.interceptAtmospherePacket(game.player, packet)) {
            ci.cancel();
        }
    }
}
