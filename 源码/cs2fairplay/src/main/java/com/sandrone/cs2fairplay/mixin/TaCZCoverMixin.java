package com.sandrone.cs2fairplay.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.sandrone.cs2fairplay.CoveredHit;
import java.util.Optional;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/** Both single-target and piercing projectiles use this per-candidate clip in TaCZ 1.1.8 r6. */
@Pseudo
@Mixin(targets = "com.tacz.guns.util.EntityUtil", remap = false)
abstract class TaCZCoverMixin {
    @ModifyExpressionValue(method = "getHitResult", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/phys/AABB;clip(Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec3;)Ljava/util/Optional;"),
            require = 0)
    private static Optional<Vec3> cs2fairplay$checkCover(Optional<Vec3> hit, Projectile bullet, Entity entity,
                                                        Vec3 start, Vec3 end) {
        if (hit.isPresent() && entity instanceof ServerPlayer target
                && CoveredHit.reject(bullet, target, start, end)) return Optional.empty();
        return hit;
    }
}
