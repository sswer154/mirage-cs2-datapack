package com.sandrone.cs2fairplay.mixin;

import com.sandrone.cs2fairplay.FairPlayClient;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "org.craftamethyst.tritium.cull.CullCache", remap = false)
abstract class SpectatorTritiumCullMixin {
    @Inject(method = "cacheEntity(Lnet/minecraft/world/entity/Entity;Z)V", at = @At("HEAD"),
            cancellable = true, require = 0)
    private void cs2fairplay$skipCachingHighlightedAsCulled(Entity entity, boolean culled, CallbackInfo ci) {
        if (culled && entity != null && FairPlayClient.shouldHighlightMatchPlayer(entity)) {
            ci.cancel();
        }
    }
}
