package com.sandrone.cs2coopmodels.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.sandrone.cs2coopmodels.CoopHitboxResolver;
import java.util.Optional;
import net.minecraft.world.phys.Vec3;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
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
                    target = "Lcom/tacz/guns/util/HitboxHelper;getFixedBoundingBox(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/entity/Entity;)Lnet/minecraft/world/phys/AABB;"),
            require = 0)
    private static AABB cs2coopmodels$bodyHitbox(Entity entity, Entity owner, Operation<AABB> original) {
        AABB custom = CoopHitboxResolver.serverBodyBox(entity);
        return custom != null ? custom : original.call(entity, owner);
    }

    @WrapOperation(
            method = "getHitResult",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/world/phys/AABB;clip(Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec3;)Ljava/util/Optional;"),
            require = 0)
    private static Optional<Vec3> cs2coopmodels$clipParts(AABB envelope, Vec3 start, Vec3 end,
            Operation<Optional<Vec3>> original, @Local(argsOnly = true) Entity entity) {
        AABB head = CoopHitboxResolver.serverHeadBoxLocal(entity);
        return head == null ? original.call(envelope, start, end)
                : CoopHitboxResolver.clip(envelope, head.move(entity.position()), start, end);
    }

    @WrapOperation(
            method = "getHitResult",
            at = @At(value = "INVOKE",
                    target = "Lcom/tacz/guns/config/util/HeadShotAABBConfigRead;getAABB(Lnet/minecraft/resources/ResourceLocation;)Lnet/minecraft/world/phys/AABB;"),
            require = 0)
    private static AABB cs2coopmodels$headHitbox(ResourceLocation entityTypeKey, Operation<AABB> original,
                                                 @Local(argsOnly = true) Entity entity) {
        AABB custom = CoopHitboxResolver.serverHeadBoxLocal(entity);
        return custom != null ? CoopHitboxResolver.contactBounds(custom) : original.call(entityTypeKey);
    }
}
