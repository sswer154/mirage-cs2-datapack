package com.sandrone.cs2fairplay;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure-Java V3 view snapshot quantization, 2-sample batch sender, and bounded jitter replay buffer.
 * Contains no Minecraft entity references so precision, pacing, wrap-around, and revision rules
 * are directly verified by standalone regression tests.
 */
final class SpectatorViewTimeline {
    static final int FLAG_HAS_PREV = 1;
    static final int FLAG_URGENT = 1 << 1;
    static final int VALID_FLAGS_MASK = FLAG_HAS_PREV | FLAG_URGENT;

    static final int PITCH_Q_MAX = 65534;
    static final int AIM_Q_MAX = 255;
    static final int FOV_Q_SCALE = 256;
    static final int FOV_Q_MIN = 256;
    static final int FOV_Q_MAX = 44800;
    static final int ASPECT_Q_SCALE = 4096;
    static final int ASPECT_Q_MIN = 1024;
    static final int ASPECT_Q_MAX = 32768;

    static final int FOV_DIRTY_Q = 13;
    static final int ASPECT_DIRTY_Q = 20;
    static final int IMMEDIATE_FOV_Q = 8 * FOV_Q_SCALE;
    static final int IMMEDIATE_AIM_Q = 64;

    static final long TICK_NANOS = 50_000_000L;
    // Two 50 ms samples plus a 10 ms scheduling margin. Only jitter adds further delay.
    static final long TARGET_LEAD_NANOS = 110_000_000L;
    static final long MAX_LAG_NANOS = 150_000_000L;
    private static final long JITTER_ALLOWANCE = 100_000_000L;
    private static final long HARD_SNAP_LAG_NANOS = MAX_LAG_NANOS + JITTER_ALLOWANCE;
    private static final long JITTER_HOLD = 1_500_000_000L;
    static final long FOV_SWITCH_BLEND_NANOS = 50_000_000L;
    static final long SILENCE_RESET_NANOS = 10_000_000_000L;
    static final long IDLE_RATE_RESTORE_NANOS = 230_000_000L;

    private static final long MAX_DT_NANOS = 250_000_000L;
    private static final int MAX_POINTS = 32;

    private SpectatorViewTimeline() {}

    static int quantizeYaw(float yaw) {
        double norm = ((yaw % 360.0) + 360.0) % 360.0;
        return ((int) Math.round(norm * (65536.0 / 360.0))) & 0xFFFF;
    }

    static float dequantizeYaw(int q) {
        float deg = (float) ((q & 0xFFFF) * (360.0 / 65536.0));
        return deg >= 180f ? deg - 360f : deg;
    }

    static int quantizePitch(float pitch) {
        double clamped = Math.max(-90.0, Math.min(90.0, pitch));
        int q = (int) Math.round(((clamped + 90.0) / 180.0) * PITCH_Q_MAX);
        return Math.max(0, Math.min(PITCH_Q_MAX, q));
    }

    static float dequantizePitch(int q) {
        int clamped = Math.max(0, Math.min(PITCH_Q_MAX, q));
        return (float) ((clamped / (double) PITCH_Q_MAX) * 180.0 - 90.0);
    }

    static int quantizeAim(float aim) {
        double clamped = Math.max(0.0, Math.min(1.0, aim));
        return Math.max(0, Math.min(AIM_Q_MAX, (int) Math.round(clamped * AIM_Q_MAX)));
    }

    static float dequantizeAim(int q) {
        return Math.max(0, Math.min(AIM_Q_MAX, q)) / (float) AIM_Q_MAX;
    }

    static int quantizeFov(float fov) {
        int q = (int) Math.round(fov * FOV_Q_SCALE);
        return Math.max(FOV_Q_MIN, Math.min(FOV_Q_MAX, q));
    }

    static float dequantizeFov(int q) {
        return q / (float) FOV_Q_SCALE;
    }

    static int quantizeAspect(float aspect) {
        int q = (int) Math.round(aspect * ASPECT_Q_SCALE);
        return Math.max(ASPECT_Q_MIN, Math.min(ASPECT_Q_MAX, q));
    }

