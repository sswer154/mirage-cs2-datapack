package com.sandrone.cs2coopmodels;

import com.sandrone.cs2coopmodels.client.ClientEnemyState;
import com.sandrone.cs2coopmodels.client.CoopPoseRegression;
import io.netty.buffer.Unpooled;
import java.io.IOException;
import java.util.HashSet;
import java.util.Map;
import java.util.UUID;
import javax.imageio.ImageIO;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Headless regression test for Co-op profile config, variant inference, and TaCZ hitbox geometry. */
public final class CoopModelsRegression {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void checkNear(double actual, double expected, double eps, String message) {
        if (!Double.isFinite(actual) || Math.abs(actual - expected) > eps) {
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

    private static void verifyHuntHeight() {
        var profile = CoopProfile.get(CoopVariant.HUNT_RUNNER);
        float scale = profile.scale();
        var old = new Vec3(5, 222, 5);
        var body = CoopHitboxResolver.buildBodyBox(old, profile.bodyWidth(), profile.bodyHeight(), scale);
        var head = CoopHitboxResolver.headAt(profile, scale, 0).move(old);
        for (int dir : new int[]{-1, 1}) {
            for (double dy : new double[]{0, -.16, -.24, .30, .35}) {
                var trail = new HuntTrail();
                var feet = old.add(dir * .36, dy, 0);
                var current = body.move(feet.subtract(old));
                trail.record(1, old, feet, 0);
                // A trailing ray that can only touch the recorded pose, not its midpoint or current pose.
                for (int i = 1; i <= 225; ++i) {
                    var from = old.add(-dir * .13, i / 100., -4);
                    var to = from.add(0, 0, 8);
                    var expected = CoopHitboxResolver.clip(body, head, from, to);
                    var hit = trail.clip(1, feet, profile, scale, current, from, to);
                    check((hit != null) == expected.isPresent(), "historical hit at height " + i + " dy=" + dy);
                    if (hit == null) continue;
                    checkNear(hit.point().distanceTo(expected.get()), 0, 1e-6, "old contact");
                    check(CoopHitboxResolver.contactBounds(hit.headLocal()).contains(hit.point().subtract(feet))
                            == CoopHitboxResolver.contactBounds(head).contains(expected.get()), "old head and torso");
                    checkNear(hit.point().subtract(hit.shift()).y, expected.get().y + dy, 1e-6,
                            "cover must be checked at the corresponding current height");
                }
            }
        }
        var trail = new HuntTrail();
        trail.record(2, old.add(-.52, -.22, 0), old, 0);
        var from = old.add(-.28, .8, -4);
        var mid = trail.clip(2, old, profile, scale, body, from, from.add(0, 0, 8));
        check(mid != null, "intermediate contact");
        checkNear(mid.shift().y, -.11, 1e-6, "midpoint interpolates vertical motion");
    }

    private static void verifyHuntMotion() {
        verifyHuntHeight();
        var profile = CoopProfile.get(CoopVariant.HUNT_RUNNER);
        float scale = profile.scale();
        var feet = new Vec3(-40, 64, 3);
        var body = CoopHitboxResolver.buildBodyBox(feet, profile.bodyWidth(), profile.bodyHeight(), scale);
        for (int dir : new int[]{-1, 1}) {
            var trail = new HuntTrail();
            double step = dir * .30;
            for (int i = 0; i < 5; i++) {
                trail.record(i, feet.add((i - 5) * step, 0, 0), feet.add((i - 4) * step, 0, 0), 0);
            }
            for (double height : new double[]{.8, 1.75 * scale}) {
                var start = feet.add(-4.5 * step, height, -4);
                var end = start.add(0, 0, 8);
                check(CoopHitboxResolver.clip(body, CoopHitboxResolver.headAt(profile, scale, 0).move(feet),
                        start, end).isEmpty(), "trailing shot misses present pose");
                var old = trail.clip(4, feet, profile, scale, body, start, end);
                check(old != null, "recorded pose covers interpolated runner");
                check(CoopHitboxResolver.contactBounds(old.headLocal()).contains(old.point().subtract(feet))
                        == (height > 1), "head test uses the same pose as contact");
                check(trail.clip(6, feet, profile, scale, body, start, end) == null, "stale server tick");
                check(trail.clip(5, feet.add(8, 0, 0), profile, scale, body, start, end) == null, "teleport before tick");
                check(trail.clip(4, feet, profile, scale, body, start.add(-dir, 0, 0),
                        end.add(-dir, 0, 0)) == null, "no extrapolated hit");
            }
            var s = feet.add(-4 * step, .8, -4);
            var e = s.add(0, 0, 8);
            Vec3 reverse = feet.add(-step, 0, 0);
            trail.record(5, feet, reverse, 180);
            check(trail.clip(5, reverse, profile, scale, body.move(-step, 0, 0), s, e) == null, "old leg after reversal");
            for (int i = 6; i <= 10; ++i) trail.record(i, reverse, reverse, 180);
            check(trail.clip(10, reverse, profile, scale, body, s, e) == null, "idle trail expires");
        }
        var trail = new HuntTrail();
        for (double speed : new double[]{.55, .60}) {
            for (int i = 0; i < 5; ++i) {
                trail.record(i, feet.add((i - 5) * speed, 0, 0), feet.add((i - 4) * speed, 0, 0), 0);
            }
            for (int x = 25; x <= 165; ++x) {
                var from = feet.add(-x / 100., 1.75 * scale, -4);
                check(trail.clip(4, feet, profile, scale, body, from, from.add(0, 0, 8)) != null,
                        "no gaps between fast head samples " + speed + "/" + x);
            }
            trail.record(5, feet, feet, 0);
            var reverse = feet.add(-.1, 0, 0);
            trail.record(6, feet, reverse, 180);
            check(trail.clip(6, reverse, profile, scale, body.move(-.1, 0, 0), feet.add(-1, .8, -4),
                    feet.add(-1, .8, 4)) == null, "reversal after a pause clears the trail");
        }
        for (Vec3 motion : new Vec3[]{new Vec3(.7, 0, 0), new Vec3(.41, .4, 0),
                new Vec3(4, 0, 0), new Vec3(Double.NaN, 0, 0)}) {
            var from = feet.subtract(motion);
            trail.record(30, from, feet, 0);
            check(trail.clip(30, feet, profile, scale, body, from.add(0, .8, -3),
                    from.add(0, .8, 3)) == null, "reject jump, teleport and nonfinite position");
        }
        for (int i = 0; i < 5; i++) {
            trail.record(i, feet.add((i-5)*.3, 0, (i-5)*.3), feet.add((i-4)*.3, 0, (i-4)*.3), 0);
        }
        check(trail.clip(4, feet, profile, scale, body, feet.add(-1.2, .8, -.25),
                feet.add(-1.2, .8, .25)) == null, "diagonal trail does not fill the enclosing rectangle");
    }

    private static void verifyMovingHitboxes() {
        Vec3 feet = new Vec3(-128.375, 70, 233.5);
        for (var p : CoopProfile.defaultProfiles().values()) {
            float scale = p.scale();
            AABB body = CoopHitboxResolver.buildBodyBox(feet, p.bodyWidth(), p.bodyHeight(), scale);
            AABB head = CoopHitboxResolver.buildHeadBoxLocal(p.headMinX(), p.headMinY(), p.headMinZ(),
                    p.headMaxX(), p.headMaxY(), p.headMaxZ(), scale, 0, false);
            // The entity dimensions may differ from the configured profile.
            AABB current = body.inflate(.01, .02, .01);
            for (double dir : new double[]{1, -1}) {
                // TaCZ 1.1.8 hotfix r6 at 0.20 blocks/tick, tested in both directions.
                AABB fixed = current.expandTowards(.2 * dir, 0, 0).move(-dir, 0, 0);
                var parts = CoopHitboxResolver.align(body, head, current, fixed);
                AABB upper = parts.headLocal().move(feet);
                double x = feet.x - .9 * dir;
                checkNear(parts.body().getCenter().x, x, 1e-7, "corrected torso center");
                checkNear(upper.getCenter().x, x, 1e-7, "corrected head center");
                checkNear(parts.body().getXsize(), body.getXsize() + .2, 1e-7, "swept profile width");
                checkNear(upper.getXsize(), head.getXsize() + .2, 1e-7, "swept head width");
                for (boolean high : new boolean[]{true, false}) {
                    Vec3 aim = new Vec3(x, feet.y + (high ? p.eyeHeight() : 1.0) * scale, feet.z);
                    Vec3 from = aim.add(0, 0, -10);
                    Vec3 hit = CoopHitboxResolver.clip(parts.body(), upper, from, aim).orElseThrow();
                    check(CoopHitboxResolver.contactBounds(parts.headLocal()).contains(hit.subtract(feet)) == high,
                            "TaCZ head classification " + p.id());
                    check(CoopHitboxResolver.clip(parts.body(), upper, from, aim.add(0, 0, -2)).isEmpty(),
                            "wall-clipped ray stays short");
                    Vec3 oldAim = new Vec3(feet.x, aim.y, aim.z);
                    check(CoopHitboxResolver.clip(parts.body(), upper, oldAim.add(0, 0, -10), oldAim).isEmpty(),
                            "no second hit at uncorrected position");
                }
                var stopped = CoopHitboxResolver.align(body, head, current, current);
                check(stopped.body().equals(body) && stopped.headLocal().equals(head), "stop clears all motion");
            }
            AABB rotated = CoopHitboxResolver.buildHeadBoxLocal(-.2f, 1.2f, .1f, .2f, 1.7f, .5f, scale, 90, true);
            var step = CoopHitboxResolver.align(body, rotated, current,
                    current.expandTowards(0, .12, -.14).move(0, -.6, .7));
            checkNear(step.headLocal().getCenter().x, -.3 * scale, 1e-6, "yaw retained");
            checkNear(step.headLocal().getCenter().z, .63, 1e-6, "Z shift applied after scaling");
            checkNear(step.headLocal().minY, rotated.minY - .6, 1e-7, "vertical head shift");
            checkNear(step.body().maxY, body.maxY - .48, 1e-7, "vertical torso sweep");
            for (AABB invalid : new AABB[]{current.move(0, 0, 64), current.move(Double.NaN, 0, 0),
                    current.move(0, Double.POSITIVE_INFINITY, 0), current.inflate(8)}) {
                var safe = CoopHitboxResolver.align(body, head, current, invalid);
                check(safe.body().equals(body) && safe.headLocal().equals(head), "invalid shifts reset both parts");
            }
        }
    }

    private static void verifyNewDefaultsAndMigration() {
        Map<String, Float> sizes = Map.of(
                "normal", 1f, "quick", .88f, "shade", .98f, "screamer", 1.02f, "healer", 1.02f,
                "spore", 1.04f, "splitter", 1.08f, "heavy", 1.18f, "elite", 1.32f, "boss", 1.60f);
        Vec3 feet = new Vec3(-128.375, 70, 233.5);
        for (var p : CoopProfile.defaultProfiles().values()) {
            checkNear(p.scale(), sizes.get(p.id()), 1e-5, p.id() + " scale");
            check(p.hideVanillaArmor() && p.useCustomHitbox(), p.id() + " built-in custom mesh");
            AABB body = CoopHitboxResolver.buildBodyBox(feet, p.bodyWidth(), p.bodyHeight(), p.scale());
            AABB head = CoopHitboxResolver.buildHeadBoxLocal(p.headMinX(), p.headMinY(), p.headMinZ(),
                    p.headMaxX(), p.headMaxY(), p.headMaxZ(), p.scale(), 0, p.rotateHeadWithBody()).move(feet);
            Vec3 eye = feet.add(0, p.eyeHeight() * p.scale(), 0);
            checkNear(head.getCenter().y, eye.y, 1e-5, "head aligned to eye");
            checkNear(head.maxY, body.maxY, 1e-5, "head top aligned to broad phase");
            for (Vec3 side : new Vec3[]{new Vec3(-3, 0, 0), new Vec3(3, 0, 0), new Vec3(0, 0, -3),
                    new Vec3(0, 0, 3), new Vec3(0, 3, 0)}) {
                Vec3 entry = CoopHitboxResolver.clip(body, head, eye.add(side), eye).orElseThrow();
                check(CoopHitboxResolver.contactBounds(head).contains(entry), "hit on each exposed face " + side);
            }
            Vec3 center = feet.add(0, p.scale(), 0);
            check(CoopHitboxResolver.clip(body, head, eye, center).orElseThrow().equals(eye), "point blank head");
            check(CoopHitboxResolver.clip(body, head, center, eye).orElseThrow().equals(center), "point blank torso");
            check(CoopHitboxResolver.clip(body, head, center, center).orElseThrow().equals(center), "stationary hit");
            Vec3 torso = CoopHitboxResolver.clip(body, head, center.add(0, 0, 5), center).orElseThrow();
            check(!CoopHitboxResolver.contactBounds(head).contains(torso), "torso contact kept");
            Vec3 gap = eye.add(.27 * p.scale(), 0, 0);
            check(CoopHitboxResolver.clip(body, head, gap, gap.add(0, 0, 5)).isEmpty(), "no gap-start contact");
            check(CoopHitboxResolver.clip(body, head, gap.add(0, 0, 5), gap).isEmpty(), "no phantom shoulder");
        }
        CoopProfile legacy = new CoopProfile("boss", 1, .6f, 1.95f, 1.74f,
                -.25f, 1.45f, -.25f, .25f, 1.98f, .25f, false, true, true, true);
        String v2 = CoopProfile.toJson(Map.of("boss", legacy));
        String v1 = v2.replace("\"version\": 2", "\"version\": 1");
        check(CoopProfile.parseJson(v1).get("boss").equals(CoopProfile.defaultBiped("boss")), "v1 generated migration");
        check(CoopProfile.parseJson(v2).get("boss").equals(legacy), "v2 explicit override preserved");
    }

    private static void verifyWire() {
        check(CoopVariant.bossPhase(70.01f, 100) == 0, "normal above 70%");
        check(CoopVariant.bossPhase(70, 100) == 1 && CoopVariant.bossPhase(40.01f, 100) == 1, "transition 1");
        check(CoopVariant.bossPhase(40, 100) == 2 && CoopVariant.bossPhase(15.01f, 100) == 2, "transition 2");
        check(CoopVariant.bossPhase(15, 100) == 3 && CoopVariant.bossPhase(1, 100) == 3, "rage");
        int skills = CoopVariant.FLAG_PULSE | CoopVariant.FLAG_CASTING | CoopVariant.FLAG_CHARGING
                | CoopVariant.FLAG_SHIELD | CoopVariant.FLAG_INVISIBLE | CoopVariant.FLAG_FROZEN;
        var uuid = UUID.randomUUID();
        var buffer = Unpooled.buffer();
        try {
            for (int phase = 0; phase <= 3; phase++) for (int tier = -1; tier <= 4; tier++) {
                int bits = CoopVariant.withResistance(CoopVariant.withPhase(skills, phase), tier);
                var packet = new CoopSyncWire.EntityStatePayload(1584, uuid, CoopProfile.defaultBiped("boss"), bits);
                CoopSyncWire.EntityStatePayload.CODEC.encode(buffer.clear(), packet);
                check(buffer.readableBytes() < 96, "small state payload");
                var decoded = CoopSyncWire.EntityStatePayload.CODEC.decode(buffer);
                check(packet.equals(decoded) && !buffer.isReadable(), "wire round trip");
                ClientEnemyState.put(decoded);
                var state = ClientEnemyState.all().iterator().next();
                check(state.phase() == phase && state.resistance() == Math.clamp(tier, 0, 3), "phase and tier");
                check(state.isShielded() && state.isInvisibleFlag() && state.isCasting() && state.isCharging()
                        && state.isFrozen() && state.isPulsing(), "independent skill bits");
            }
            ClientEnemyState.tick();
            checkNear(ClientEnemyState.all().iterator().next().skillAge(0), 1, 1e-5, "phase does not restart skill");
            ClientEnemyState.remove(1584, UUID.randomUUID());
            check(ClientEnemyState.size() == 1, "reused entity ID ignores stale clear");
            var clear = new CoopSyncWire.ClearStatePayload(1584, uuid);
            CoopSyncWire.ClearStatePayload.CODEC.encode(buffer.clear(), clear);
            var decoded = CoopSyncWire.ClearStatePayload.CODEC.decode(buffer);
            check(clear.equals(decoded) && !buffer.isReadable(), "clear round trip");
            ClientEnemyState.remove(decoded.entityId(), decoded.uuid());
            check(ClientEnemyState.size() == 0, "tracking stop clears state");
        } finally {
            ClientEnemyState.clear();
            buffer.release();
        }
    }

    private static int texture(String stem) throws IOException {
        String path = "/assets/cs2coopmodels/textures/entity/" + stem + ".png";
        try (var input = CoopModelsRegression.class.getResourceAsStream(path)) {
            check(input != null, "packaged " + path);
            var image = ImageIO.read(input);
            check(image != null && image.getWidth() == 64 && image.getHeight() == 64, "64x64 " + path);
            int[] argb = image.getRGB(0, 0, 64, 64, null, 0, 64);
            boolean visible = false, transparent = false;
            for (int color : argb) {
                if ((color >>> 24) != 0) visible = true;
                else transparent = true;
                if (stem.equals("effects")) check(color == -1, "neutral shader input");
            }
            check(visible && (!stem.endsWith("_glow") || transparent), "usable RGBA layer " + stem);
            return java.util.Arrays.hashCode(argb);
        }
    }

    private static void verifyTextures() throws IOException {
        var skins = new HashSet<Integer>();
        for (String id : CoopVariant.BUILT_IN) {
            check(skins.add(texture(id)), "unique " + id + " skin");
            texture(id + "_glow");
            texture(id + "_parts");
            texture(id + "_parts_glow");
        }
        var huntSkins = new HashSet<Integer>();
        for (String id : CoopVariant.HUNT_VARIANTS) {
            check(huntSkins.add(texture(id)), "unique " + id + " hunt skin");
            texture(id + "_glow");
            texture(id + "_parts");
            texture(id + "_parts_glow");
        }
        var phases = new HashSet<Integer>();
        phases.add(texture("boss_glow"));
        for (int i = 1; i <= 3; i++) check(phases.add(texture("boss_phase" + i + "_glow")), "unique phase " + i);
        texture("effects");
    }

    public static void main(String[] args) throws IOException {
        check(CoopEnemyTracker.castingFlag(CoopVariant.HUNT_SPITTER, true) == CoopVariant.FLAG_CASTING
                && CoopEnemyTracker.castingFlag(CoopVariant.HUNT_SPITTER, false) == 0
                && CoopEnemyTracker.castingFlag(CoopVariant.SPORE, true) == CoopVariant.FLAG_CASTING
                && CoopEnemyTracker.castingFlag("walker", true) == 0, "spitter and spore casting sync");
        verifyVariantInference();
        verifyProfileRoundTrip();
        verifyHitboxGeometry();
        verifyMovingHitboxes();
        verifyHuntMotion();
        verifyNewDefaultsAndMigration();
        verifyWire();
        verifyTextures();
        CoopPoseRegression.run();
        System.out.println("Coop models regression passed (10 models, 44 layers, 4 phases, geometry and optional wire)");
    }
}
