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
    BOSS_TAGILLA(150, 1.08, 19, .40f, 6, 54, Math.cos(Math.toRadians(80)), 52, 16, 240, 1000, false),
    BOSS_RESHALA(90, .95, 15, .10f, 0, 56, Math.cos(Math.toRadians(80)), 52, 16, 200, 900, false),
    GUARD_RESHALA(52, .92, 14, .10f, 4, 54, Math.cos(Math.toRadians(78)), 50, 15, 200, 860, false),
    BOSS_SANITAR(155, .98, 16, .15f, 0, 58, Math.cos(Math.toRadians(80)), 54, 16, 220, 960, false),
    GUARD_SANITAR(85, .95, 15, .15f, 5, 56, Math.cos(Math.toRadians(78)), 52, 15, 200, 900, false),
    BOSS_GLUHAR(130, 1.06, 19, .20f, 5, 64, Math.cos(Math.toRadians(82)), 58, 16, 240, 1000, false),
    GUARD_GLUHAR_ASSAULT(65, .98, 16, .15f, 5, 58, Math.cos(Math.toRadians(80)), 54, 15, 220, 920, false),
    GUARD_GLUHAR_SCOUT(48, .90, 14, .10f, 4, 66, Math.cos(Math.toRadians(82)), 58, 16, 220, 920, false),
    GUARD_GLUHAR_SECURITY(72, 1.00, 17, .15f, 5, 56, Math.cos(Math.toRadians(80)), 54, 15, 220, 920, false);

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
    boolean terminalBoss() {
        return this == BOSS_KILLA || this == BOSS_TAGILLA
                || this == BOSS_RESHALA || this == BOSS_SANITAR || this == BOSS_GLUHAR;
    }
    boolean terminalGuard() {
        return this == GUARD_RESHALA || this == GUARD_SANITAR
                || this == GUARD_GLUHAR_ASSAULT || this == GUARD_GLUHAR_SCOUT || this == GUARD_GLUHAR_SECURITY;
    }
    boolean terminalUnit() { return terminalBoss() || terminalGuard(); }
    boolean fixedPenetration() { return this == BOSS_TAGILLA; }
    boolean fastAim() {
        return this == WEDGE || this == BLACK_DIV_ELITE || terminalBoss()
                || this == GUARD_GLUHAR_ASSAULT || this == GUARD_GLUHAR_SECURITY;
    }
    boolean warnsBeforeFire() { return this != BOSS_KILLA && this != GUARD_SANITAR; }
    boolean painkiller() {
        return this == BOSS_KILLA || this == BOSS_TAGILLA
                || this == BOSS_SANITAR || this == GUARD_SANITAR
                || this == BOSS_GLUHAR || this == GUARD_GLUHAR_ASSAULT
                || this == GUARD_GLUHAR_SCOUT || this == GUARD_GLUHAR_SECURITY;
    }
    float regenPer40Ticks() {
        return switch (this) {
            case BOSS_SANITAR -> 0.30f;
            case BOSS_TAGILLA, GUARD_SANITAR -> 0.25f;
            default -> 0f;
        };
    }
    int reloadThreshold() { return this == BOSS_KILLA || this == BOSS_GLUHAR ? 15 : -1; }

    static BotRole parse(String id) {
        for (var role : values()) if (role.name().equals(id.toUpperCase(Locale.ROOT))) return role;
        return null;
    }
}