    static float dequantizeAspect(int q) {
        return q / (float) ASPECT_Q_SCALE;
    }

    static float wrapDegrees(float deg) {
        float wrapped = deg % 360.0f;
        if (wrapped >= 180.0f) wrapped -= 360.0f;
        if (wrapped < -180.0f) wrapped += 360.0f;
        return wrapped;
    }

    static float degreesDifference(float from, float to) {
        return wrapDegrees(to - from);
    }

    static float rotLerp(float t, float from, float to) {
        return wrapDegrees(from + t * degreesDifference(from, to));
    }

    static float lerp(float t, float a, float b) {
        return a + t * (b - a);
    }

    static double lerp(double t, double a, double b) {
        return a + t * (b - a);
    }

    static int tickDelta(int newerU16, int olderU16) {
        return (short) ((newerU16 - olderU16) & 0xFFFF);
    }

    static boolean newerSourceTick(int next, int last, long elapsedTicks) {
        // Silence is legitimate. Only an idle interval spanning half the u16 range is ambiguous.
        return elapsedTicks >= 0x8000L || tickDelta(next, last) > 0;
    }

    static int revisionDelta(int newerRev, int olderRev) {
        int diff = newerRev - olderRev;
        if (diff > 32767) diff -= 65535;
        else if (diff < -32767) diff += 65535;
        return diff;
    }

    static double worldForAspect(float worldFov, float sourceAspect, float viewerAspect, boolean clampForFairPlay) {
        if (!clampForFairPlay || viewerAspect <= sourceAspect) return worldFov;
        double halfAngle = Math.tan(Math.toRadians(worldFov) / 2.0);
        return Math.toDegrees(2.0 * Math.atan(halfAngle * sourceAspect / viewerAspect));
    }

    record WireFrame(
            int latestTick,
            int flags,
            int prevYawQ,
            int prevPitchQ,
            int prevAimQ,
            int currYawQ,
            int currPitchQ,
            int currAimQ,
            int worldFovQ,
            int handsFovQ,
            int aspectQ
    ) {
        boolean hasPrev() {
            return (flags & FLAG_HAS_PREV) != 0;
        }

        boolean urgent() {
            return (flags & FLAG_URGENT) != 0;
        }

        boolean valid() {
            return latestTick >= 0 && latestTick <= 0xFFFF
                    && (flags & ~VALID_FLAGS_MASK) == 0
                    && prevYawQ >= 0 && prevYawQ <= 0xFFFF
                    && currYawQ >= 0 && currYawQ <= 0xFFFF
                    && prevPitchQ >= 0 && prevPitchQ <= PITCH_Q_MAX
                    && currPitchQ >= 0 && currPitchQ <= PITCH_Q_MAX
                    && prevAimQ >= 0 && prevAimQ <= AIM_Q_MAX
                    && currAimQ >= 0 && currAimQ <= AIM_Q_MAX
                    && worldFovQ >= FOV_Q_MIN && worldFovQ <= FOV_Q_MAX
                    && handsFovQ >= FOV_Q_MIN && handsFovQ <= FOV_Q_MAX
                    && aspectQ >= ASPECT_Q_MIN && aspectQ <= ASPECT_Q_MAX;
        }

        WireFrame asAttachSnapshot() {
            return new WireFrame(
                    latestTick, FLAG_URGENT,
                    currYawQ, currPitchQ, currAimQ,
                    currYawQ, currPitchQ, currAimQ,
                    worldFovQ, handsFovQ, aspectQ);
        }
    }

    record Snapshot(
            int targetId,
            int revision,
            float yaw,
            float pitch,
            float aim,
            float worldFov,
            float handsFov,
            float aspect
    ) {}

    /**
     * Target-side 20 Hz sampler that batches consecutive changing ticks into 19-byte 2-sample frames (~10 pkt/s).
     */
    static final class Sender {
        private boolean hasSent;
        private int lastSentTick;
        private int lastSentYawQ;
        private int lastSentPitchQ;
        private int lastSentAimQ;
        private int lastSentWorldFovQ;
        private int lastSentHandsFovQ;
        private int lastSentAspectQ;

