package com.sandrone.cs2coopmodels;

import java.util.Optional;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Single source of truth for Co-op enemy body & TaCZ headshot AABB geometry.
 * Shared between server-side TaCZHitboxMixin and client-side CoopHitboxDebugRenderer
 * so visual debug wireframes always match server bullet hit registration 1:1.
 */
public final class CoopHitboxResolver {
    private CoopHitboxResolver() {}

    /** Computes world-space body AABB for a tracked entity, or null to keep vanilla/TaCZ default. */
    public static AABB serverBodyBox(Entity entity) {
        if (!(entity instanceof LivingEntity living) || entity.level().isClientSide()) return null;
        CoopProfile profile = CoopEnemyTracker.profileOf(living);
        if (profile == null || !profile.useCustomHitbox()) return null;
        return buildBodyBox(living.position(), profile.bodyWidth(), profile.bodyHeight(), living.getScale());
    }

    /**
     * Computes entity-local headshot AABB (relative to entity.position()) for TaCZ's
     * EntityUtil.getHitResult check, or null to keep vanilla/TaCZ default.
     */
    public static AABB serverHeadBoxLocal(Entity entity) {
        if (!(entity instanceof LivingEntity living) || entity.level().isClientSide()) return null;
        CoopProfile profile = CoopEnemyTracker.profileOf(living);
        if (profile == null || !profile.useCustomHitbox()) return null;
        return buildHeadBoxLocal(
                profile.headMinX(), profile.headMinY(), profile.headMinZ(),
                profile.headMaxX(), profile.headMaxY(), profile.headMaxZ(),
                living.getScale(), living.yBodyRot, profile.rotateHeadWithBody());
    }

    /** The wider movement envelope must not intercept a ray before the much smaller head. */
    public static AABB torso(AABB envelope, AABB head) {
        return new AABB(envelope.minX, envelope.minY, envelope.minZ,
                envelope.maxX, Math.clamp(head.minY, envelope.minY, envelope.maxY), envelope.maxZ);
    }

    public static Optional<Vec3> clip(AABB envelope, AABB head, Vec3 start, Vec3 end) {
        Optional<Vec3> upper = head.clip(start, end);
        Optional<Vec3> lower = torso(envelope, head).clip(start, end);
        if (upper.isEmpty()) return lower;
        if (lower.isEmpty()) return upper;
        return start.distanceToSqr(upper.get()) <= start.distanceToSqr(lower.get()) ? upper : lower;
    }

    /** AABB.contains has an exclusive upper face; include contacts on all six faces. */
    public static AABB contactBounds(AABB head) {
        return head.inflate(1e-6);
    }

    public static AABB buildBodyBox(Vec3 origin, float bodyWidth, float bodyHeight, float scale) {
        double s = Math.max(0.1, scale);
        double halfW = (bodyWidth * s) * 0.5;
        double h = bodyHeight * s;
        return new AABB(
                origin.x - halfW, origin.y, origin.z - halfW,
                origin.x + halfW, origin.y + h, origin.z + halfW);
    }

    /**
     * Builds an entity-local AABB for headshot detection.
     * Coordinates are scaled by entity scale. When rotateWithBody is true, the local head box
     * center (cx = right, cz = forward) is rotated around Y by Minecraft's body yaw (degrees,
     * where 0 = +Z south, 90 = -X west, 180 = -Z north, 270 = +X east).
     */
    public static AABB buildHeadBoxLocal(
            float minX, float minY, float minZ,
            float maxX, float maxY, float maxZ,
            float scale, float bodyYawDegrees, boolean rotateWithBody) {
        double s = Math.max(0.1, scale);
        double cx = ((minX + maxX) * 0.5) * s;
        double cz = ((minZ + maxZ) * 0.5) * s;
        double hx = (Math.abs(maxX - minX) * 0.5) * s;
        double hz = (Math.abs(maxZ - minZ) * 0.5) * s;
        double y0 = minY * s;
        double y1 = maxY * s;

        double wx = cx;
        double wz = cz;
        if (rotateWithBody && (Math.abs(cx) > 1e-6 || Math.abs(cz) > 1e-6)) {
            double rad = Math.toRadians(bodyYawDegrees);
            double sin = Math.sin(rad);
            double cos = Math.cos(rad);
            // Minecraft facing basis: forward = (-sin, +cos), right = (-cos, -sin)
            // Here +Z is forward and +X is entity-left when yaw=0 (matching world +X at yaw=0):
            // worldX = cx * cos - cz * sin, worldZ = cx * sin + cz * cos
            wx = cx * cos - cz * sin;
            wz = cx * sin + cz * cos;
            // Expand horizontal AABB half-extents slightly if box is non-square when rotated
            double absCos = Math.abs(cos);
            double absSin = Math.abs(sin);
            double rHx = hx * absCos + hz * absSin;
            double rHz = hx * absSin + hz * absCos;
            hx = rHx;
            hz = rHz;
        }
        return new AABB(wx - hx, y0, wz - hz, wx + hx, y1, wz + hz);
    }
}
