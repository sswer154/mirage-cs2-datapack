package com.sandrone.cs2fairplay.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import com.sandrone.cs2fairplay.SpectatorHands;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.world.level.GameType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(GameRenderer.class)
abstract class SpectatorViewMixin {
    @WrapOperation(method = "renderItemInHand", at = @At(value = "INVOKE", target =
            "Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;getPlayerMode()Lnet/minecraft/world/level/GameType;"))
    private GameType cs2fairplay$allowObservedHands(MultiPlayerGameMode gameMode, Operation<GameType> original) {
        return SpectatorHands.target(Minecraft.getInstance()) != null ? GameType.ADVENTURE : original.call(gameMode);
    }

    @WrapOperation(method = "renderItemInHand", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/GameRenderer;bobView(Lcom/mojang/blaze3d/vertex/PoseStack;F)V"),
            require = 0)
    private void cs2fairplay$cancelObservedGunBobbing(GameRenderer renderer, PoseStack pose, float partialTick,
                                                      Operation<Void> original) {
        if (!SpectatorHands.isHoldingGun(Minecraft.getInstance())) {
            original.call(renderer, pose, partialTick);
        }
    }
}
