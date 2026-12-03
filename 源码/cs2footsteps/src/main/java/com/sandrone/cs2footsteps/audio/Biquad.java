package com.sandrone.cs2footsteps.audio;

/** RBJ 双二阶滤波器，带参数平滑，参考塔科夫 AudioEQFilterBase 的 lerp 过渡思路。 */
public final class Biquad {
    public enum Type { LOW_PASS, HIGH_PASS }

    private final Type type;
    private double b0, b1, b2, a1, a2;
    private double x1, x2, y1, y2;
    private double targetFreq;
    private double targetQ;
    private double currentFreq;
    private double currentQ;
    private double sampleRate;
    private double smooth = 5.0;

    public Biquad(Type type, double sampleRate, double freq, double q) {
        this.type = type;
        this.sampleRate = sampleRate;
        this.currentFreq = freq;
        this.currentQ = q;
        this.targetFreq = freq;
        this.targetQ = q;
        recompute(freq, q);
    }

    public void setTarget(double freq, double q) {
        targetFreq = clamp(freq, 10.0, sampleRate * 0.45);
        targetQ = clamp(q, 0.1, 4.0);
    }

    /** 按秒推进平滑，每帧调用一次。 */
    public void advance(double dt) {
        double t = Math.min(1.0, smooth * dt);
        currentFreq += (targetFreq - currentFreq) * t;
        currentQ += (targetQ - currentQ) * t;
        recompute(currentFreq, currentQ);
    }

    private void recompute(double freq, double q) {
        double w0 = 2.0 * Math.PI * freq / sampleRate;
        double cos = Math.cos(w0);
        double alpha = Math.sin(w0) / (2.0 * q);
        double a0;
        if (type == Type.LOW_PASS) {
            b0 = (1.0 - cos) / 2.0;
            b1 = 1.0 - cos;
            b2 = (1.0 - cos) / 2.0;
            a0 = 1.0 + alpha;
            a1 = -2.0 * cos;
            a2 = 1.0 - alpha;
        } else {
            b0 = (1.0 + cos) / 2.0;
            b1 = -(1.0 + cos);
            b2 = (1.0 + cos) / 2.0;
            a0 = 1.0 + alpha;
            a1 = -2.0 * cos;
            a2 = 1.0 - alpha;
        }
        b0 /= a0; b1 /= a0; b2 /= a0; a1 /= a0; a2 /= a0;
    }

    public float process(float sample) {
        double x = sample;
        double y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2;
        x2 = x1; x1 = x; y2 = y1; y1 = y;
        return (float) y;
    }

    public void reset() { x1 = x2 = y1 = y2 = 0.0; }

    private static double clamp(double v, double min, double max) {
        return v < min ? min : Math.min(v, max);
    }
}