        private boolean hasPending;
        private int pendingTick;
        private int pendingYawQ;
        private int pendingPitchQ;
        private int pendingAimQ;
        private int pendingWorldFovQ;
        private int pendingHandsFovQ;
        private int pendingAspectQ;

        void reset() {
            hasSent = false;
            hasPending = false;
        }

        WireFrame sample(int tickCount, float worldFov, float handsFov, float aspect,
                         float yRot, float xRot, float aim, boolean forceFlush) {
            if (!Float.isFinite(worldFov) || !Float.isFinite(handsFov) || !Float.isFinite(aspect)
                    || !Float.isFinite(yRot) || !Float.isFinite(xRot) || !Float.isFinite(aim)
                    || worldFov < 1f || worldFov > 175f || handsFov < 1f || handsFov > 175f
                    || aspect < 0.25f || aspect > 8f || aim < 0f || aim > 1f) {
                return null;
            }
            int t16 = tickCount & 0xFFFF;
            int yawQ = quantizeYaw(yRot);
            int pitchQ = quantizePitch(xRot);
            int aimQ = quantizeAim(aim);
            int worldQ = quantizeFov(worldFov);
            int handsQ = quantizeFov(handsFov);
            int aspectQ = quantizeAspect(aspect);

            if ((hasPending && tickCount == pendingTick) || (!hasPending && hasSent && tickCount == lastSentTick)) {
                return null;
            }

            if (!hasSent) {
                recordSent(tickCount, yawQ, pitchQ, aimQ, worldQ, handsQ, aspectQ);
                hasSent = true;
                hasPending = false;
                return new WireFrame(t16, FLAG_URGENT, yawQ, pitchQ, aimQ, yawQ, pitchQ, aimQ,
                        worldQ, handsQ, aspectQ);
            }

            if (!hasPending) {
                if (!changedFromLastSent(yawQ, pitchQ, aimQ, worldQ, handsQ, aspectQ) && !forceFlush) {
                    return null;
                }
                if (forceFlush || urgentChange(aimQ, worldQ, handsQ, aspectQ)) {
                    recordSent(tickCount, yawQ, pitchQ, aimQ, worldQ, handsQ, aspectQ);
                    return new WireFrame(t16, FLAG_URGENT, yawQ, pitchQ, aimQ, yawQ, pitchQ, aimQ,
                            worldQ, handsQ, aspectQ);
                }
                pendingTick = tickCount;
                pendingYawQ = yawQ;
                pendingPitchQ = pitchQ;
                pendingAimQ = aimQ;
                pendingWorldFovQ = worldQ;
                pendingHandsFovQ = handsQ;
                pendingAspectQ = aspectQ;
                hasPending = true;
                return null;
            }

            boolean consecutive = tickCount - pendingTick == 1;
            if (consecutive) {
                boolean stopTurn = yawQ == pendingYawQ && pitchQ == pendingPitchQ && aimQ == pendingAimQ
                        && Math.abs(worldQ - pendingWorldFovQ) < FOV_DIRTY_Q
                        && Math.abs(handsQ - pendingHandsFovQ) < FOV_DIRTY_Q
                        && Math.abs(aspectQ - pendingAspectQ) < ASPECT_DIRTY_Q;
                boolean urgent = forceFlush || urgentChange(aimQ, worldQ, handsQ, aspectQ) || stopTurn;
                int flags = FLAG_HAS_PREV | (urgent ? FLAG_URGENT : 0);
                WireFrame frame = new WireFrame(t16, flags,
                        pendingYawQ, pendingPitchQ, pendingAimQ,
                        yawQ, pitchQ, aimQ,
                        worldQ, handsQ, aspectQ);
                recordSent(tickCount, yawQ, pitchQ, aimQ, worldQ, handsQ, aspectQ);
                hasPending = false;
                return frame;
            }

            recordSent(tickCount, yawQ, pitchQ, aimQ, worldQ, handsQ, aspectQ);
            hasPending = false;
            return new WireFrame(t16, FLAG_URGENT, yawQ, pitchQ, aimQ, yawQ, pitchQ, aimQ,
                    worldQ, handsQ, aspectQ);
        }

