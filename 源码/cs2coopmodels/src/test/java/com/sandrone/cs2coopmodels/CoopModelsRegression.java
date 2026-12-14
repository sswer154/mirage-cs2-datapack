package com.sandrone.cs2coopmodels;

import java.util.Map;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Headless regression test for Co-op profile config, variant inference, and TaCZ hitbox geometry. */
public final class CoopModelsRegression {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void checkNear(double actual, double expected, double eps, String message) {
        if (Math.abs(actual - expected) > eps) {
            throw new AssertionError(message + " (expected=" + expected + ", actual=" + actual + ")");
        }
    }

    private static void verifyVariantInference() {
        check(CoopVariant.BOSS.equals(CoopVariant.inferFromChallengeProperties("封锁区守卫", true, false, 0.35)), "boss");
        check(CoopVariant.ELITE.equals(CoopVariant.inferFromChallengeProperties("精英重装感染体", true, false, 0.36)), "elite");
        check(CoopVariant.SPORE.equals(CoopVariant.inferFromChallengeProperties("§b荧光孢子体", false, false, 0.31)), "spore with color code");
        check(CoopVariant.SCREAMER.equals(CoopVariant.inferFromChallengeProperties("尖啸者", false, false, 0.325)), "screamer");
        check(CoopVariant.HEALER.equals(CoopVariant.inferFromChallengeProperties("医疗感染体", false, false, 0.315)), "healer");
        check(CoopVariant.SPLITTER.equals(CoopVariant.inferFromChallengeProperties("分裂者", false, false, 0.335)), "splitter");
        check(CoopVariant.SHADE.equals(CoopVariant.inferFromChallengeProperties("隐匿者", false, false, 0.39)), "shade");
        check(CoopVariant.HEAVY.equals(CoopVariant.inferFromChallengeProperties("", true, true, 0.30)), "heavy");
        check(CoopVariant.QUICK.equals(CoopVariant.inferFromChallengeProperties("", false, false, 0.40)), "quick");
        check(CoopVariant.NORMAL.equals(CoopVariant.inferFromChallengeProperties("", false, false, 0.35)), "normal");
    }

    private static void verifyProfileRoundTrip() {
        Map<String, CoopProfile> defaults = CoopProfile.defaultProfiles();
        check(defaults.size() == 10, "all 10 default profiles present");
        String json = CoopProfile.toJson(defaults);
        Map<String, CoopProfile> reloaded = CoopProfile.parseJson(json);
        check(reloaded.size() == 10, "reloaded 10 profiles");
        for (String id : CoopVariant.BUILT_IN) {
            check(defaults.get(id).equals(reloaded.get(id)), "round-trip equal for " + id);
        }

        String customJson = """
                {
                  "version": 1,
                  "profiles": {
                    "boss": {
                      "scale": 1.35,
                      "bodyWidth": 0.85,
                      "bodyHeight": 2.1,
                      "headMinY": 1.55,
                      "headMaxY": 2.15,
                      "headMinZ": 0.1,
                      "headMaxZ": 0.5,
                      "rotateHeadWithBody": true
                    },
                    "invalid_clamp": {
                      "scale": 99.0,
                      "headMinX": 0.5,
                      "headMaxX": -0.5
                    }
                  }
                }
                """;
        Map<String, CoopProfile> parsed = CoopProfile.parseJson(customJson);
        CoopProfile boss = parsed.get("boss");
        checkNear(boss.scale(), 1.35, 1e-5, "boss scale");
        checkNear(boss.bodyWidth(), 0.85, 1e-5, "boss bodyWidth");
        check(boss.rotateHeadWithBody(), "boss rotateHeadWithBody");
        CoopProfile clamped = parsed.get("invalid_clamp");
        checkNear(clamped.scale(), 3.0, 1e-5, "scale upper clamp");
        check(clamped.headMinX() <= clamped.headMaxX(), "inverted min/max X normalized");
    }

    private static void verifyHitboxGeometry() {
        AABB body = CoopHitboxResolver.buildBodyBox(new Vec3(10.0, 64.0, -5.0), 0.60f, 1.95f, 1.0f);
        checkNear(body.minX, 9.70, 1e-6, "body minX");
        checkNear(body.maxX, 10.30, 1e-6, "body maxX");
        checkNear(body.minY, 64.0, 1e-6, "body minY");
        checkNear(body.maxY, 65.95, 1e-6, "body maxY");

        AABB scaledBody = CoopHitboxResolver.buildBodyBox(Vec3.ZERO, 0.80f, 2.0f, 1.35f);
        checkNear(scaledBody.getXsize(), 0.80 * 1.35, 1e-5, "scaled body width");
        checkNear(scaledBody.getYsize(), 2.0 * 1.35, 1e-5, "scaled body height");

        // Forward-offset head (+0.30 Z) rotated with bodyYaw:
        // yaw=0 (south +Z): center = (0, +0.30)
        AABB headSouth = CoopHitboxResolver.buildHeadBoxLocal(-0.20f, 1.20f, 0.10f, 0.20f, 1.70f, 0.50f, 1.0f, 0.0f, true);
        checkNear((headSouth.minX + headSouth.maxX) * 0.5, 0.0, 1e-5, "yaw=0 cx");
        checkNear((headSouth.minZ + headSouth.maxZ) * 0.5, 0.30, 1e-5, "yaw=0 cz");
        check(headSouth.contains(0.0, 1.45, 0.30), "yaw=0 contains center");

        // yaw=90 (west -X): center = (-0.30, 0)
        AABB headWest = CoopHitboxResolver.buildHeadBoxLocal(-0.20f, 1.20f, 0.10f, 0.20f, 1.70f, 0.50f, 1.0f, 90.0f, true);
        checkNear((headWest.minX + headWest.maxX) * 0.5, -0.30, 1e-5, "yaw=90 cx");
        checkNear((headWest.minZ + headWest.maxZ) * 0.5, 0.0, 1e-5, "yaw=90 cz");

        // yaw=180 (north -Z): center = (0, -0.30)
        AABB headNorth = CoopHitboxResolver.buildHeadBoxLocal(-0.20f, 1.20f, 0.10f, 0.20f, 1.70f, 0.50f, 1.0f, 180.0f, true);
        checkNear((headNorth.minX + headNorth.maxX) * 0.5, 0.0, 1e-5, "yaw=180 cx");
        checkNear((headNorth.minZ + headNorth.maxZ) * 0.5, -0.30, 1e-5, "yaw=180 cz");

        // yaw=270 (east +X) at scale=1.5: center = (+0.45, 0), Y = [1.80, 2.55]
        AABB headEastScaled = CoopHitboxResolver.buildHeadBoxLocal(-0.20f, 1.20f, 0.10f, 0.20f, 1.70f, 0.50f, 1.5f, 270.0f, true);
        checkNear((headEastScaled.minX + headEastScaled.maxX) * 0.5, 0.45, 1e-5, "yaw=270 scaled cx");
        checkNear((headEastScaled.minZ + headEastScaled.maxZ) * 0.5, 0.0, 1e-5, "yaw=270 scaled cz");
        checkNear(headEastScaled.minY, 1.80, 1e-5, "scaled head minY");
        checkNear(headEastScaled.maxY, 2.55, 1e-5, "scaled head maxY");
    }

    public static void main(String[] args) {
        verifyVariantInference();
        verifyProfileRoundTrip();
        verifyHitboxGeometry();
        System.out.println("Coop models regression passed");
    }
}
