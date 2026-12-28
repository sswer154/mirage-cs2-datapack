package com.sandrone.cs2ai;

import java.util.Arrays;
import java.util.Locale;
import java.util.LinkedHashMap;
import java.util.UUID;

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
    private long raidRays, raidSkipped, environmentReads, environmentHits;
    private long tossFailures, tossCached;

    // The same server budget is shared across zones. Keep Bot references out of the queue.
    // A caller must keep asking; otherwise its place expires after one tick.
    final class Slot {
        private final LinkedHashMap<UUID, Integer> waiting = new LinkedHashMap<>();
        private int used = Integer.MIN_VALUE;
        private long calls, delayed, nanos;

        boolean take(UUID id, int now) {
            while (!waiting.isEmpty() && (waiting.firstEntry().getValue() < now - 1
                    || waiting.firstEntry().getValue() > now)) waiting.pollFirstEntry();
            waiting.put(id, now);
            if (used == now || !waiting.firstEntry().getKey().equals(id)) {
                if (measuring) delayed++;
                return false;
            }
            waiting.remove(id);
            used = now;
            if (measuring) calls++;
            return true;
        }

        void finish(long start) { if (start != 0) nanos += System.nanoTime() - start; }
        void resetStats() { calls = delayed = nanos = 0; }

        String stats(String name) {
            return String.format(Locale.ROOT, " · %s %d 次 %.2f ms 推迟 %d", name, calls, nanos / 1e6, delayed);
        }
    }

    final Slot raidPost = new Slot();
    final Slot raidThrow = new Slot();

    void raidRay() { if (measuring) { rays++; raidRays++; } }
    // Cold, fully occluded pairs share two alternating batches. Never defer twice in a row.
    boolean raidProbe(int observer, UUID id, int now, int last) {
        if (now - last != 1 || ((observer ^ id.hashCode() ^ now) & 1) == 0) return true;
        if (measuring) raidSkipped++;
        return false;
    }
    void environment(boolean cached) {
        if (!measuring) return;
        if (cached) environmentHits++;
        else environmentReads++;
    }
    void throwFailed() { if (measuring) tossFailures++; }
    void throwCached() { if (measuring) tossCached++; }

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
        rays = deferred = raidRays = raidSkipped = environmentReads = environmentHits = 0;
        tossFailures = tossCached = 0;
        raidPost.resetStats();
        raidThrow.resetStats();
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
                + " · 视觉采样 " + rays + " · 额外采样受限 " + deferred
                + " · 破冰船视觉射线 " + raidRays + " 隔帧 " + raidSkipped
                + " · 环境读取 " + environmentReads + " 复用 " + environmentHits
                + raidPost.stats("掩体") + raidThrow.stats("投掷求解")
                + " 无解 " + tossFailures + " 失败复用 " + tossCached;
    }

    private static double percentile(long[] samples, double p) {
        return samples.length == 0 ? 0 : samples[(int) Math.ceil(samples.length * p) - 1] / 1e6;
    }
}
