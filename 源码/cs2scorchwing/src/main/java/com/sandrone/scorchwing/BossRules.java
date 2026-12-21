package com.sandrone.scorchwing;

/** Pure combat rules. Time is measured in ticks (20 per second). */
public final class BossRules {
    public static final int LOCK = 24, IMPACT = 54, WINDUP = 36, STUN = 80, HEAT = 90;
    public static final int FLASH = 44, PROTECTION = 30;
    public static final int BARRAGE_ASCENT = 24, BARRAGE_INTERVAL = 18, BARRAGE_LOCK = 28, BARRAGE_BREAK_STUN = 40;
    public static final int BARRAGE_WAVES_HARD = 3, BARRAGE_WAVES_HELL = 5;
    public static final double BARRAGE_RADIUS = 3.5, BARRAGE_HEIGHT = 14.0;
    public static final float BARRAGE_DAMAGE = 26f, BARRAGE_BODY_DR = 0.25f, BARRAGE_ENGINE_DR = 0.75f;
    public static final double PILLAR_BURN_RADIUS = 5.8, SONIC_RADIUS = 3.0;
    public static final float MISSILE = 40;
    public static final double RADIUS = 4.5;

    private static final String[][][] ROTATIONS = {
        // Normal (0): unchanged baseline (P2 charge 20%, P3 charge 33.3%)
        {
            {"breath","dive","flash","breath"},
            {"charge","salvo","breath","flash","dive"},
            {"salvo","charge","flash","breath","charge","salvo"}
        },
        // Hard (1): adds barrage (3 waves) & sonic, lowers charge (P2 14.3%, P3 16.7%)
        {
            {"breath","sonic","dive","flash","breath"},
            {"salvo","sonic","breath","barrage","flash","dive","charge"},
            {"salvo","barrage","sonic","flash","breath","charge"}
        },
        // Hell (2): adds all 5 moves (barrage 5 waves, sonic, pillarburn, rally, strafe), lowers charge (P2 10%, P3 9.1%)
        {
            {"breath","sonic","pillarburn","dive","rally","flash"},
            {"salvo","barrage","sonic","pillarburn","strafe","breath","rally","flash","dive","charge"},
            {"barrage","pillarburn","sonic","strafe","salvo","rally","flash","breath","barrage","pillarburn","charge"}
        }
    };

    public static String[] rotation(int phase, int difficulty) {
        int d = Math.clamp(difficulty, 0, 2);
        int p = Math.clamp(phase, 1, 3) - 1;
        return ROTATIONS[d][p];
    }
    public static int barrageWaves(int difficulty, boolean cacheDestroyed) {
        int base = difficulty >= 2 ? BARRAGE_WAVES_HELL : BARRAGE_WAVES_HARD;
        return Math.max(2, cacheDestroyed ? base - 1 : base);
    }
    public static int barrageDuration(int waves) {
        return BARRAGE_ASCENT + Math.max(0, waves - 1) * BARRAGE_INTERVAL + BARRAGE_LOCK + 6;
    }
    public static float barrageDamage(double distance) {
        if (distance >= BARRAGE_RADIUS) return 0f;
        return (float)(BARRAGE_DAMAGE * Math.clamp((BARRAGE_RADIUS - distance) / 2.3, 0.35, 1.0));
    }
    public static float barrageBreakThreshold(int capacity) {
        return Math.max(120f, capacity * 0.045f);
    }
    public static float rallyInterruptThreshold(int capacity) {
        return Math.max(90f, capacity * 0.03f);
    }
    public static int maxHp(int players) {return 3000*Math.max(1,Math.min(4,players));}
    public static float missile(double distance) {
        return (float)(MISSILE * Math.max(0, Math.min(1, (RADIUS - distance)/3d)));
    }
    public static float floor(int phase, int maxHp) {
        return switch (phase) {case 1 -> maxHp*.70f; case 2 -> maxHp*.40f; default -> 1f;};
    }
    public static float multiplier(String part, String action, boolean rage, boolean blast) {
        if (action.equals("barrage")) {
            if (blast) return BARRAGE_BODY_DR;
            return (part.equals("engine_l") || part.equals("engine_r")) ? BARRAGE_ENGINE_DR : BARRAGE_BODY_DR;
        }
        if (blast) return 1;
        boolean stuck = action.equals("stun");
        boolean exposed = stuck || action.equals("support");
        boolean hot = action.equals("overheat");
        boolean weak = switch (part) {
            case "head" -> exposed || action.equals("dive") || action.equals("breath") || action.equals("roar")
                    || action.equals("sonic") || action.equals("pillarburn") || action.equals("rally") || action.equals("strafe");
            case "engine_l", "engine_r" -> exposed || hot || action.equals("dive") || action.equals("salvo")
                    || action.equals("strafe");
            case "core" -> rage || hot;
            default -> false;
        };
        return (weak ? 1.5f : 1f) * (stuck ? 1.25f : hot && part.equals("core") ? 1.30f : 1f);
    }
    public static int gap(int phase,boolean rage) {
        int ticks=switch(phase){case 1 -> 80; case 2 -> 65; default -> 50;};
        return rage ? Math.round(ticks*.85f) : ticks;
    }
    private BossRules(){}
}
