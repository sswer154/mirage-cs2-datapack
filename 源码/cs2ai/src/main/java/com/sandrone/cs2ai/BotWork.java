package com.sandrone.cs2ai;

import java.util.Arrays;
import java.util.Locale;

/** Shared server-tick budget. Active targets always get a safety check before attacking. */
final class BotWork {
    private static final int ACQUISITIONS_PER_TICK = 16;
    private static final int PATHS_PER_TICK = 12;
    private static final int SAMPLE_TICKS = 2048;
    private final long[] tickTime = new long[SAMPLE_TICKS];
    private int remainingAcquisitions;
    private int remainingPaths;
    private int remainingAcoustic;
    private int extraRays;
    private long rays, deferred;

    String remaining() {
        return "预算 路" + remainingPaths + " 视" + remainingAcquisitions + " 听" + remainingAcoustic + " 射线" + extraRays;
    }

    boolean extraRay() {
        if (extraRays == 0) {
            if (measuring) deferred++;
            return false;
        }
        extraRays--;
        return true;
    }

    void ray() { if (measuring) rays++; }
    private boolean measuring;
    private int ticks;
    private long sightChecks;
    private long sightTime;
    private long tickSightChecks;
    private long peakSightChecks;
    private long paths;
    private long pathTime;
    private long shots;
    private long hits;
    private double damage;
    private long blockedShots;
    private long cancelledProjectiles;

    long startTick() {
        remainingAcquisitions = ACQUISITIONS_PER_TICK;
        remainingPaths = PATHS_PER_TICK;
        remainingAcoustic = 32;
        extraRays = 48;
        tickSightChecks = 0;
        return measuring ? System.nanoTime() : 0;
    }

    boolean acquire() {
        if (remainingAcquisitions <= 0) return false;
        remainingAcquisitions--;
        return true;
    }

    boolean canHear() { return remainingAcoustic > 0; }

    boolean acoustic() {
        if (remainingAcoustic <= 0) return false;
        remainingAcoustic--;
        return true;
    }

    boolean canPath() {
        return remainingPaths > 0;
    }

    boolean path() {
        if (remainingPaths <= 0) return false;
        remainingPaths--;
        return true;
    }

    long measure() {
        return measuring ? System.nanoTime() : 0;
    }

    void sight(long start) {
        if (start == 0) return;
        sightChecks++;
        tickSightChecks++;
        peakSightChecks = Math.max(peakSightChecks, tickSightChecks);
        sightTime += System.nanoTime() - start;
    }

    void path(long start) {
        if (start == 0) return;
        paths++;
        pathTime += System.nanoTime() - start;
    }

    void finishTick(long start) {
        if (start != 0) tickTime[ticks++ % SAMPLE_TICKS] = System.nanoTime() - start;
    }

    void shot() { if (measuring) shots++; }
    void hit(double amount) {
        if (!measuring) return;
        hits++;
        damage += amount;
    }

    void blockShot() { if (measuring) blockedShots++; }
    void cancelProjectile() { if (measuring) cancelledProjectiles++; }

    void start() {
        measuring = true;
        ticks = 0;
        rays = deferred = 0;
        sightChecks = sightTime = tickSightChecks = peakSightChecks = paths = pathTime = 0;
        shots = hits = blockedShots = cancelledProjectiles = 0;
        damage = 0;
    }

    void stop() { measuring = false; }

    String status(long[] serverTickTime) {
        long[] samples = Arrays.copyOf(tickTime, Math.min(ticks, SAMPLE_TICKS));
        Arrays.sort(samples);
        long[] server = Arrays.stream(serverTickTime).filter(value -> value > 0).sorted().toArray();
        return String.format(Locale.ROOT, "采样 %s · %d tick · Bot 更新 p50/p95/p99 %.3f/%.3f/%.3f ms"
                        + " · 服务器最近 %d tick %.3f/%.3f/%.3f ms"
                        + " · 视线 %d 次 %.2f ms（单 tick 峰值 %d 次） · 寻路 %d 次 %.2f ms · 开火 %d · 命中 %d · 伤害 %.1f"
                        + " · 开火拦截 %d · 弹体取消 %d",
                measuring ? "开启" : "停止", ticks, percentile(samples, .50), percentile(samples, .95),
                percentile(samples, .99), server.length, percentile(server, .50), percentile(server, .95), percentile(server, .99),
                sightChecks, sightTime / 1e6, peakSightChecks, paths, pathTime / 1e6, shots, hits, damage, blockedShots, cancelledProjectiles)
                + " · 视觉采样 " + rays + " · 额外采样受限 " + deferred;
    }

    private static double percentile(long[] samples, double p) {
        return samples.length == 0 ? 0 : samples[(int) Math.ceil(samples.length * p) - 1] / 1e6;
    }
}
