package com.sandrone.cs2fairplay;

/** Render-pass-independent timing for a single observed weapon. */
final class SpectatorPlayback {
    private SpectatorPlayback() {}

    // A packet or local gun event can bind a camera before its first render.
    // A new revision clears both identities even if the entity is reused.
    static final class ViewBinding {
        private final Runnable reset;
        private Object actor, connection;

        ViewBinding(Runnable reset) { this.reset = reset; }

        void bind(Object actor, Object connection) {
            if (this.actor == actor && this.connection == connection) return;
            if (this.actor != null) reset.run();
            this.actor = actor;
            this.connection = connection;
        }

        void clear() {
            actor = connection = null;
            reset.run();
        }
    }

    record Weapon(Object actor, int slot, Object gunId) {
        boolean matches(Object target, int selected, Object gun) {
            return actor == target && slot == selected && java.util.Objects.equals(gunId, gun);
        }
    }

    static float meleeThrust(float progress) {
        return progress > 0f && progress < 1f ? -0.12f * (float) Math.sin(Math.PI * progress) : 0f;
    }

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

    enum ShotSource { SERVER_ACTION, CLIENT_EVENT, SOUND_FALLBACK }

    /**
     * Deduplicates fire events across server action, client gun event, and sound fallback while keeping
     * up to {@link #MAX_ACTIVE} overlapping recoil tracks for rapid automatic fire.
     */
    static final class ShotTracker {
        static final int MAX_ACTIVE = 4;
        static final long PRIMARY_ACTIVE_WINDOW_NANOS = 250_000_000L;
        static final long CROSS_SOURCE_DEDUP_NANOS = 110_000_000L;
        static final long MIN_PRIMARY_INTERVAL_NANOS = 25_000_000L;
        static final long MIN_SOUND_INTERVAL_NANOS = 40_000_000L;

        private long lastServerNanos = Long.MIN_VALUE;
        private long lastClientEventNanos = Long.MIN_VALUE;
        private long lastSoundNanos = Long.MIN_VALUE;
        private long lastAcceptedNanos = Long.MIN_VALUE;
        // A main-thread stall can deliver several confirmed packets in the same frame.
        // Match each confirmed action to at most one early client/sound prediction.
        private final long[] pendingStarts = new long[6];
        private int pendingCount;
        private final long[] activeStarts = new long[MAX_ACTIVE];
        private int activeCount;

        boolean record(ShotSource source, long nowNanos) {
            return switch (source) {
                case SERVER_ACTION -> recordServer(nowNanos);
                case CLIENT_EVENT -> recordClient(nowNanos);
                case SOUND_FALLBACK -> recordSound(nowNanos);
            };
        }

        private boolean recordServer(long nowNanos) {
            lastServerNanos = nowNanos;
            while (pendingCount > 0) {
                long age = nowNanos - pendingStarts[0];
                System.arraycopy(pendingStarts, 1, pendingStarts, 0, --pendingCount);
                if (age >= 0 && age < CROSS_SOURCE_DEDUP_NANOS) return false;
            }
            pushStart(nowNanos);
            lastAcceptedNanos = nowNanos;
            return true;
        }

        private boolean recordClient(long nowNanos) {
            if (lastServerNanos != Long.MIN_VALUE && nowNanos - lastServerNanos < PRIMARY_ACTIVE_WINDOW_NANOS) {
                return false;
            }
            if (lastClientEventNanos != Long.MIN_VALUE
                    && nowNanos - lastClientEventNanos < MIN_PRIMARY_INTERVAL_NANOS) {
                return false;
            }
            if (lastAcceptedNanos != Long.MIN_VALUE
                    && nowNanos - lastAcceptedNanos < CROSS_SOURCE_DEDUP_NANOS
                    && (lastClientEventNanos == Long.MIN_VALUE || lastClientEventNanos < lastAcceptedNanos)) {
                return false;
            }
            lastClientEventNanos = nowNanos;
            lastAcceptedNanos = nowNanos;
            predict(nowNanos);
            return true;
        }

        private boolean recordSound(long nowNanos) {
            if (lastServerNanos != Long.MIN_VALUE && nowNanos - lastServerNanos < PRIMARY_ACTIVE_WINDOW_NANOS) {
                return false;
            }
            if (lastClientEventNanos != Long.MIN_VALUE
                    && nowNanos - lastClientEventNanos < PRIMARY_ACTIVE_WINDOW_NANOS) {
                return false;
            }
            if (lastSoundNanos != Long.MIN_VALUE && nowNanos - lastSoundNanos < MIN_SOUND_INTERVAL_NANOS) {
                return false;
            }
            lastSoundNanos = nowNanos;
            lastAcceptedNanos = nowNanos;
            predict(nowNanos);
            return true;
        }

        private void predict(long nowNanos) {
            if (pendingCount == pendingStarts.length) {
                System.arraycopy(pendingStarts, 1, pendingStarts, 0, --pendingCount);
            }
            pendingStarts[pendingCount++] = nowNanos;
            pushStart(nowNanos);
        }

        private void pushStart(long nowNanos) {
            if (activeCount == MAX_ACTIVE) {
                System.arraycopy(activeStarts, 1, activeStarts, 0, MAX_ACTIVE - 1);
                activeStarts[MAX_ACTIVE - 1] = nowNanos;
            } else {
                activeStarts[activeCount++] = nowNanos;
            }
        }

        int activeElapsedSeconds(long nowNanos, float duration, float rateScale, float[] out) {
            if (!Float.isFinite(duration) || duration <= 0f || activeCount == 0 || out == null || out.length == 0) {
                activeCount = 0;
                return 0;
            }
            float scale = Float.isFinite(rateScale) && rateScale > 0f ? rateScale : 1f;
            int kept = 0;
            for (int i = 0; i < activeCount; i++) {
                long start = activeStarts[i];
                float elapsed = Math.max(0f, (nowNanos - start) / 1_000_000_000f * scale);
                if (elapsed <= duration) {
                    activeStarts[kept] = start;
                    if (kept < out.length) out[kept] = elapsed;
                    kept++;
                }
            }
            activeCount = kept;
            return Math.min(kept, out.length);
        }

        boolean hasActive() {
            return activeCount > 0;
        }

        void clearActiveShotsOnly() {
            activeCount = 0;
        }

        void clear() {
            lastServerNanos = Long.MIN_VALUE;
            lastClientEventNanos = Long.MIN_VALUE;
            lastSoundNanos = Long.MIN_VALUE;
            lastAcceptedNanos = Long.MIN_VALUE;
            pendingCount = 0;
            activeCount = 0;
        }
    }

    static float fallbackHandsFov(float aim, float scopedFov) {
        float clampedAim = Math.clamp(aim, 0f, 1f);
        float target = Math.clamp(scopedFov, 1f, 175f);
        return 70f + clampedAim * (target - 70f);
    }

    static double fallbackWorldFov(double baseFov, float aim, float zoom) {
        float clampedAim = Math.clamp(aim, 0f, 1f);
        if (!Double.isFinite(baseFov) || baseFov < 1.0 || clampedAim <= 0f || !Float.isFinite(zoom) || zoom <= 1f) {
            return baseFov;
        }
        double magnification = 1.0 + (zoom - 1.0) * clampedAim;
        double halfRad = Math.atan(Math.tan(Math.toRadians(baseFov) / 2.0) / magnification);
        return Math.clamp(Math.toDegrees(2.0 * halfRad), 1.0, 175.0);
    }
}
