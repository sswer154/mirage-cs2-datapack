package com.sandrone.cs2footsteps.audio;

/** 速度与姿势到音量的映射，参考塔科夫 speedFactor 与 covert 思路，去掉负重项。 */
public final class SpeedVolume {
    private SpeedVolume() {}

    public static float gain(double horizontalSpeed, boolean crouching, boolean prone, boolean sprinting) {
        double max = 5.6;
        double t = clamp01(horizontalSpeed / max);
        double speed = 0.35 + 0.65 * t;
        double posture = prone ? 0.45 : crouching ? 0.62 : sprinting ? 1.12 : 1.0;
        return (float) (speed * posture);
    }

    public static float materialGain(String surface) {
        if (surface == null) return 1.0f;
        return switch (surface) {
            case "metal", "metal2", "metal3", "metal_thin" -> 1.15f;
            case "wood", "wood_thin", "whole_glass", "glass" -> 1.05f;
            case "water" -> 1.2f;
            case "snow", "sand", "mud", "dirt", "grass", "grasslow", "dry_leaves" -> 0.9f;
            case "fabric" -> 0.8f;
            default -> 1.0f;
        };
    }

    private static double clamp01(double v) { return v < 0 ? 0 : Math.min(v, 1.0); }
}
