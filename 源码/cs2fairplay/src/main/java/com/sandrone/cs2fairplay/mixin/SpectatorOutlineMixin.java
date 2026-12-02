package com.sandrone.cs2fairplay.mixin;

import com.sandrone.cs2fairplay.FairPlayClient;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Minecraft.class)
abstract class SpectatorOutlineMixin {
    @Inject(method = "shouldEntityAppearGlowing", at = @At("HEAD"), cancellable = true)
    private void cs2fairplay$highlightMatchPlayersForCaster(Entity entity, CallbackInfoReturnable<Boolean> cir) {
        if (FairPlayClient.shouldHighlightMatchPlayer(entity)) {
            cir.setReturnValue(true);
        }
    }

    @Redirect(method = "shouldEntityAppearGlowing", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/KeyMapping;isDown()Z"))
    private boolean cs2fairplay$restrictSpectatorOutlines(KeyMapping key) {
        return !FairPlayClient.watchingTeam() && key.isDown();
    }
}
