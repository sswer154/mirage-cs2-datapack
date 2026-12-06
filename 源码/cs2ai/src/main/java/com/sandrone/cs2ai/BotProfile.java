package com.sandrone.cs2ai;

enum BotProfile {
    EASY(30, 1.4, 110, 13, 8.0f, 4.0f, 16, 22),
    NORMAL(40, 1.5, 120, 8, 12.0f, 2.2f, 11, 16),
    HARD(48, 1.6, 130, 5, 16.0f, 1.3f, 8, 12),
    BOSS(56, 1.7, 140, 3, 21.0f, 0.65f, 6, 10);

    final int sightRange;
    final double sightScale;
    final int fov;
    final int reactionTicks;
    final float turnPerTick;
    final float aimError;
    final int shotInterval;
    final int recoveryTicks;

    BotProfile(int sightRange, double sightScale, int fov, int reactionTicks, float turnPerTick, float aimError,
               int shotInterval, int recoveryTicks) {
        this.sightRange = sightRange;
        this.sightScale = sightScale;
        this.fov = fov;
        this.reactionTicks = reactionTicks;
        this.turnPerTick = turnPerTick;
        this.aimError = aimError;
        this.shotInterval = shotInterval;
        this.recoveryTicks = recoveryTicks;
    }
}
