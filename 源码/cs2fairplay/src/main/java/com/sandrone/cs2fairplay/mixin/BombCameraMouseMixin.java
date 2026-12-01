package com.sandrone.cs2fairplay.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.sandrone.cs2fairplay.FairPlayClient;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(MouseHandler.class)
abstract class BombCameraMouseMixin {
    @WrapOperation(method = "turnPlayer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/player/LocalPlayer;turn(DD)V"))
    private void cs2fairplay$orbitBomb(LocalPlayer player, double horizontal, double vertical, Operation<Void> original) {
        if (!FairPlayClient.turnBombCamera(horizontal, vertical)) original.call(player, horizontal, vertical);
    }
}
