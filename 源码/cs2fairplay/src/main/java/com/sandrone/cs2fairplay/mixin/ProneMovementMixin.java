package com.sandrone.cs2fairplay.mixin;

import com.sandrone.cs2fairplay.ProneServer;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerGamePacketListenerImpl.class)
abstract class ProneMovementMixin {
    @Shadow public ServerPlayer player;
    @Shadow private Vec3 awaitingPositionFromClient;

    @Inject(method = "handleMovePlayer", at = @At("HEAD"), cancellable = true)
    private void cs2fairplay$lockRecoveryPacket(ServerboundMovePlayerPacket packet, CallbackInfo callback) {
        if (!player.getServer().isSameThread() || !packet.hasPosition() || !ProneServer.blocksMovement(player)) return;

        double x = packet.getX(player.getX());
        double y = packet.getY(player.getY());
        double z = packet.getZ(player.getZ());
        float yaw = packet.getYRot(player.getYRot());
        float pitch = packet.getXRot(player.getXRot());
        // Let vanilla validate malformed packets and handle packets that only change rotation.
        if (Double.isNaN(x) || Double.isNaN(y) || Double.isNaN(z)
                || !Float.isFinite(yaw) || !Float.isFinite(pitch)
                || (x == player.getX() && y == player.getY() && z == player.getZ())) return;

        if (awaitingPositionFromClient == null) {
            player.connection.teleport(player.getX(), player.getY(), player.getZ(),
                    Mth.wrapDegrees(yaw), Mth.wrapDegrees(pitch));
        }
        callback.cancel();
    }

    @Inject(method = "handleMovePlayer", at = @At("RETURN"))
    private void cs2fairplay$trackProneMovement(ServerboundMovePlayerPacket packet, CallbackInfo callback) {
        if (player.getServer().isSameThread()) ProneServer.moved(player);
    }
}
