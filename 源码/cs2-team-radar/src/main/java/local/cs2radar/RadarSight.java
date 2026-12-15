package local.cs2radar;

import java.lang.reflect.Method;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;

/**
 * Server-side line-of-sight and smoke/flash occlusion checks for fair radar spotting.
 * Soft-bridges cs2grenade when present without adding a hard compile/runtime dependency.
 */
final class RadarSight {
    static final double MAX_SPOT_DIST = 72.0;
    static final double MAX_SPOT_DIST_SQR = MAX_SPOT_DIST * MAX_SPOT_DIST;
    /** Cosine of half-FOV cone (72 deg half-angle -> 144 deg frontal arc). */
    static final double MIN_LOOK_DOT = Math.cos(Math.toRadians(72.0));

    private static volatile boolean resolved;
    private static Method solidWallBetween;
    private static Method smokeOccluded;
    private static Method currentFlash;
    private static Method flashAlpha;

    private RadarSight() {}

    private static void ensureBridge() {
        if (resolved) return;
        resolved = true;
        try {
            if (!ModList.get().isLoaded("cs2grenade")) return;
            var loader = RadarSight.class.getClassLoader();
            Class<?> geom = Class.forName("com.sandrone.cs2grenade.VisibilityGeometry", false, loader);
            solidWallBetween = geom.getMethod("solidWallBetween", Entity.class, Vec3.class, Vec3.class, boolean.class);
            Class<?> mgr = Class.forName("com.sandrone.cs2grenade.GrenadeManager", false, loader);
            smokeOccluded = mgr.getMethod("isRayOccludedBySmoke", ServerLevel.class, Vec3.class, Vec3.class);
            currentFlash = mgr.getMethod("currentFlash", ServerPlayer.class);
            Class<?> view = Class.forName("com.sandrone.cs2grenade.GrenadeManager$FlashView", false, loader);
            flashAlpha = view.getMethod("alpha");
        } catch (Throwable ignored) {
            solidWallBetween = null;
            smokeOccluded = null;
            currentFlash = null;
            flashAlpha = null;
        }
    }

    static boolean isBlinded(ServerPlayer viewer) {
        ensureBridge();
        if (currentFlash == null || flashAlpha == null) return false;
        try {
            Object view = currentFlash.invoke(null, viewer);
            if (view == null) return false;
            return ((Number) flashAlpha.invoke(view)).intValue() >= 180;
        } catch (Throwable ignored) {
            return false;
        }
    }

    static boolean canSpotEntity(ServerPlayer viewer, Entity target) {
        if (viewer == target || !viewer.isAlive() || viewer.isSpectator()
                || !target.isAlive() || target.isSpectator() || target.isInvisible()
                || viewer.level() != target.level()) {
            return false;
        }
        if (isBlinded(viewer)) return false;
        Vec3 eye = viewer.getEyePosition();
        var box = target.getBoundingBox();
        Vec3 center = box.getCenter();
        if (eye.distanceToSqr(center) > MAX_SPOT_DIST_SQR) return false;
        Vec3 look = viewer.getLookAngle();
        Vec3 toCenter = center.subtract(eye);
        double len = toCenter.length();
        if (len > 1.0e-4 && look.dot(toCenter) / len < MIN_LOOK_DOT) return false;

        if (target instanceof LivingEntity living) {
            Vec3 head = living.getEyePosition();
            Vec3 lower = new Vec3(center.x, box.minY + box.getYsize() * 0.28, center.z);
            return rayClear(viewer, eye, head) || rayClear(viewer, eye, center) || rayClear(viewer, eye, lower);
        }
        return rayClear(viewer, eye, center.add(0, 0.15, 0));
    }

    static boolean rayClear(ServerPlayer viewer, Vec3 start, Vec3 end) {
        if (blockedByWall(viewer, start, end)) return false;
        return !blockedBySmoke(viewer.serverLevel(), start, end);
    }

    private static boolean blockedByWall(ServerPlayer viewer, Vec3 start, Vec3 end) {
        ensureBridge();
        if (solidWallBetween != null) {
            try {
                return Boolean.TRUE.equals(solidWallBetween.invoke(null, viewer, start, end, Boolean.FALSE));
            } catch (Throwable ignored) {
                // Fall back to vanilla ray clip below.
            }
        }
        var level = viewer.level();
        var hit = level.clip(new ClipContext(start, end, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, viewer));
        if (hit.getType() != HitResult.Type.BLOCK
                || hit.getLocation().distanceToSqr(start) + 0.01 >= end.distanceToSqr(start)) {
            return false;
        }
        return level.getBlockState(hit.getBlockPos()).isSolidRender(level, hit.getBlockPos());
    }

    private static boolean blockedBySmoke(ServerLevel level, Vec3 start, Vec3 end) {
        ensureBridge();
        if (smokeOccluded == null) return false;
        try {
            return Boolean.TRUE.equals(smokeOccluded.invoke(null, level, start, end));
        } catch (Throwable ignored) {
            return false;
        }
    }
}
