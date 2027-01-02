package com.sandrone.cs2ai;

import java.util.List;
import java.util.Locale;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/** Deathmatch combat heuristics: weapon spacing, 4-tier matrix, corner pre-aim, smooth aim and spawn protection. */
final class DeathmatchTactics {
    static final String PROTECTED_TAG = "cs2dm_protected";
    static final double PROTECTED_PRIORITY_PENALTY = 1000.0;
    static final double SHARP_CORNER_COS = Math.cos(Math.toRadians(35.0));
    static final double CORNER_LOOKAHEAD_BLOCKS = 5.0;
    static final int GRENADE_MAX_PER_LIFE = 1;

    enum WeaponStyle {
        SNIPER(20.0, 34.0, 56.0, 1.55, 0.50),
        SHOTGUN(3.0, 6.5, 11.5, 0.85, 0.70),
        SMG(5.0, 11.0, 19.0, 0.90, 1.25),
        RIFLE(10.0, 20.0, 34.0, 1.25, 1.00),
        MG(12.0, 22.0, 36.0, 1.40, 1.55),
        PISTOL(4.0, 10.0, 17.0, 1.00, 0.80);

        final double minRange;
        final double idealRange;
        final double maxRange;
        final double moveScatterScale;
        final double burstScale;

        WeaponStyle(double minRange, double idealRange, double maxRange, double moveScatterScale, double burstScale) {
            this.minRange = minRange;
            this.idealRange = idealRange;
            this.maxRange = maxRange;
            this.moveScatterScale = moveScatterScale;
            this.burstScale = burstScale;
        }
    }

    record Tier(
            double counterStrafeChance,
            int stopWindowTicks,
            boolean preAimEnabled,
            int preAimLeadTicks,
            double rangeControlWeight,
            double crouchSprayChance,
            int crouchSprayTicks,
            boolean sidearmSwapEnabled,
            double closeSniperSwapDist,
            boolean grenadeEnabled,
            int grenadeCooldownTicks,
            double crossfireWeight,
            int retargetBonus,
            float firstShotBonus,
            float aimTurnGain,
            float maxTurnDeg
    ) {}

    private static final Tier EASY = new Tier(
            0.20, 4, false, 0, 0.30, 0.10, 10, false, 0.0, false, 400, 0.25, 0, 0.92f, 0.32f, 10.0f);
    private static final Tier NORMAL = new Tier(
            0.50, 6, true, 6, 0.58, 0.28, 14, true, 6.5, false, 320, 0.50, 2, 0.78f, 0.44f, 15.0f);
    private static final Tier HARD = new Tier(
            0.80, 8, true, 10, 0.82, 0.52, 18, true, 9.5, true, 260, 0.78, 4, 0.64f, 0.56f, 21.0f);
    private static final Tier BOSS = new Tier(
            0.95, 10, true, 12, 0.96, 0.68, 22, true, 12.0, true, 240, 0.95, 6, 0.52f, 0.68f, 27.0f);

    private DeathmatchTactics() {}

    static Tier tier(BotProfile profile) {
        if (profile == null) return NORMAL;
        return switch (profile) {
            case EASY -> EASY;
            case NORMAL -> NORMAL;
            case HARD -> HARD;
            case BOSS -> BOSS;
        };
    }

    static WeaponStyle classify(int shopCategory, String gunId) {
        if (shopCategory == 1) return WeaponStyle.RIFLE;
        if (shopCategory == 2) return WeaponStyle.SMG;
        if (shopCategory == 3) return WeaponStyle.SNIPER;
        if (shopCategory == 4) return WeaponStyle.SHOTGUN;
        if (shopCategory == 5) return WeaponStyle.MG;
        if (shopCategory == 6) return WeaponStyle.PISTOL;
        String id = gunId == null ? "" : gunId.toLowerCase(Locale.ROOT);
        if (id.contains("awp") || id.contains("awm") || id.contains("kar98") || id.contains("man_m95")
                || id.contains("springfield") || id.contains("mk14") || id.contains("sks")
                || id.contains("spr15") || id.contains("liu")) return WeaponStyle.SNIPER;
        if (id.contains("aa12") || id.contains("m870") || id.contains("m1014") || id.contains("db_")
                || id.contains("m2_2")) return WeaponStyle.SHOTGUN;
        if (id.contains("mp5") || id.contains("p90") || id.contains("ump") || id.contains("vector")
                || id.contains("vp1915") || id.contains("zk383")) return WeaponStyle.SMG;
        if (id.contains("m249") || id.contains("mg42") || id.contains("lewis") || id.contains("chauchat")
                || id.contains("qbz_95")) return WeaponStyle.MG;
        if (id.contains("deagle") || id.contains("cz75") || id.contains("p320") || id.contains("glock")
                || id.contains("handgun") || id.contains("obrez") || id.contains("sw_model3")) return WeaponStyle.PISTOL;
        return WeaponStyle.RIFLE;
    }

