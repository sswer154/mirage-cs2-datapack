package com.sandrone.cs2fairplay;

/** Render-pass-independent timing for a single observed weapon. */
final class SpectatorPlayback {
    private SpectatorPlayback() {}

    static float sampleTime(int millis, long ageNanos, float duration) {
        return sampleTime(millis, ageNanos, duration, 1f);
    }

    static float sampleTime(int millis, long ageNanos, float duration, float speed) {
        float scale = Float.isFinite(speed) && speed > 0f ? speed : 1f;
        float interpolation = Math.clamp(ageNanos, 0L, 250_000_000L) / 1_000_000_000f * scale;
        return Math.clamp(millis / 1000f + interpolation, 0f, duration);
    }

    static long actionStartNanos(long nowNanos, float seconds, float speed) {
        float scale = Float.isFinite(speed) && speed > 0f ? speed : 1f;
        return nowNanos - (long) (Math.max(0f, seconds) / scale * 1_000_000_000.0);
    }

    static float elapsedActionSeconds(long nowNanos, long startNanos, float speed) {
        float scale = Float.isFinite(speed) && speed > 0f ? speed : 1f;
        return Math.max(0f, (nowNanos - startNanos) / 1_000_000_000f * scale);
    }

    static int clipPriority(String name) {
        if (name == null || name.isEmpty()) return 0;
        if (ChallengeGunRules.isReloadAnimation(name)) return 3;
        if (name.contains("draw") || name.contains("put_away")) return 2;
        return 1;
    }

    static final class ClipCatchup {
        private static final float MIN_CATCHUP_SECONDS = 0.04f;
        private static final float MAX_CATCHUP_SECONDS = 0.70f;
        private static final float CATCHUP_MULTIPLIER = 1.65f;

        private boolean catchingUp;
        private float current;
        private float goal;
        private long lastNanos;

        void reset() {
            catchingUp = false;
            current = 0f;
            goal = 0f;
            lastNanos = 0L;
        }

        void start(float targetSeconds, boolean allowCatchup, long nowNanos) {
            float target = Math.max(0f, targetSeconds);
            if (allowCatchup && target > MIN_CATCHUP_SECONDS && target <= MAX_CATCHUP_SECONDS) {
                catchingUp = true;
                current = 0f;
                goal = target;
                lastNanos = nowNanos;
            } else {
                catchingUp = false;
                current = target;
                goal = target;
                lastNanos = nowNanos;
            }
        }

        boolean isCatchingUp() {
            return catchingUp;
        }

        float advance(float targetSeconds, float duration, float speed, long nowNanos) {
            float scale = Float.isFinite(speed) && speed > 0f ? speed : 1f;
            float clampedTarget = Math.clamp(targetSeconds, 0f, duration);
            if (!catchingUp) {
                current = clampedTarget;
                goal = clampedTarget;
                lastNanos = nowNanos;
                return clampedTarget;
            }
            goal = Math.max(goal, clampedTarget);
            float dt = lastNanos == 0L ? 0f : Math.clamp((nowNanos - lastNanos) / 1_000_000_000f, 0f, 0.1f);
            lastNanos = nowNanos;
            current = Math.min(duration, current + dt * CATCHUP_MULTIPLIER * scale);
            if (current >= Math.min(goal, duration)) {
                current = Math.min(goal, duration);
                catchingUp = false;
            }
            return current;
        }
    }

    static boolean crossed(float before, float after, double cue) {
        return before < cue && cue <= after;
    }

    enum Phase { IDLE, START, RUN, HOLD, END }

    static final class Stride {
        private Phase phase = Phase.IDLE;
        private long started;
        private float distanceStart, distance, elapsed;

        void reset() {
            phase = Phase.IDLE;
            distanceStart = distance = elapsed = 0;
        }

        Phase advance(boolean running, boolean grounded, float walkDistance, long now, float intro, float outro) {
            if (running && (phase == Phase.IDLE || phase == Phase.END)) {
                phase = Phase.START;
                started = now;
                distanceStart = walkDistance;
            } else if (!running && phase != Phase.IDLE && phase != Phase.END) {
                phase = Phase.END;
                started = now;
            }
            elapsed = Math.max(0, now - started) / 1_000_000_000f;
            if (running && (phase != Phase.START || elapsed >= intro)) {
                Phase next = grounded ? Phase.RUN : Phase.HOLD;
                if (next != phase) {
                    distanceStart = walkDistance;
                    started = now;
                    elapsed = 0;
                }
                phase = next;
            } else if (phase == Phase.END && elapsed >= outro) {
                reset();
            }
            distance = Math.max(0, walkDistance - distanceStart);
            return phase;
        }

        float seconds(float duration) {
            if (duration <= 0f) return 0f;
            return switch (phase) {
                case RUN -> distance > 0.001f ? (distance % 2f) * .5f * duration : elapsed % duration;
                case HOLD -> elapsed % duration;
                default -> Math.min(elapsed, duration);
            };
        }
    }

    static final class SightSwitch {
        static final long DURATION_NANOS = 260_000_000L;
        private Object scopeKey;
        private int viewIndex = -1;
        private long started;
        private boolean active;

        void reset() {
            scopeKey = null;
            viewIndex = -1;
            started = 0L;
            active = false;
        }

        /** Returns true when the same scope switched zoom levels and a smooth transition began. */
        boolean switchTo(Object nextScope, int nextViewIndex, long nowNanos) {
            if (scopeKey == null || !scopeKey.equals(nextScope)) {
                scopeKey = nextScope;
                viewIndex = nextViewIndex;
                active = false;
                return false;
            }
            if (viewIndex == nextViewIndex) return false;
            viewIndex = nextViewIndex;
            started = nowNanos;
            active = true;
            return true;
        }

        float progress(long nowNanos) {
            if (!active) return 1f;
            float t = Math.clamp((nowNanos - started) / (float) DURATION_NANOS, 0f, 1f);
            if (t >= 1f) {
                active = false;
                return 1f;
            }
            float inv = 1f - t;
            return 1f - inv * inv * inv;
        }
    }
}
