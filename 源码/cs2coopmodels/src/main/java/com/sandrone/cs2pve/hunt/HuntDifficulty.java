package com.sandrone.cs2pve.hunt;

import java.util.Locale;

/** Difficulty tiers and 1-4 player smooth scaling formulas for Hunt / Zombie Scenario. */
public enum HuntDifficulty {
    NORMAL("normal", "普通", 1.0f, 1.0f, -1, true, false, 1.0f),
    HARD("hard", "困难", 1.35f, 1.25f, 2, true, false, 1.35f),
    HELL("hell", "地狱", 1.75f, 1.55f, 1, false, true, 1.75f);

    public final String id;
    public final String label;
    public final float hpMultiplier;
    public final float damageMultiplier;
    /** Maximum squad wipe retries from checkpoint (-1 = unlimited). */
    public final int maxRetries;
    public final boolean showNonLethalTelegraphs;
    public final boolean extraPhase2Moves;
    public final float scoreMultiplier;

    HuntDifficulty(String id, String label, float hpMultiplier, float damageMultiplier,
                   int maxRetries, boolean showNonLethalTelegraphs, boolean extraPhase2Moves,
                   float scoreMultiplier) {
        this.id = id;
        this.label = label;
        this.hpMultiplier = hpMultiplier;
        this.damageMultiplier = damageMultiplier;
        this.maxRetries = maxRetries;
        this.showNonLethalTelegraphs = showNonLethalTelegraphs;
        this.extraPhase2Moves = extraPhase2Moves;
        this.scoreMultiplier = scoreMultiplier;
    }

    public static HuntDifficulty parse(String raw) {
        if (raw == null) return NORMAL;
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "hard", "困难" -> HARD;
            case "hell", "地狱" -> HELL;
            default -> NORMAL;
        };
    }

    public boolean canRetry(int retriesUsed) {
        return maxRetries < 0 || retriesUsed < maxRetries;
    }

    /** Hard active zombie cap scaled for 1-4 players to preserve TPS while keeping horde density. */
    public int activeMobCap(int playerCount) {
        return switch (Math.clamp(playerCount, 1, 4)) {
            case 1 -> 24;
            case 2 -> 28;
            case 3 -> 32;
            default -> 36;
        };
    }

    public float mobHpScale(int playerCount) {
        int n = Math.clamp(playerCount, 1, 4);
        return hpMultiplier * (1.0f + 0.18f * (n - 1));
    }

    public float objectiveHpScale(int playerCount) {
        int n = Math.clamp(playerCount, 1, 4);
        return hpMultiplier * (1.0f + 0.35f * (n - 1));
    }

    public float bossHpScale(int playerCount) {
        int n = Math.clamp(playerCount, 1, 4);
        return hpMultiplier * (1.0f + 0.55f * (n - 1));
    }

    /** Extra checkpoint coin compensation per player so 4-player squads never starve on kill-sharing. */
    public int checkpointCoinBonus(int playerCount, int baseBonus) {
        int n = Math.clamp(playerCount, 1, 4);
        float factor = 1.0f + 0.15f * (n - 1);
        return Math.round(Math.max(0, baseBonus) * factor);
    }

    public float spawnRateScale(int playerCount) {
        int n = Math.clamp(playerCount, 1, 4);
        return 1.0f + 0.22f * (n - 1);
    }
}
