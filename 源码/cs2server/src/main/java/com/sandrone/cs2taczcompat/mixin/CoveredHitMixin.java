package com.sandrone.cs2taczcompat.mixin;

import com.sandrone.cs2taczcompat.BulletFlight;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.ClipContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/** FairPlay's compensating trace must still see hard cover behind a barrier. */
@Pseudo
@Mixin(targets = "com.sandrone.cs2fairplay.CoveredHit", remap = false)
abstract class CoveredHitMixin {
    @ModifyArg(method = "trace", at = @At(value = "INVOKE",
            target = "Lcom/tacz/guns/util/block/BlockRayTrace;rayTraceBlocks(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/level/ClipContext;)Lnet/minecraft/world/phys/BlockHitResult;"),
            index = 1, require = 0)
    private static ClipContext cs2cover$barrier(ClipContext original,
            @com.llamalad7.mixinextras.sugar.Local(argsOnly = true) Projectile bullet) {
        return BulletFlight.barriersOnly(bullet, original);
    }
}
