package com.sandrone.cs2ai;

import java.util.Locale;

/** Raid roles are independent of the legacy difficulty and squad assignment. */
enum BotRole {
    ROGUE(20, .60, 10, .00f, 0, 40, Math.cos(Math.toRadians(65)), 30, 12, 120, 400, false),
    KNIGHT(28, .80, 12, .00f, 4, 48, Math.cos(Math.toRadians(72)), 38, 14, 160, 600, false),
    BLACK_DIV(24, .85, 12, .10f, 4, 60, Math.cos(Math.toRadians(80)), 50, 16, 200, 900, true),
    BLACK_DIV_ELITE(34, 1.00, 15, .20f, 5, 66, Math.cos(Math.toRadians(82)), 54, 16, 220, 1000, true),
    WEDGE(140, 1.10, 19, .20f, 6, 72, Math.cos(Math.toRadians(85)), 58, 18, 240, 1100, true),
    BOSS_KILLA(110, 1.05, 18, .20f, 5, 64, Math.cos(Math.toRadians(82)), 56, 16, 240, 1000, false),
    BOSS_TAGILLA(150, 1.08, 19, .40f, 6, 54, Math.cos(Math.toRadians(80)), 52, 16, 240, 1000, false);

    final int health;
    final double damage;
    final int cap;
    final float apBonus;
    final int armorTier;
    final int visionRange;
    final double fovCos;
    final int gunshotHear;
    final int stepHear;
    final int hotMemory;
    final int warmMemory;
    final boolean darkImmune;

    BotRole(int health, double damage, int cap, float apBonus, int armorTier,
            int visionRange, double fovCos, int gunshotHear, int stepHear,
            int hotMemory, int warmMemory, boolean darkImmune) {
        this.health = health;
        this.damage = damage;
        this.cap = cap;
        this.apBonus = apBonus;
        this.armorTier = armorTier;
        this.visionRange = visionRange;
        this.fovCos = fovCos;
        this.gunshotHear = gunshotHear;
        this.stepHear = stepHear;
        this.hotMemory = hotMemory;
        this.warmMemory = warmMemory;
        this.darkImmune = darkImmune;
    }

    int health(int players) {
        return this == KNIGHT ? (int) Math.round(health * (1 + .15 * (Math.clamp(players, 1, 4) - 1))) : health;
    }

    boolean blackFox() { return this == BLACK_DIV || this == BLACK_DIV_ELITE || this == WEDGE; }
    boolean terminalBoss() { return this == BOSS_KILLA || this == BOSS_TAGILLA; }
    boolean fixedPenetration() { return this == BOSS_TAGILLA; }
    boolean fastAim() { return this == WEDGE || this == BLACK_DIV_ELITE || terminalBoss(); }
    boolean warnsBeforeFire() { return this != BOSS_KILLA; }
    boolean painkiller() { return terminalBoss(); }
    float regenPer40Ticks() { return this == BOSS_TAGILLA ? 0.25f : 0f; }
    int reloadThreshold() { return this == BOSS_KILLA ? 15 : -1; }

    static BotRole parse(String id) {
        for (var role : values()) if (role.name().equals(id.toUpperCase(Locale.ROOT))) return role;
        return null;
    }
}
