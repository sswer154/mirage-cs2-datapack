package com.sandrone.cs2fairplay.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.sandrone.cs2fairplay.SpectatorHands;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

@Pseudo
@Mixin(targets = "com.tacz.guns.client.event.ClientHitMark", remap = false)
abstract class SpectatorTaCZHitMixin {
    @WrapOperation(method = {"onEntityHurt", "onEntityKill"}, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/player/LocalPlayer;equals(Ljava/lang/Object;)Z"), require = 0)
    private static boolean cs2fairplay$forwardObservedHit(LocalPlayer self, Object attacker,
                                                         Operation<Boolean> original) {
        return original.call(self, attacker) || SpectatorHands.isWatchedAttacker(attacker);
    }
}