        private void recordSent(int tick, int yawQ, int pitchQ, int aimQ, int worldQ, int handsQ, int aspectQ) {
            lastSentTick = tick;
            lastSentYawQ = yawQ;
            lastSentPitchQ = pitchQ;
            lastSentAimQ = aimQ;
            lastSentWorldFovQ = worldQ;
            lastSentHandsFovQ = handsQ;
            lastSentAspectQ = aspectQ;
        }

        private boolean changedFromLastSent(int yawQ, int pitchQ, int aimQ, int worldQ, int handsQ, int aspectQ) {
            return yawQ != lastSentYawQ
                    || pitchQ != lastSentPitchQ
                    || aimQ != lastSentAimQ
                    || Math.abs(worldQ - lastSentWorldFovQ) >= FOV_DIRTY_Q
                    || Math.abs(handsQ - lastSentHandsFovQ) >= FOV_DIRTY_Q
                    || Math.abs(aspectQ - lastSentAspectQ) >= ASPECT_DIRTY_Q;
        }

        private boolean urgentChange(int aimQ, int worldQ, int handsQ, int aspectQ) {
            return Math.abs(worldQ - lastSentWorldFovQ) >= IMMEDIATE_FOV_Q
                    || Math.abs(handsQ - lastSentHandsFovQ) >= IMMEDIATE_FOV_Q
                    || Math.abs(aspectQ - lastSentAspectQ) >= ASPECT_DIRTY_Q
                    || Math.abs(aimQ - lastSentAimQ) >= IMMEDIATE_AIM_Q;
        }
    }

    /**
     * Viewer-side bounded jitter replay buffer with per-frame unified snapshot caching.
     */
    static final class Receiver {
        private record Point(long tick, float yaw, float pitch, float aim,
                             float worldFov, float handsFov, float aspect) {}

        private final List<Point> points = new ArrayList<>();
        private int activeTargetId = Integer.MIN_VALUE;
        private int activeRevision;
        private int lastRawTick;
        private long lastUnpackedTick;
        private long playTimeNanos;
        private double playbackRate = 1.0;
        private long lastArrivalNanos;
        private long lastAdvanceNanos;
        private long slowestOffset;
        private long lastPeakNanos;

        private long frameNanos;
        private int cachedFrameTargetId = Integer.MIN_VALUE;
        private Snapshot cachedFrameSnapshot;

        private double lastRenderedWorldFov;
        private double lastRenderedHandsFov;
        private boolean worldFovBlendActive;
        private boolean handsFovBlendActive;
        private double fovBlendFromWorld;
        private double fovBlendFromHands;
        private long fovBlendStartNanos;

        void clearAll() {
            points.clear();
            activeTargetId = Integer.MIN_VALUE;
            activeRevision = 0;
            lastRawTick = 0;
            lastUnpackedTick = 0;
            playTimeNanos = 0;
            playbackRate = 1.0;
            lastArrivalNanos = 0;
            lastAdvanceNanos = 0;
            frameNanos = 0;
            cachedFrameTargetId = Integer.MIN_VALUE;
            cachedFrameSnapshot = null;
            lastRenderedWorldFov = 0.0;
            lastRenderedHandsFov = 0.0;
            worldFovBlendActive = false;
            handsFovBlendActive = false;
        }

        void beginFrame(long nowNanos) {
            frameNanos = nowNanos;
            cachedFrameTargetId = Integer.MIN_VALUE;
            cachedFrameSnapshot = null;
        }

        long currentFrameNanos(long fallbackNowNanos) {
            return frameNanos != 0L ? frameNanos : fallbackNowNanos;
        }

        boolean current(int targetId, int revision) {
            return activeRevision != 0 && revision == activeRevision && targetId == activeTargetId;
        }

