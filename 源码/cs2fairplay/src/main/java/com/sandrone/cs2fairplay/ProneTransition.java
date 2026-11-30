package com.sandrone.cs2fairplay;

record ProneTransition(Phase phase, int deadline) {
    static final int LOWERING_TICKS = 10;
    static final int RISING_TICKS = 20;
    static final double MOTION_EPSILON_SQUARED = 1.0e-8;
    static final ProneTransition STANDING = new ProneTransition(Phase.STANDING, 0);
    static final ProneTransition PRONE = new ProneTransition(Phase.PRONE, 0);

    ProneTransition request(boolean down, boolean grounded, boolean headroom, int now) {
        if (down && phase == Phase.STANDING && grounded) {
            return new ProneTransition(Phase.LOWERING, now + LOWERING_TICKS);
        }
        if (!down && phase == Phase.PRONE && headroom) {
            return new ProneTransition(Phase.RISING, now + RISING_TICKS);
        }
        return this;
    }

    ProneTransition tick(int now, boolean headroom) {
        if (!phase.transitioning() || deadline - now > 0) return this;
        return phase == Phase.LOWERING || !headroom ? PRONE : STANDING;
    }

    enum Phase {
        OFF, STANDING, CROUCHING, LOWERING, PRONE, RISING;

        boolean transitioning() {
            return this == LOWERING || this == RISING;
        }

        boolean low() {
            return this == PRONE || this == RISING;
        }

        boolean blocksJump() {
            return low() || this == LOWERING;
        }

        boolean blocksHands(boolean moving) {
            return transitioning() || this == PRONE && moving;
        }
    }
}
