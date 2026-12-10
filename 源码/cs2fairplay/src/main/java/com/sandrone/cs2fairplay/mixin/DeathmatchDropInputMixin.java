package com.sandrone.cs2fairplay.mixin;

import com.sandrone.cs2fairplay.MatchFairPlay;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerGamePacketListenerImpl.class)
abstract class DeathmatchDropInputMixin {
    @Shadow public ServerPlayer player;

    // Block player-initiated drops before inventory changes. The toss event also fires for /give's
    // visual pickup item, so treating every toss as a player action would add a second copy.
    @Inject(method = "handlePlayerAction", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerPlayer;resetLastActionTime()V"), cancellable = true)
    private void cs2fairplay$blockHotbarDrop(ServerboundPlayerActionPacket packet, CallbackInfo callback) {
        var action = packet.getAction();
        if ((action == ServerboundPlayerActionPacket.Action.DROP_ITEM
                || action == ServerboundPlayerActionPacket.Action.DROP_ALL_ITEMS)
                && MatchFairPlay.blocksDeathmatchItemDrop(player)) {
            player.containerMenu.sendAllDataToRemote();
            callback.cancel();
        }
    }

    @Inject(method = "handleContainerClick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/inventory/AbstractContainerMenu;suppressRemoteUpdates()V"), cancellable = true)
    private void cs2fairplay$blockContainerDrop(ServerboundContainerClickPacket packet, CallbackInfo callback) {
        var click = packet.getClickType();
        boolean drop = click == ClickType.THROW || (click == ClickType.PICKUP
                && packet.getSlotNum() == AbstractContainerMenu.SLOT_CLICKED_OUTSIDE);
        if (drop && MatchFairPlay.blocksDeathmatchItemDrop(player)) {
            player.containerMenu.sendAllDataToRemote();
            callback.cancel();
        }
    }
}
