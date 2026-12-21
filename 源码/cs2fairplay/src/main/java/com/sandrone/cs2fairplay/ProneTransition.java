package com.sandrone.cs2fairplay;

record ProneTransition(Phase phase, int deadline) {
    static final int RECOVERY_TICKS = 10;
    static final int RISING_TICKS = 14;
    static final int FIRE_LOCK_TICKS = 6;
    static final ProneTransition STANDING = new ProneTransition(Phase.STANDING, 0);
    static final ProneTransition PRONE = new ProneTransition(Phase.PRONE, 0);
    static final ProneTransition DOWNED = new ProneTransition(Phase.DOWNED, 0);

    ProneTransition request(boolean down, boolean grounded, boolean headroom, int now) {
        if (phase == Phase.DOWNED) return this;
        if (down && phase == Phase.STANDING && grounded) {
            return new ProneTransition(Phase.RECOVERY, now + RECOVERY_TICKS);
        }
        if (!down && phase == Phase.PRONE && headroom) {
            return new ProneTransition(Phase.RISING, now + RISING_TICKS);
        }
        return this;
    }

    ProneTransition tick(int now, boolean headroom) {
        if (!phase.transitioning() || deadline - now > 0) return this;
        return phase == Phase.RECOVERY || !headroom ? PRONE : STANDING;
    }

    enum Phase {
        OFF, STANDING, CROUCHING, RECOVERY, PRONE, RISING, DOWNED;

        boolean transitioning() {
            return this == RECOVERY || this == RISING;
        }

        boolean low() {
            return this == RECOVERY || this == PRONE || this == RISING || this == DOWNED;
        }

        boolean blocksMovement() {
            return this == RECOVERY || this == RISING;
        }

        boolean blocksHands(boolean moving) {
            return this == DOWNED || transitioning() || this == PRONE && moving;
        }
    }
}
