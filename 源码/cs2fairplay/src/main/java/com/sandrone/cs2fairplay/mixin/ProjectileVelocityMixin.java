package com.sandrone.cs2fairplay.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.sandrone.cs2fairplay.ShotMotion;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Standard TaCZ shots call the vanilla scalar-spread overload. Non-TaCZ projectiles pass through. */
@Mixin(Projectile.class)
abstract class ProjectileVelocityMixin {
    @ModifyExpressionValue(method = "shootFromRotation", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/Entity;getKnownMovement()Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 cs2fairplay$inheritVelocity(Vec3 movement, Entity shooter) {
        return ShotMotion.inherited((Projectile) (Object) this, shooter, movement);
    }
}
