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
    private static final double BOMB_RADIUS = 2.5;
    private static final double BOMB_COLLISION_MARGIN = 0.1;

    private SpectatorCamera() {}

    // Damp short gaps between vanilla remote movement updates. Never extrapolate,
    // never cross a solid face and never reuse the position of the previous player.
    static final class EyeTrack {
        private Vec3 eye;
        private int id;
        private long frame;

        void clear() { eye = null; }

        Vec3 step(int target, Vec3 position, long now) {
            long dt = now - frame;
            if (eye != null && id == target && dt >= 0 && dt < 100_000_000L
                    && eye.distanceToSqr(position) <= .36) {
                if (dt == 0) return eye;
                double t = 1 - Math.exp(-dt / 24_000_000.0);
                position = eye.lerp(position, t);
            }
            id = target;
            frame = now;
            return eye = position;
        }
    }

    static final EyeTrack TRACK = new EyeTrack();

    public static Player target(Camera camera) {
        var player = FairPlayClient.watchedPlayer(Minecraft.getInstance());
        return player != null && player == camera.getEntity() && !camera.isDetached() ? player : null;
    }

    public static Entity projectionTarget(Camera camera) {
        var entity = camera.getEntity();
        return FairPlayClient.bombCamera(entity) ? entity : target(camera);
    }

    public static Vec3 bombOrbitPosition(BlockGetter level, Entity anchor, float yaw, float pitch) {
        var center = anchor.position().add(0, 0.3, 0);
        var direction = Vec3.directionFromRotation(pitch, yaw).normalize().scale(-1);
        double distance = clipBombOrbit(level, anchor, center, direction, BOMB_RADIUS);
        // Check the camera volume as well as the center ray, so nearby corners cannot enter the view.
        for (int corner = 0; corner < 8 && distance > 0; corner++) {
            double x = (corner & 1) == 0 ? -BOMB_COLLISION_MARGIN : BOMB_COLLISION_MARGIN;
            double y = (corner & 2) == 0 ? -BOMB_COLLISION_MARGIN : BOMB_COLLISION_MARGIN;
            double z = (corner & 4) == 0 ? -BOMB_COLLISION_MARGIN : BOMB_COLLISION_MARGIN;
            distance = clipBombOrbit(level, anchor, center.add(x, y, z), direction, distance);
        }
        return center.add(direction.scale(distance));
    }

    private static double clipBombOrbit(BlockGetter level, Entity anchor, Vec3 start, Vec3 direction, double distance) {
        var path = new ClipContext(start, start.add(direction.scale(distance)),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, anchor);
        var hit = level.clip(path);
        return hit.getType() == HitResult.Type.MISS ? distance
                : Math.max(0, Math.min(distance, direction.dot(hit.getLocation().subtract(start)) - BOMB_COLLISION_MARGIN));
    }

    public static Vec3 eyePosition(Player target, Vec3 interpolated) {
        Vec3 current = target.getEyePosition();
        if (interpolated.distanceToSqr(current) > 4.0) {
            TRACK.clear();
            FairPlayClient.cameraJump(target.getId());
            return current;
        }
        interpolated = TRACK.step(target.getId(), interpolated, FairPlayClient.cameraFrame());
        if (interpolated.distanceToSqr(current) < CLEARANCE * CLEARANCE) return current;
        var level = target.level();
        var eye = new AABB(current, current).inflate(CLEARANCE);
        if (level.getBlockCollisions(target, eye).iterator().hasNext()) return current;
        var path = new ClipContext(current, interpolated, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, target);
        if (level.clip(path).getType() == HitResult.Type.MISS) return interpolated;
        TRACK.clear();
        return current;
    }

    /** Returns zero when the watched eye has too little clearance to render the scene safely. */
    public static float nearDistance(Camera camera, Entity target, float verticalFov, float aspect, float originalNear) {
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