        private boolean allowed(int targetId, int revision) {
            return revision > 0 && revision <= 0xFFFF && (activeRevision == 0 || current(targetId, revision)
                    || revisionDelta(revision, activeRevision) > 0);
        }

        boolean acceptMetadata(int targetId, int revision) {
            if (!allowed(targetId, revision)) return false;
            if (!current(targetId, revision)) {
                // An urgent action can precede the target's first full sample.
                points.clear();
                cachedFrameTargetId = Integer.MIN_VALUE;
                cachedFrameSnapshot = null;
                activeTargetId = targetId;
                activeRevision = revision;
            }
            return true;
        }

        boolean accept(int targetId, int revision, WireFrame frame, long nowNanos) {
            if (frame == null || !frame.valid() || !allowed(targetId, revision)) {
                return false;
            }

            float currYaw = dequantizeYaw(frame.currYawQ());
            float currPitch = dequantizePitch(frame.currPitchQ());
            float currAim = dequantizeAim(frame.currAimQ());
            float currWorld = dequantizeFov(frame.worldFovQ());
            float currHands = dequantizeFov(frame.handsFovQ());
            float currAspect = dequantizeAspect(frame.aspectQ());

            if (points.isEmpty() || !current(targetId, revision)) {
                points.clear();
                activeTargetId = targetId;
                activeRevision = revision;
                if (lastRenderedWorldFov >= 1.0) {
                    fovBlendFromWorld = lastRenderedWorldFov;
                    worldFovBlendActive = true;
                } else {
                    worldFovBlendActive = false;
                }
                if (lastRenderedHandsFov >= 1.0) {
                    fovBlendFromHands = lastRenderedHandsFov;
                    handsFovBlendActive = true;
                } else {
                    handsFovBlendActive = false;
                }
                fovBlendStartNanos = nowNanos;

                if (frame.hasPrev()) {
                    points.add(new Point(0L,
                            dequantizeYaw(frame.prevYawQ()),
                            dequantizePitch(frame.prevPitchQ()),
                            dequantizeAim(frame.prevAimQ()),
                            currWorld, currHands, currAspect));
                    points.add(new Point(1L, currYaw, currPitch, currAim, currWorld, currHands, currAspect));
                    lastUnpackedTick = 1L;
                } else {
                    points.add(new Point(0L, currYaw, currPitch, currAim, currWorld, currHands, currAspect));
                    lastUnpackedTick = 0L;
                }
                lastRawTick = frame.latestTick();
                playTimeNanos = 0L;
                playbackRate = 1.0;
                lastArrivalNanos = nowNanos;
                lastAdvanceNanos = nowNanos;
                slowestOffset = nowNanos - lastUnpackedTick * TICK_NANOS;
                lastPeakNanos = nowNanos;
                cachedFrameTargetId = Integer.MIN_VALUE;
                cachedFrameSnapshot = null;
                return true;
            }

            long delta;
            if (!newerSourceTick(frame.latestTick(), lastRawTick, (nowNanos - lastArrivalNanos) / TICK_NANOS)) return false;
            if (nowNanos - lastArrivalNanos > SILENCE_RESET_NANOS) {
                delta = frame.hasPrev() ? 2L : 1L;
            } else {
                delta = tickDelta(frame.latestTick(), lastRawTick);
                if (delta <= 0L) {
                    return false;
                }
            }

            advancePlayTime(nowNanos);

            long newLatestTick = lastUnpackedTick + delta;
            long firstIncomingTick = frame.hasPrev() ? newLatestTick - 1L : newLatestTick;
            Point last = points.isEmpty() ? null : points.getLast();

            if (last != null && firstIncomingTick > last.tick + 1L && playTimeNanos >= last.tick * TICK_NANOS) {
                long anchorTick = firstIncomingTick - 1L;
                last = new Point(anchorTick, last.yaw, last.pitch, last.aim,
                        last.worldFov, last.handsFov, last.aspect);
                points.add(last);
                playTimeNanos = anchorTick * TICK_NANOS;
            }

            if (frame.hasPrev()) {
                long prevTick = newLatestTick - 1L;
                if (last == null || prevTick > last.tick) {
                    boolean adjacent = last != null && last.tick == prevTick - 1L;
                    float prevWorld = adjacent ? 0.5f * (last.worldFov + currWorld) : currWorld;
                    float prevHands = adjacent ? 0.5f * (last.handsFov + currHands) : currHands;
                    points.add(new Point(prevTick,
                            dequantizeYaw(frame.prevYawQ()),
                            dequantizePitch(frame.prevPitchQ()),
                            dequantizeAim(frame.prevAimQ()),
                            prevWorld, prevHands, currAspect));
                }
            }
            points.add(new Point(newLatestTick, currYaw, currPitch, currAim, currWorld, currHands, currAspect));

            long headTime = newLatestTick * TICK_NANOS;
            long lead = headTime - playTimeNanos;
            // Arrival minus source time cancels constant latency. Keep the recent high
            // water mark across an early batch instead of skipping up to 100 ms of
            // intermediate poses every time TCP releases a delayed pair together.
            long offset = nowNanos - headTime;
            if (delta > 2 || nowNanos - lastArrivalNanos > MAX_DT_NANOS || offset >= slowestOffset) {
                slowestOffset = offset;
                lastPeakNanos = nowNanos;
            } else if (nowNanos - lastPeakNanos > JITTER_HOLD) {
                slowestOffset = Math.max(offset, slowestOffset - (nowNanos - lastArrivalNanos) / 25);
            }
            long extra = Math.clamp(slowestOffset - offset, 0L, JITTER_ALLOWANCE);
            long desired = TARGET_LEAD_NANOS + extra;
            if (lead > HARD_SNAP_LAG_NANOS) {
                // A long render stall or a source discontinuity must not create a delayed replay.
                playTimeNanos = headTime - TARGET_LEAD_NANOS;
                lead = TARGET_LEAD_NANOS;
                slowestOffset = offset;
                desired = TARGET_LEAD_NANOS;
            }
            // Single urgent samples should not accumulate new delay. Bounded slew
            // preserves monotonic replay and never extrapolates an unobserved turn.
            double adjustment = (lead - desired) / 320_000_000.0;
            playbackRate = Math.clamp(1.0 + adjustment, frame.hasPrev() ? .84 : 1.0, 1.12);

            prunePoints();
            lastUnpackedTick = newLatestTick;
            lastRawTick = frame.latestTick();
            lastArrivalNanos = nowNanos;
            // Keep the current frame immutable once any consumer has sampled it.
            if (frameNanos == 0) cachedFrameSnapshot = null;
            return true;
        }

