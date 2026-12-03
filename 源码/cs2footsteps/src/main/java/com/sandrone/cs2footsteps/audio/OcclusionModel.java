package com.sandrone.cs2footsteps.audio;

/**
 * 遮挡到滤波参数的映射，频率取自塔科夫 AudioFilterFrequencySettings：
 * 室内默认 8000、室外 5000、墙体 1600、全遮挡 100、不同环境 950。
 */
public final class OcclusionModel {
    public static final double INDOOR = 8000.0;
    public static final double OUTDOOR = 5000.0;
    public static final double WALL = 1600.0;
    public static final double FULL = 100.0;
    public static final double DIFFERENT_ENV = 950.0;
    public static final double HIGH_PASS = 20.0;
    public static final double Q = 0.707;

    private OcclusionModel() {}

    /** @param occlusion 0 无遮挡到 1 全遮挡 */
    public static double lowPass(double occlusion, boolean indoor, boolean throughWall, boolean differentEnvironment) {
        double base;
        if (differentEnvironment) base = DIFFERENT_ENV;
        else if (throughWall) base = WALL;
        else base = indoor ? INDOOR : OUTDOOR;
        double t = clamp01(occlusion);
        return base + (FULL - base) * t;
    }

    public static double highPass(boolean indoor, boolean throughWall) {
        if (throughWall) return 450.0;
        return indoor ? HIGH_PASS : HIGH_PASS;
    }

    public static double heightVolume(double heightDifference) {
        double h = Math.abs(heightDifference);
        if (h <= 1.0) return 1.0;
        if (h >= 5.0) return 0.0;
        if (h <= 2.0) return lerp(1.0, 1.0, h - 1.0);
        if (h <= 3.0) return lerp(1.0, 0.75, h - 2.0);
        if (h <= 4.0) return lerp(0.75, 0.5, h - 3.0);
        return lerp(0.5, 0.25, h - 4.0);
    }

    private static double lerp(double a, double b, double t) { return a + (b - a) * clamp01(t); }
    private static double clamp01(double v) { return v < 0 ? 0 : Math.min(v, 1.0); }
}
