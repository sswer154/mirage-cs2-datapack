package com.sandrone.cs2fairplay.mixin;

import com.sandrone.cs2fairplay.FairPlayClient;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Entity.class)
abstract class SpectatorEntityGlowMixin {
    @Inject(method = "isCurrentlyGlowing", at = @At("HEAD"), cancellable = true)
    private void cs2fairplay$keepHighlightedEntityGlowing(CallbackInfoReturnable<Boolean> cir) {
        var self = (Entity) (Object) this;
        if (self.level().isClientSide() && FairPlayClient.shouldHighlightMatchPlayer(self)) {
            cir.setReturnValue(true);
        }
    }
}
