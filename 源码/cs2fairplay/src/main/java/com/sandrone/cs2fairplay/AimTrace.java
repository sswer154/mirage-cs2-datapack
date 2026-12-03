package com.sandrone.cs2fairplay;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/** Captures server-observed aim before an accepted shot for manual review. */
final class AimTrace {
    static final String FILE_SUFFIX = ".aim.server.tsv";
    private static final int PRE_SHOT_TICKS = 8;
    private static final int MIN_WINDOW_TICKS = 3;
    private static final int MIN_SHOT_INTERVAL = 8;

    record Frame(int tick, float yaw, float pitch) {}
    record Shot(String weapon, int rttMillis, double peakTurnDegrees, List<Frame> frames) {}
    record Hit(String target, float damage) {}

    private final ArrayDeque<Frame> frames = new ArrayDeque<>(PRE_SHOT_TICKS);
    private Level level;
    private Vec3 position;
    private int round;
    private int lastShot = -MIN_SHOT_INTERVAL;
    private int lastShotTick = -100;
    private double lastPeakTurnDegrees = -1.0;

    List<Frame> recentFrames() {
        return List.copyOf(frames);
    }

    double recentPeakTurnDegrees(int tick, int maxAgeTicks) {
        return (lastShotTick >= 0 && tick - lastShotTick <= maxAgeTicks) ? lastPeakTurnDegrees : -1.0;
    }

    void sample(Level level, Vec3 position, int round, int tick, float yaw, float pitch) {
        var previous = frames.peekLast();
        if (previous != null && (!sameView(level, position, round) || tick - previous.tick() != 1)) reset();
        if (!Float.isFinite(yaw) || !Float.isFinite(pitch)) {
            reset();
            return;
        }
        this.level = level;
        this.position = position;
        this.round = round;
        if (frames.size() == PRE_SHOT_TICKS) frames.removeFirst();
        frames.addLast(new Frame(tick, Mth.wrapDegrees(yaw), pitch));
    }

    Shot shot(Level level, Vec3 position, int round, int tick, float yaw, float pitch, String weapon, int rtt) {
        var previous = frames.peekLast();
        if (tick - lastShot < MIN_SHOT_INTERVAL || previous == null
                || tick < previous.tick() || tick - previous.tick() > 1 || !sameView(level, position, round)
                || !Float.isFinite(yaw) || !Float.isFinite(pitch)) return null;

        var clip = new ArrayList<>(frames);
        if (previous.tick() == tick) clip.removeLast();
        if (clip.size() < MIN_WINDOW_TICKS) return null;
        clip.add(new Frame(tick, Mth.wrapDegrees(yaw), pitch));
        double peak = 0;
        for (int i = 1; i < clip.size(); i++) {
            Frame a = clip.get(i - 1);
            Frame b = clip.get(i);
            peak = Math.max(peak, OccludedTracking.angleDegrees(
                    Vec3.directionFromRotation(a.pitch(), a.yaw()).normalize(),
                    Vec3.directionFromRotation(b.pitch(), b.yaw()).normalize()));
        }
        lastShot = tick;
        lastShotTick = tick;
        lastPeakTurnDegrees = peak;
        return new Shot(weapon, rtt, peak, List.copyOf(clip));
    }

    private boolean sameView(Level level, Vec3 position, int round) {
        return this.level == level && this.round == round && this.position.distanceToSqr(position) <= 25.0;
    }

    void reset() {
        frames.clear();
        level = null;
        position = null;
        lastShot = -MIN_SHOT_INTERVAL;
        lastShotTick = -100;
        lastPeakTurnDegrees = -1.0;
    }
}
