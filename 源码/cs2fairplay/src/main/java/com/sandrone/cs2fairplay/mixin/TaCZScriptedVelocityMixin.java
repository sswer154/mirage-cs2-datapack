package com.sandrone.cs2fairplay.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.sandrone.cs2fairplay.ShotMotion;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/** Vector spread in TaCZ bypasses vanilla and adds the shooter's delta instead. */
@Pseudo
@Mixin(targets = "com.tacz.guns.entity.EntityKineticBullet", remap = false)
abstract class TaCZScriptedVelocityMixin {
    @ModifyExpressionValue(method = "shootFromRotation(Lnet/minecraft/world/entity/Entity;FFFFLorg/joml/Vector2d;)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;getDeltaMovement()Lnet/minecraft/world/phys/Vec3;"),
            require = 0)
    private Vec3 cs2fairplay$inheritScriptedVelocity(Vec3 movement, Entity shooter) {
        return ShotMotion.inherited((Projectile) (Object) this, shooter, movement);
    }
}
