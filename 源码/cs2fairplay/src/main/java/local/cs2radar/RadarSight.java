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
    // RadarTerrain draws a 72 degree cone in total, not on each side of the observer.
    static final double MIN_LOOK_DOT = Math.cos(Math.toRadians(36.0));
    private static final double DROP_LOOK_DOT = Math.cos(Math.toRadians(72.0));

    private static volatile boolean resolved;
    private static boolean bridgeFailed;
    private static Method smokeOccluded;
    private static Method currentFlash;
    private static Method flashAlpha;

    private RadarSight() {}

    private static void ensureBridge() {
        if (resolved) return;
        try {
            if (!ModList.get().isLoaded("cs2grenade")) return;
            var loader = RadarSight.class.getClassLoader();
            Class<?> mgr = Class.forName("com.sandrone.cs2grenade.GrenadeManager", false, loader);
            smokeOccluded = mgr.getMethod("isRayOccludedBySmoke", ServerLevel.class, Vec3.class, Vec3.class);
            currentFlash = mgr.getMethod("currentFlash", ServerPlayer.class);
            Class<?> view = Class.forName("com.sandrone.cs2grenade.GrenadeManager$FlashView", false, loader);
            flashAlpha = view.getMethod("alpha");
        } catch (ReflectiveOperationException | LinkageError | RuntimeException error) {
            disableSpotting(error);
        } finally {
            resolved = true;
        }
    }

    private static void disableSpotting(Throwable error) {
        if (!bridgeFailed) {
            com.mojang.logging.LogUtils.getLogger().warn("Radar spotting suspended: smoke/flash check failed", error);
            bridgeFailed = true;
        }
    }

    static boolean isBlinded(ServerPlayer viewer) {
        ensureBridge();
        if (bridgeFailed) return true;
        if (currentFlash == null || flashAlpha == null) return false;
        try {
            Object view = currentFlash.invoke(null, viewer);
            if (view == null) return false;
            return ((Number) flashAlpha.invoke(view)).intValue() >= 180;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException error) {
            disableSpotting(error);
            return true;
        }
    }

    static boolean inView(Vec3 look, Vec3 delta) {
        double distanceSq = delta.lengthSqr();
        return distanceSq > 1.0e-8 && distanceSq <= MAX_SPOT_DIST_SQR
                && look.dot(delta) >= MIN_LOOK_DOT * Math.sqrt(distanceSq);
    }

    private static boolean seesPoint(ServerPlayer viewer, Vec3 eye, Vec3 look, Vec3 point) {
        // The very same point must be both in view and unobstructed.
        return inView(look, point.subtract(eye)) && rayClear(viewer, eye, point);
    }

    static boolean canSpotEntity(ServerPlayer viewer, Entity target) {
        if (viewer == target || !viewer.isAlive() || viewer.isSpectator() || viewer.getCamera() != viewer
                || !target.isAlive() || target.isSpectator() || target.isInvisible()
                || viewer.level() != target.level() || isBlinded(viewer)) return false;
        Vec3 eye = viewer.getEyePosition();
        Vec3 look = viewer.getLookAngle();
        var box = target.getBoundingBox();
        Vec3 center = box.getCenter();
        if (target instanceof LivingEntity living) {
            Vec3 lower = new Vec3(center.x, box.minY + box.getYsize() * 0.28, center.z);
            return seesPoint(viewer, eye, look, living.getEyePosition())
                    || seesPoint(viewer, eye, look, center)
                    || seesPoint(viewer, eye, look, lower);
        }
        // Dropped C4 has a separate discovery rule. Keep its existing angle.
        Vec3 delta = center.subtract(eye);
        return delta.lengthSqr() <= MAX_SPOT_DIST_SQR && look.dot(delta) >= DROP_LOOK_DOT * delta.length()
                && rayClear(viewer, eye, center.add(0, 0.15, 0));
    }

    static boolean rayClear(ServerPlayer viewer, Vec3 start, Vec3 end) {
        // VISUAL ignores clear glass, continues to the next wall, and intersects the actual
        // shapes of doors/slabs. A non-full first collider is not proof of an open sightline.
        var hit = viewer.level().clip(new ClipContext(start, end, ClipContext.Block.VISUAL,
                ClipContext.Fluid.NONE, viewer));
        return hit.getType() == HitResult.Type.MISS && !blockedBySmoke(viewer.serverLevel(), start, end);
    }

    private static boolean blockedBySmoke(ServerLevel level, Vec3 start, Vec3 end) {
        ensureBridge();
        if (bridgeFailed) return true;
        if (smokeOccluded == null) return false;
        try {
            return Boolean.TRUE.equals(smokeOccluded.invoke(null, level, start, end));
        } catch (ReflectiveOperationException | LinkageError | RuntimeException error) {
            disableSpotting(error);
            return true;
        }
    }
}
