package com.sandrone.cs2ai;

/** Unmeasured parts decay with time, never treated as a fresh positive observation. */
final class BotVision {
    enum Visibility { UNKNOWN, NONE, PARTIAL, FULL }
    static Visibility classify(int seen, int tested) {
        if ((seen & tested) == 31) return Visibility.FULL;
        if ((seen & tested) != 0) return Visibility.PARTIAL;
        return tested == 31 ? Visibility.NONE : Visibility.UNKNOWN;
    }
    private final double[] progress = new double[5];
    private final int[] observed = new int[5];
    private int last;
    boolean stale(int now) { return now - last > 40; }
    double sample(int visible, int sampled, int now) {
        double confidence = 0, weight = 0;
        last = now;
        for (int i = 0; i < 5; i++) {
            int bit = 1 << i;
            if ((sampled & bit) == 0) continue;
            int age = Math.max(0, now - observed[i]);
            double old = Math.max(0, progress[i] - Math.max(0, age - 1) * .08);
            if ((visible & bit) != 0) {
                progress[i] = Math.min(1, old + (age == 0 && old > 0 ? 0 : .25));
                double w = i == 0 ? .4 : i == 1 ? .24 : .12;
                confidence += w * progress[i];
                weight += w;
            } else progress[i] = Math.max(0, old - .35);
            observed[i] = now;
        }
        return weight == 0 ? 0 : confidence / weight;
    }
}
