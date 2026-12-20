package com.sandrone.cs2fairplay;

/** Render-pass-independent timing for a single observed weapon. */
final class SpectatorPlayback {
    private SpectatorPlayback() {}

    static float sampleTime(int millis, long ageNanos, float duration) {
        float interpolation = Math.clamp(ageNanos, 0L, 100_000_000L) / 1_000_000_000f;
        return Math.clamp(millis / 1000f + interpolation, 0f, duration);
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
                case RUN -> (distance % 2f) * .5f * duration;
                case HOLD -> elapsed % duration;
                default -> Math.min(elapsed, duration);
            };
        }
    }
}
