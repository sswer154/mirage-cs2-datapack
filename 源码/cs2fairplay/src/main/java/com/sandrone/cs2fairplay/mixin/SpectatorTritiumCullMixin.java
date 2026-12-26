package com.sandrone.cs2fairplay.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.sandrone.cs2fairplay.FairPlayClient;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import net.neoforged.fml.ModList;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Tritium checks RENDER_CACHE before shouldSkipTick and CullCache. For a roster-approved
 * entity only, fall back to the vanilla renderer's distance and frustum check on a cached miss.
 * Do not clear the shared caches while the culling worker can still be writing to them.
 */
@Mixin(EntityRenderDispatcher.class)
abstract class SpectatorTritiumCullMixin {
    @WrapMethod(method = "shouldRender")
    private boolean cs2fairplay$retryHighlighted(Entity entity, Frustum frustum, double x, double y, double z,
                                                Operation<Boolean> original) {
        if (original.call(entity, frustum, x, y, z)) return true;
        if (!FairPlayClient.shouldHighlightMatchPlayer(entity) || !ModList.get().isLoaded("tritium")) return false;
        var dispatcher = (EntityRenderDispatcher) (Object) this;
        return dispatcher.getRenderer(entity).shouldRender(entity, frustum, x, y, z);
    }
}
