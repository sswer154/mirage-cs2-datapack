package com.sandrone.cs2fairplay;

import com.sandrone.cs2grenade.GrenadeManager;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;

/** Optional server-side bridge to cs2grenade active smoke volumes (#600). */
final class SmokeOcclusion {
    private static volatile Boolean supported;

    private SmokeOcclusion() {}

    static boolean hasActiveSmoke(ServerLevel level) {
        if (level == null || !isSupported()) return false;
        try {
            return Bridge.hasActiveSmoke(level);
        } catch (LinkageError error) {
            supported = Boolean.FALSE;
            return false;
        }
    }

    static boolean occluded(ServerLevel level, Vec3 start, Vec3 end) {
        if (level == null || !isSupported()) return false;
        try {
            return Bridge.isRayOccludedBySmoke(level, start, end);
        } catch (LinkageError error) {
            supported = Boolean.FALSE;
            return false;
        }
    }

    private static boolean isSupported() {
        Boolean cached = supported;
        if (cached != null) return cached;
        boolean ok = false;
        if (ModList.get().isLoaded("cs2grenade")) {
            try {
                Class<?> mgr = Class.forName("com.sandrone.cs2grenade.GrenadeManager", false,
                        SmokeOcclusion.class.getClassLoader());
                mgr.getMethod("isRayOccludedBySmoke", ServerLevel.class, Vec3.class, Vec3.class);
                mgr.getMethod("hasActiveSmoke", ServerLevel.class);
                ok = true;
            } catch (ReflectiveOperationException | LinkageError ignored) {
                ok = false;
            }
        }
        supported = ok;
        return ok;
    }

    private static final class Bridge {
        static boolean hasActiveSmoke(ServerLevel level) {
            return GrenadeManager.hasActiveSmoke(level);
        }

        static boolean isRayOccludedBySmoke(ServerLevel level, Vec3 start, Vec3 end) {
            return GrenadeManager.isRayOccludedBySmoke(level, start, end);
        }
    }
}
