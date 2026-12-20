package com.sandrone.scorchwing;

/** Pure combat rules. Time is measured in ticks (20 per second). */
public final class BossRules {
    public static final int LOCK = 24, IMPACT = 54, WINDUP = 36, STUN = 80, HEAT = 90;
    public static final int FLASH = 44, PROTECTION = 30;
    public static final float MISSILE = 40;
    public static final double RADIUS = 4.5;
    public static int maxHp(int players) {return 3000*Math.max(1,Math.min(4,players));}
    public static float missile(double distance) {
        return (float)(MISSILE * Math.max(0, Math.min(1, (RADIUS - distance)/3d)));
    }
    public static float floor(int phase, int maxHp) {
        return switch (phase) {case 1 -> maxHp*.70f; case 2 -> maxHp*.40f; default -> 1f;};
    }
    public static float multiplier(String part, String action, boolean rage, boolean blast) {
        if (blast) return 1;
        boolean stuck = action.equals("stun");
        boolean exposed = stuck || action.equals("support");
        boolean hot = action.equals("overheat");
        boolean weak = switch (part) {
            case "head" -> exposed || action.equals("dive") || action.equals("breath") || action.equals("roar");
            case "engine_l", "engine_r" -> exposed || hot || action.equals("dive") || action.equals("salvo");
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
