package com.sandrone.cs2ai;

enum BotProfile {
    EASY(30, 13, 8.0f, 4.0f, 16, 22),
    NORMAL(40, 8, 12.0f, 2.2f, 11, 16),
    HARD(48, 5, 16.0f, 1.3f, 8, 12);

    final int sightRange;
    final int reactionTicks;
    final float turnPerTick;
    final float aimError;
    final int shotInterval;
    final int recoveryTicks;

    BotProfile(int sightRange, int reactionTicks, float turnPerTick, float aimError,
               int shotInterval, int recoveryTicks) {
        this.sightRange = sightRange;
        this.reactionTicks = reactionTicks;
        this.turnPerTick = turnPerTick;
        this.aimError = aimError;
        this.shotInterval = shotInterval;
        this.recoveryTicks = recoveryTicks;
    }
}