    /** Returns -1 to back off, 0 to hold/strafe, +1 to close distance. */
    static int desiredSpacing(WeaponStyle style, double distance) {
        if (style == null) return 0;
        if (distance < style.minRange) return -1;
        if (distance > style.maxRange) return 1;
        return 0;
    }

    static double targetProtectionPriorityPenalty(boolean targetProtected) {
        return targetProtected ? PROTECTED_PRIORITY_PENALTY : 0.0;
    }

    static boolean shouldHoldFireOnProtected(boolean targetProtected) {
        return targetProtected;
    }

    static boolean shouldSwapToSidearmForSniper(Tier tier, WeaponStyle style, boolean manualAction,
                                                boolean usingSidearm, boolean hasLoadedSpare, double distance) {
        return tier.sidearmSwapEnabled() && style == WeaponStyle.SNIPER && manualAction
                && !usingSidearm && hasLoadedSpare && distance <= tier.closeSniperSwapDist();
    }

    static boolean shouldSwitchBackToPrimary(boolean usingSidearm, boolean safe, boolean sidearmEmpty, int ticksOnSidearm) {
        if (!usingSidearm) return false;
        if (sidearmEmpty) return true;
        return safe && ticksOnSidearm >= 24;
    }

    static boolean allowGrenade(Tier tier, int usedThisLife, int now, int nextAllowedAt) {
        return tier.grenadeEnabled() && usedThisLife < GRENADE_MAX_PER_LIFE && now >= nextAllowedAt;
    }

    static boolean isSharpCornerDirection(Vec3 headingA, Vec3 headingB) {
        Vec3 a = new Vec3(headingA.x, 0, headingA.z);
        Vec3 b = new Vec3(headingB.x, 0, headingB.z);
        if (a.lengthSqr() < 1e-4 || b.lengthSqr() < 1e-4) return false;
        return a.normalize().dot(b.normalize()) <= SHARP_CORNER_COS;
    }

    /** Looks ahead up to 5 blocks along path nodes and returns a head-height aim point past a >=35 deg turn. */
    static Vec3 detectCornerPreAim(List<Vec3> pathNodes, Vec3 botPos, double eyeHeight) {
        if (pathNodes == null || pathNodes.size() < 3) return null;
        double travelled = 0;
        Vec3 prev = botPos;
        Vec3 firstDir = null;
        for (int i = 0; i < pathNodes.size() - 1; i++) {
            Vec3 cur = pathNodes.get(i);
            Vec3 next = pathNodes.get(i + 1);
            double seg = Math.hypot(cur.x - prev.x, cur.z - prev.z);
            travelled += seg;
            if (travelled > CORNER_LOOKAHEAD_BLOCKS + 1.5) break;
            Vec3 d1 = new Vec3(cur.x - prev.x, 0, cur.z - prev.z);
            if (firstDir == null && d1.lengthSqr() >= 0.04) firstDir = d1.normalize();
            Vec3 d2 = new Vec3(next.x - cur.x, 0, next.z - cur.z);
            if (firstDir != null && d2.lengthSqr() >= 0.04 && isSharpCornerDirection(firstDir, d2)) {
                Vec3 past = next.add(d2.normalize().scale(2.5));
                return new Vec3(past.x, cur.y + eyeHeight * 0.92, past.z);
            }
            prev = cur;
        }
        return null;
    }

    /** Smooth progressive aim step: faster on large flicks, damped near the target angle. */
    static float smoothTurnDelta(float deltaDeg, Tier tier, boolean closeContact) {
        float abs = Math.abs(deltaDeg);
        if (abs < 0.05f) return deltaDeg;
        float cap = tier.maxTurnDeg() * (closeContact ? 1.22f : 1.0f);
        float progressive = Math.max(2.2f, abs * tier.aimTurnGain());
        float step = Math.min(cap, progressive);
        return Mth.clamp(deltaDeg, -step, step);
    }

    // Draw once on acquisition, never once per tick waiting for the gun.
    // All deathmatch difficulties use the same visible-part selection.
    static boolean preferHead(float draw) {
        return draw < .20f;
    }

    static float firingError(float error, double distance, WeaponStyle style, boolean moving,
                             boolean crouching, int shots, Tier tier) {
        float scaled = error * scatterScale(style, moving, crouching, shots, tier);
        // Repeated stabilization bonuses must not collapse the cone to a point.
        // A physical floor at the target avoids a large angular penalty at long range.
        float minimum = (float) Math.toDegrees(Math.atan2(.10 * tier.firstShotBonus(), Math.max(3, distance)));
        return Math.max(scaled, minimum);
    }

    static float scatterScale(WeaponStyle style, boolean moving, boolean crouching, int shotsInBurst, Tier tier) {
        float scale = 1.0f;
        if (moving) scale *= (float) style.moveScatterScale;
        else scale *= 0.88f;
        if (crouching && !moving) scale *= 0.82f;
        if (shotsInBurst == 0) scale *= tier.firstShotBonus();
        return scale;
    }
}
