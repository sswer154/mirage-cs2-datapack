package com.sandrone.cs2shop.mixin;

import com.sandrone.cs2shop.LobbyRename;
import com.sandrone.cs2shop.ShopMenu;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerGamePacketListenerImpl.class)
abstract class LobbyMenuClickMixin {
    @Shadow public ServerPlayer player;

    @Inject(method = "handleContainerClick", at = @At("HEAD"), cancellable = true)
    private void cs2shop$spectatorLobby(ServerboundContainerClickPacket packet, CallbackInfo callback) {
        if (player.server.isSameThread() && LobbyRename.clickSpectator(player, packet)) callback.cancel();
    }

    @Inject(method = "handleContainerClick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerPlayer;resetLastActionTime()V"), cancellable = true)
    private void cs2shop$deathmatchPurchase(ServerboundContainerClickPacket packet, CallbackInfo callback) {
        if (player.containerMenu instanceof ShopMenu menu && menu.handleDeathmatchPurchaseClick(player, packet)) {
            callback.cancel();
        }
    }
}