        Snapshot sampleForFrame(int targetId, long fallbackNowNanos) {
            if (cachedFrameSnapshot != null && cachedFrameTargetId == targetId) {
                return cachedFrameSnapshot;
            }
            Snapshot snapshot = sampleAt(targetId, currentFrameNanos(fallbackNowNanos));
            cachedFrameTargetId = targetId;
            cachedFrameSnapshot = snapshot;
            return snapshot;
        }

        Snapshot sampleAt(int targetId, long nowNanos) {
            if (points.isEmpty() || targetId != activeTargetId) {
                return null;
            }
            if (nowNanos - lastArrivalNanos > IDLE_RATE_RESTORE_NANOS && playbackRate < 1.0) {
                playbackRate = 1.0;
            }
            advancePlayTime(nowNanos);
            prunePoints();

            Point first = points.getFirst();
            Point last = points.getLast();
            long firstTime = first.tick * TICK_NANOS;
            long lastTime = last.tick * TICK_NANOS;
            long t = Math.max(firstTime, Math.min(lastTime, playTimeNanos));

            if (points.size() == 1 || t <= firstTime) {
                return toSnapshot(first);
            }
            if (t >= lastTime) {
                return toSnapshot(last);
            }

            Point a = first;
            Point b = last;
            for (int i = 0; i < points.size() - 1; i++) {
                Point p0 = points.get(i);
                Point p1 = points.get(i + 1);
                if (t >= p0.tick * TICK_NANOS && t <= p1.tick * TICK_NANOS) {
                    a = p0;
                    b = p1;
                    break;
                }
            }
            long t0 = a.tick * TICK_NANOS;
            long t1 = b.tick * TICK_NANOS;
            if (t1 <= t0) {
                return toSnapshot(b);
            }
            float alpha = Math.max(0f, Math.min(1f, (t - t0) / (float) (t1 - t0)));
            return new Snapshot(
                    activeTargetId,
                    activeRevision,
                    rotLerp(alpha, a.yaw, b.yaw),
                    lerp(alpha, a.pitch, b.pitch),
                    lerp(alpha, a.aim, b.aim),
                    lerp(alpha, a.worldFov, b.worldFov),
                    lerp(alpha, a.handsFov, b.handsFov),
                    b.aspect);
        }

