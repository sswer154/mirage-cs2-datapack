package com.sandrone.cs2coopmodels.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import com.sandrone.cs2coopmodels.CoopEnemyTracker;
import com.sandrone.cs2coopmodels.CoopHitboxResolver;
import com.sandrone.cs2pve.hunt.HuntBossActor;
import com.sandrone.cs2pve.hunt.HuntMob;
import java.util.Optional;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Aligns TaCZ server-side bullet body & headshot AABBs to each Co-op enemy's configured 3D model profile.
 * Uses @Pseudo + require=0 so the mod still loads cleanly on clients or servers without TaCZ.
 */
@Pseudo
@Mixin(targets = "com.tacz.guns.util.EntityUtil", remap = false)
abstract class TaCZHitboxMixin {
    @WrapOperation(
            method = "getHitResult",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/world/phys/AABB;clip(Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec3;)Ljava/util/Optional;"),
            require = 0)
    private static Optional<Vec3> cs2coopmodels$clipParts(AABB fixed, Vec3 start, Vec3 end,
            Operation<Optional<Vec3>> original, @Local(argsOnly = true) Entity entity,
            @Local(argsOnly = true) Projectile projectile, @Share("coopHead") LocalRef<AABB> coopHead) {
        if (entity instanceof HuntBossActor actor) {
            // TaCZ otherwise applies its default husk headshot bonus on top of the Hunt part multiplier.
            coopHead.set(new AABB(-1, -128, -1, 1, -127, 1));
            return actor.clipShot(projectile, start, end);
        }
        var parts = CoopHitboxResolver.serverParts(entity, fixed);
        boolean hunt = entity instanceof HuntMob && !entity.level().isClientSide();
        if (parts == null) return original.call(hunt ? entity.getBoundingBox() : fixed, start, end);
        coopHead.set(parts.headLocal());
        var head = parts.headLocal().move(entity.position());
        var hit = CoopHitboxResolver.clip(parts.body(), head, start, end);
        if (hit.isPresent() || !hunt) return hit;

        var mob = (HuntMob) entity;
        var profile = CoopEnemyTracker.profileOf(mob);
        if (profile == null) return Optional.empty();
        var previous = mob.trail().clip(mob.level().getGameTime(), mob.position(), profile,
                mob.getScale(), parts.body(), start, end);
        if (previous == null) return Optional.empty();

        // The same part must be exposed both at the recorded hit and now. Never trade cover
        // for latency correction, even if the shot started on a previous tick.
        Vec3 present = previous.point().subtract(previous.shift());
        var owner = projectile.getOwner();
        Vec3 from = owner != null && owner.level() == entity.level() ? owner.getEyePosition() : start;
        if (entity.level().clip(new ClipContext(from, present, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, projectile)).getType() != HitResult.Type.MISS
                || entity.level().clip(new ClipContext(from, previous.point(), ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, projectile)).getType() != HitResult.Type.MISS) return Optional.empty();
        coopHead.set(previous.headLocal());
        return Optional.of(previous.point());
    }

    @WrapOperation(
            method = "getHitResult",
            at = @At(value = "INVOKE",
                    target = "Lcom/tacz/guns/config/util/HeadShotAABBConfigRead;getAABB(Lnet/minecraft/resources/ResourceLocation;)Lnet/minecraft/world/phys/AABB;"),
            require = 0)
    private static AABB cs2coopmodels$headHitbox(ResourceLocation entityTypeKey, Operation<AABB> original,
                                                 @Share("coopHead") LocalRef<AABB> coopHead) {
        // TaCZ tests hitPos - entity.position(). Reuse this invocation's corrected local box.
        AABB custom = coopHead.get();
        return custom != null ? CoopHitboxResolver.contactBounds(custom) : original.call(entityTypeKey);
    }
}
