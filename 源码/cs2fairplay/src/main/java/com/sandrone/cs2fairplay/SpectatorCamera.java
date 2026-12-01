package com.sandrone.cs2fairplay;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

public final class SpectatorCamera {
    private static final double CLEARANCE = 0.0001;
    private static final double MAX_CLIP_SEARCH = 0.5;
    private static final float MIN_NEAR = 0.004f;

    private SpectatorCamera() {}

    public static Player target(Camera camera) {
        var player = FairPlayClient.watchedPlayer(Minecraft.getInstance());
        return player != null && player == camera.getEntity() && !camera.isDetached() ? player : null;
    }

    public static Vec3 bombEye(BlockGetter level, Entity anchor) {
        var center = anchor.position().add(0, 0.3, 0);
        var overhead = center.add(0, 1.5, 0);
        var ceiling = level.clip(new ClipContext(center, overhead, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, anchor));
        if (ceiling.getType() == HitResult.Type.MISS) return overhead;
        return new Vec3(center.x, Math.max(center.y, ceiling.getLocation().y - 0.15), center.z);
    }

    public static Vec3 eyePosition(Player target, Vec3 interpolated) {
        Vec3 current = target.getEyePosition();
        double distance = interpolated.distanceToSqr(current);
        if (distance < CLEARANCE * CLEARANCE) return current;
        if (distance > 4.0) return current;
        var level = target.level();
        var eye = new AABB(current, current).inflate(CLEARANCE);
        if (level.getBlockCollisions(target, eye).iterator().hasNext()) return current;
        var path = new ClipContext(current, interpolated, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, target);
        return level.clip(path).getType() == HitResult.Type.MISS ? interpolated : current;
    }

    /** Returns zero when the watched eye has too little clearance to render the scene safely. */
    public static float nearDistance(Camera camera, Player target, float verticalFov, float aspect, float originalNear) {
        double vertical = Math.tan(verticalFov / 2.0);
        double horizontal = vertical * aspect;
        double corner = Math.sqrt(1.0 + vertical * vertical + horizontal * horizontal);
        double radius = Math.min(MAX_CLIP_SEARCH, originalNear * corner + CLEARANCE);
        double distanceSquared = radius * radius;
        Vec3 eye = camera.getPosition();
        var search = new AABB(eye, eye).inflate(radius);
        // A sphere enclosing the near plane also covers oblique views and camera roll.
        for (var shape : target.level().getBlockCollisions(target, search)) {
            for (var box : shape.toAabbs()) {
                distanceSquared = Math.min(distanceSquared, box.distanceToSqr(eye));
            }
        }
        double safeNear = (Math.sqrt(distanceSquared) - CLEARANCE) / corner;
        return safeNear < MIN_NEAR ? 0f : (float) Math.min(originalNear, safeNear);
    }
}