        double blendWorldFov(double targetWorldFov, long nowNanos) {
            if (!worldFovBlendActive) return targetWorldFov;
            double t = Math.max(0.0, Math.min(1.0, (nowNanos - fovBlendStartNanos) / (double) FOV_SWITCH_BLEND_NANOS));
            if (t >= 1.0) {
                worldFovBlendActive = false;
                return targetWorldFov;
            }
            return lerp(t, fovBlendFromWorld, targetWorldFov);
        }

        double blendHandsFov(double targetHandsFov, long nowNanos) {
            if (!handsFovBlendActive) return targetHandsFov;
            double t = Math.max(0.0, Math.min(1.0, (nowNanos - fovBlendStartNanos) / (double) FOV_SWITCH_BLEND_NANOS));
            if (t >= 1.0) {
                handsFovBlendActive = false;
                return targetHandsFov;
            }
            return lerp(t, fovBlendFromHands, targetHandsFov);
        }

        void recordRenderedWorldFov(double fov) {
            if (Double.isFinite(fov) && fov >= 1.0) lastRenderedWorldFov = fov;
        }

        void recordRenderedHandsFov(double fov) {
            if (Double.isFinite(fov) && fov >= 1.0) lastRenderedHandsFov = fov;
        }

        double lastRenderedWorldFov() {
            return lastRenderedWorldFov;
        }

        double lastRenderedHandsFov() {
            return lastRenderedHandsFov;
        }

        void cameraJump(int targetId) {
            if (points.isEmpty() || activeTargetId != targetId) return;
            Point latest = points.getLast();
            points.clear();
            points.add(latest);
            playTimeNanos = latest.tick * TICK_NANOS;
            playbackRate = 1.0;
            slowestOffset = lastArrivalNanos - playTimeNanos;
            cachedFrameSnapshot = null;
            worldFovBlendActive = handsFovBlendActive = false;
        }

        long currentLagNanos() {
            if (points.isEmpty()) return 0L;
            return Math.max(0L, points.getLast().tick * TICK_NANOS - playTimeNanos);
        }

        private void advancePlayTime(long nowNanos) {
            long dt = Math.max(0L, Math.min(MAX_DT_NANOS, nowNanos - lastAdvanceNanos));
            lastAdvanceNanos = Math.max(lastAdvanceNanos, nowNanos);
            if (points.isEmpty() || dt == 0L) return;
            long step = Math.round(dt * playbackRate);
            long headTime = points.getLast().tick * TICK_NANOS;
            long minTime = points.getFirst().tick * TICK_NANOS;
            playTimeNanos = Math.max(minTime, Math.min(headTime, playTimeNanos + step));
        }

        private void prunePoints() {
            while (points.size() > 2 && points.get(1).tick * TICK_NANOS <= playTimeNanos) {
                points.removeFirst();
            }
            while (points.size() > MAX_POINTS) {
                points.removeFirst();
            }
            if (!points.isEmpty()) {
                long minTime = points.getFirst().tick * TICK_NANOS;
                if (playTimeNanos < minTime) playTimeNanos = minTime;
            }
        }

        private Snapshot toSnapshot(Point p) {
            return new Snapshot(activeTargetId, activeRevision, p.yaw, p.pitch, p.aim,
                    p.worldFov, p.handsFov, p.aspect);
        }
    }
}
