package com.sandrone.cs2ai;

/** A private simulation clock. World time is never modified. */
final class TrialClock {
    int tick;
    boolean paused;
    private boolean step;
    boolean advance() {
        if (paused && !step) return false;
        step = false;
        tick++;
        return true;
    }
    void pause(boolean value) { paused = value; step = false; }
    void single() { paused = true; step = true; }
    void skip(int deadline) {
        if (deadline > tick) tick = deadline - 1;
        step = true;
    }
}
