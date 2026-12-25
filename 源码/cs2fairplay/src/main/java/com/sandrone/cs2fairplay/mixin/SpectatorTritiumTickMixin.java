package com.sandrone.cs2fairplay.mixin;

import com.sandrone.cs2fairplay.FairPlayClient;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "org.craftamethyst.tritium.helper.EntityTickHelper", remap = false)
abstract class SpectatorTritiumTickMixin {
    @Inject(method = "shouldSkipTick(Lnet/minecraft/world/entity/Entity;)Z", at = @At("HEAD"),
            cancellable = true, require = 0)
    private static void cs2fairplay$keepHighlightedTicking(Entity entity, CallbackInfoReturnable<Boolean> cir) {
        if (entity != null && entity.level().isClientSide() && FairPlayClient.shouldHighlightMatchPlayer(entity)) {
            cir.setReturnValue(false);
        }
    }
}
