package com.sandrone.cs2taczcompat.mixin;

import com.sandrone.cs2taczcompat.Cs2TaCZCompat;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/** TaCZ queries current positions before it tests movement-adjusted boxes (#1190). */
@Mixin(targets = Cs2TaCZCompat.TACZ_ENTITY_UTIL, remap = false)
abstract class TaCZHitQueryMixin {
    // One bounded world query per segment. Keep the ray, block clipping, predicate,
    // shooter/vehicle exclusions and each target's precise hit test in TaCZ.
    @ModifyArg(method = {"findEntityOnPath", "findEntitiesOnPath"},
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/AABB;inflate(D)Lnet/minecraft/world/phys/AABB;"),
            index = 0, require = 2, allow = 2)
    private static double cs2taczcompat$includeMovingTargets(double margin) {
        return Math.max(margin, Cs2TaCZCompat.HIT_QUERY_MARGIN);
    }
}
