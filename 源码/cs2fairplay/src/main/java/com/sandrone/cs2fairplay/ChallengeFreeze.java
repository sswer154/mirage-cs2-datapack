package com.sandrone.cs2fairplay;

/** One team clock. Changing waves replenishes only the per-wave allowance. */
final class ChallengeFreeze {
    private int used;
    private int readyAt;

    void reset() {
        readyAt = 0;
        nextWave();
    }

    void nextWave() { used = 0; }

    String tryUse(int now) {
        if (used >= 2) return "本波全队已冻结两次，未消耗个人次数。";
        if (now < readyAt) return "全队冻结冷却还剩 " + ((readyAt - now + 19) / 20) + " 秒，未消耗个人次数。";
        readyAt = now + 300;
        used++;
        return null;
    }
}
