package com.sandrone.cs2fairplay.mixin;

import com.sandrone.cs2fairplay.HitClaim;
import com.sandrone.cs2fairplay.LagCompensation;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.AABB;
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
        LagCompensation.clearActiveOrigin();
    }

    @ModifyArg(
            method = {"findEntityOnPath", "findEntitiesOnPath"},
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/AABB;inflate(D)Lnet/minecraft/world/phys/AABB;"),
            index = 0,
            require = 0)
    private static double cs2fairplay$expandBroadphase(double value) {
        return LagCompensation.broadphaseInflate(CS2_ACTIVE_BULLET.get(), value);
    }

    @WrapOperation(method = "getHitResult", at = @At(value = "INVOKE",
            target = "Lcom/tacz/guns/util/HitboxHelper;getFixedBoundingBox(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/entity/Entity;)Lnet/minecraft/world/phys/AABB;"))
    private static AABB cs2fairplay$chooseMatchHitbox(Entity entity, Entity owner, Operation<AABB> original,
            @Local(argsOnly = true, ordinal = 0) Vec3 start, @Local(argsOnly = true, ordinal = 1) Vec3 end) {
        if (!(owner instanceof ServerPlayer shooter) || !LagCompensation.managesHitbox(entity, shooter)) {
            return original.call(entity, owner);
        }
        if (!LagCompensation.enabled()) {
            LagCompensation.clearActiveOrigin();
            return LagCompensation.uncompensatedBoundingBox(entity);
        }
        var bullet = CS2_ACTIVE_BULLET.get();
        int pausedTicks = 0;
        if (bullet instanceof HitClaim.Carrier carrier) {
            var flight = carrier.cs2fairplay$claim();
            pausedTicks = flight.pausedTicks();
            AABB verified = flight.boxFor(entity);
            if (verified != null) return verified;
        }
        return LagCompensation.matchBoundingBox(entity, shooter, start, end, pausedTicks);
    }

    // TaCZ tests the head in entity-local coordinates. Use the same pose as the body.
    @WrapOperation(method = "getHitResult", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/Entity;position()Lnet/minecraft/world/phys/Vec3;"), require = 0)
    private static Vec3 cs2fairplay$claimOrigin(Entity entity, Operation<Vec3> original) {
        if (CS2_ACTIVE_BULLET.get() instanceof HitClaim.Carrier carrier
                && carrier.cs2fairplay$claim().boxFor(entity) != null) {
            return carrier.cs2fairplay$claim().relativeOrigin(entity);
        }
        Vec3 rewoundOrigin = LagCompensation.activeRewindOrigin(entity);
        if (rewoundOrigin != null) {
            return rewoundOrigin;
        }
        return original.call(entity);
    }

    @Inject(method = "getHitResult", at = @At("RETURN"), require = 0)
    private static void cs2fairplay$recordHitLagComp(Projectile bulletEntity, Entity entity, Vec3 startVec, Vec3 endVec,
                                                     CallbackInfoReturnable<Object> cir) {
        if (cir.getReturnValue() != null) {
            LagCompensation.onBulletHitEntity(bulletEntity, entity);
        }
    }
}
