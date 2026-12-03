package com.sandrone.cs2fairplay.mixin;

import com.sandrone.cs2fairplay.LagCompensation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "com.tacz.guns.util.EntityUtil", remap = false)
abstract class TaCZLagCompEntityUtilMixin {
    @Unique
    private static final ThreadLocal<Projectile> CS2_ACTIVE_BULLET = new ThreadLocal<>();

    @Inject(method = {"findEntityOnPath", "findEntitiesOnPath"}, at = @At("HEAD"), require = 0)
    private static void cs2fairplay$enterPath(Projectile bulletEntity, Vec3 startVec, Vec3 endVec,
                                              CallbackInfoReturnable<?> cir) {
        CS2_ACTIVE_BULLET.set(bulletEntity);
    }

    @Inject(method = {"findEntityOnPath", "findEntitiesOnPath"}, at = @At("RETURN"), require = 0)
    private static void cs2fairplay$exitPath(Projectile bulletEntity, Vec3 startVec, Vec3 endVec,
                                             CallbackInfoReturnable<?> cir) {
        CS2_ACTIVE_BULLET.remove();
    }

    @ModifyArg(
            method = {"findEntityOnPath", "findEntitiesOnPath"},
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/AABB;inflate(D)Lnet/minecraft/world/phys/AABB;"),
            index = 0,
            require = 0)
    private static double cs2fairplay$expandBroadphase(double value) {
        return LagCompensation.broadphaseInflate(CS2_ACTIVE_BULLET.get(), value);
    }

    @Inject(method = "getHitResult", at = @At("RETURN"), require = 0)
    private static void cs2fairplay$recordHitLagComp(Projectile bulletEntity, Entity entity, Vec3 startVec, Vec3 endVec,
                                                     CallbackInfoReturnable<Object> cir) {
        if (cir.getReturnValue() != null) {
            LagCompensation.onBulletHitEntity(bulletEntity, entity);
        }
    }
}
