package com.sandrone.cs2taczcompat.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.sandrone.cs2taczcompat.BulletFlight;
import com.sandrone.cs2taczcompat.Cs2TaCZCompat;
import java.util.Optional;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/** TaCZ queries current positions before it tests movement-adjusted boxes (#1190). */
@Pseudo
@Mixin(targets = Cs2TaCZCompat.TACZ_ENTITY_UTIL, remap = false)
abstract class TaCZHitQueryMixin {
    // One bounded world query per segment. Keep the ray, block clipping, predicate,
    // shooter/vehicle exclusions and each target's precise hit test in TaCZ.
    @ModifyArg(method = {"findEntityOnPath", "findEntitiesOnPath"},
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/AABB;inflate(D)Lnet/minecraft/world/phys/AABB;"),
            index = 0, require = 0)
    private static double cs2taczcompat$includeMovingTargets(double margin) {
        return Math.max(margin, Cs2TaCZCompat.HIT_QUERY_MARGIN);
    }

    @ModifyExpressionValue(method = "getHitResult", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/phys/AABB;clip(Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec3;)Ljava/util/Optional;"),
            require = 0)
    private static Optional<Vec3> cs2cover$hit(Optional<Vec3> hit, Projectile bullet, Entity candidate, Vec3 from, Vec3 to) {
        if (bullet instanceof BulletFlight.Carrier carrier && carrier.cs2cover$flight() != null)
            return carrier.cs2cover$flight().hit(candidate, hit, from, to);
        return hit;
    }
}
