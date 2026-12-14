package com.sandrone.cs2ai;

/** Absolute server-tick deadlines. The exposure clock starts on arrival,
 * not while still sliding behind solid cover. */
final class PeekCycle {
    private int slideAt;
    private int returnAt;
    private int remaining;

    void hide(int now, int ticks) {
        slideAt = now + ticks;
        returnAt = 0;
        remaining = 0;
    }

    boolean hidden(int now) { return now < slideAt; }

    void expose(int now, int ticks, int budget) {
        returnAt = now + ticks;
        remaining = budget;
    }

    boolean visibleWindow(int now) { return now < returnAt; }
    boolean mayFire(int now) { return visibleWindow(now) && remaining > 0; }
    void fired() { if (remaining > 0) remaining--; }

    static int wedgeHide(int roll) { return 16 + Math.floorMod(roll, 11); }
    static int wedgeWindow(int roll) { return 13 + Math.floorMod(roll, 6); }
    static int wedgeBurst(int roll) { return 3 + Math.floorMod(roll, 3); }
}
