package com.sandrone.cs2grenade;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

public final class VisibilityGeometry {
    private VisibilityGeometry() {}

    public static boolean solidWallBetween(Entity viewer, Vec3 start, Vec3 end, boolean vanillaOnly) {
        var level = viewer.level();
        var hit = level.clip(new ClipContext(start, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, viewer));
        if (hit.getType() != HitResult.Type.BLOCK || hit.getLocation().distanceToSqr(start) + .01 >= end.distanceToSqr(start)) {
            return false;
        }
        var block = level.getBlockState(hit.getBlockPos());
        return block.isSolidRender(level, hit.getBlockPos())
                && (!vanillaOnly || BuiltInRegistries.BLOCK.getKey(block.getBlock()).getNamespace().equals("minecraft"));
    }
}
