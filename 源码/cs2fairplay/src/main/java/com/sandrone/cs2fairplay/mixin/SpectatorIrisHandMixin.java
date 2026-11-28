package com.sandrone.cs2fairplay.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import com.sandrone.cs2fairplay.SpectatorHands;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.pathways.HandRenderer", remap = false)
abstract class SpectatorIrisHandMixin {
    @Shadow public abstract boolean isHandTranslucent(InteractionHand hand);
    @Shadow public abstract boolean isRenderingSolid();

    @WrapOperation(method = "canRender", at = @At(value = "INVOKE", target =
            "Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;getPlayerMode()Lnet/minecraft/world/level/GameType;"), require = 0)
    private GameType cs2fairplay$allowObservedHands(MultiPlayerGameMode gameMode, Operation<GameType> original) {
        return SpectatorHands.target(Minecraft.getInstance()) != null ? GameType.ADVENTURE : original.call(gameMode);
    }

    @WrapOperation(method = "isHandTranslucent", at = @At(value = "INVOKE", target =
            "Lnet/minecraft/client/player/LocalPlayer;getItemBySlot(Lnet/minecraft/world/entity/EquipmentSlot;)Lnet/minecraft/world/item/ItemStack;"),
            require = 0)
    private ItemStack cs2fairplay$observedItem(LocalPlayer player, EquipmentSlot slot, Operation<ItemStack> original) {
        var target = SpectatorHands.target(Minecraft.getInstance());
        return target != null ? target.getItemBySlot(slot) : original.call(player, slot);
    }

    @WrapOperation(method = {"renderSolid", "renderTranslucent"}, at = @At(value = "INVOKE", target =
            "Lnet/minecraft/client/renderer/ItemInHandRenderer;renderHandsWithItems(FLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource$BufferSource;Lnet/minecraft/client/player/LocalPlayer;I)V"),
            require = 0)
    private void cs2fairplay$drawObservedHands(ItemInHandRenderer renderer, float partialTick, PoseStack pose,
                                              MultiBufferSource.BufferSource buffers, LocalPlayer player, int light,
                                              Operation<Void> original) {
        var game = Minecraft.getInstance();
        var target = SpectatorHands.target(game);
        if (target == null) {
            original.call(renderer, partialTick, pose, buffers, player, light);
            return;
        }
        SpectatorHands.render(game, target, pose, buffers, partialTick,
                isRenderingSolid() != isHandTranslucent(InteractionHand.MAIN_HAND),
                isRenderingSolid() != isHandTranslucent(InteractionHand.OFF_HAND));
    }
}
