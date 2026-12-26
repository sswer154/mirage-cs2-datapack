package com.sandrone.cs2pve.hunt;

/** Pure-Java S / A / B / C evaluator for completed Hunt runs. */
public final class HuntGrading {
    public enum Rank {
        S("S", 0xFFCC22),
        A("A", 0x66EE88),
        B("B", 0x55BBFF),
        C("C", 0xCCCCCC);

        public final String label;
        public final int colorRgb;

        Rank(String label, int colorRgb) {
            this.label = label;
            this.colorRgb = colorRgb;
        }
    }

    public record Result(Rank rank, int score, int elapsedSeconds, int retries, int totalDowns) {}

    public static Result evaluate(HuntDifficulty difficulty, int elapsedSeconds, int parSeconds,
                                  int retries, int totalDowns) {
        int safePar = Math.max(60, parSeconds);
        int safeElapsed = Math.max(1, elapsedSeconds);
        double timeRatio = safeElapsed / (double) safePar;
        int raw = 1000;
        if (timeRatio <= 0.85) raw += 300;
        else if (timeRatio <= 1.0) raw += 180;
        else if (timeRatio <= 1.25) raw += 60;
        else raw -= Math.min(350, (int) Math.round((timeRatio - 1.25) * 300));
        if (retries == 0) raw += 200;
        else raw -= retries * 180;
        if (totalDowns == 0) raw += 120;
        else raw -= Math.min(240, totalDowns * 35);
        int score = Math.max(100, Math.round(Math.max(100, raw) * difficulty.scoreMultiplier));
        Rank rank;
        if (retries == 0 && timeRatio <= 1.05 && totalDowns <= 2) rank = Rank.S;
        else if (retries <= 1 && timeRatio <= 1.30 && totalDowns <= 6) rank = Rank.A;
        else if (retries <= 2 && timeRatio <= 1.65) rank = Rank.B;
        else rank = Rank.C;
        return new Result(rank, score, safeElapsed, retries, totalDowns);
    }

    private HuntGrading() {}
}
