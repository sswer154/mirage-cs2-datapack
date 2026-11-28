package com.sandrone.cs2fairplay.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.sandrone.cs2fairplay.SpectatorHands;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ItemInHandRenderer.class)
abstract class SpectatorHandPassMixin {
    @Inject(method = "renderHandsWithItems", at = @At("HEAD"), cancellable = true)
    private void cs2fairplay$drawObservedHands(float partialTick, PoseStack pose,
                                               MultiBufferSource.BufferSource buffers, LocalPlayer local,
                                               int light, CallbackInfo callback) {
        var game = Minecraft.getInstance();
        var target = SpectatorHands.target(game);
        if (target != null) {
            SpectatorHands.render(game, target, pose, buffers, partialTick, true, true);
            callback.cancel();
        }
    }
}
