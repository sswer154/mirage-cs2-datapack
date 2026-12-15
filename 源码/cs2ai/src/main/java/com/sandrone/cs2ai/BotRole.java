package com.sandrone.cs2ai;

import java.util.Locale;

/** Raid roles are independent of the legacy difficulty and squad assignment. */
enum BotRole {
    ROGUE(20, .60, 10, .00f, 0),
    KNIGHT(28, .80, 12, .00f, 4),
    BLACK_DIV(24, .85, 12, .10f, 4),
    BLACK_DIV_ELITE(34, 1.00, 15, .20f, 5),
    WEDGE(140, 1.10, 19, .20f, 6);

    final int health;
    final double damage;
    final int cap;
    final float apBonus;
    final int armorTier;

    BotRole(int health, double damage, int cap, float apBonus, int armorTier) {
        this.health = health;
        this.damage = damage;
        this.cap = cap;
        this.apBonus = apBonus;
        this.armorTier = armorTier;
    }

    int health(int players) {
        return this == KNIGHT ? (int) Math.round(health * (1 + .15 * (Math.clamp(players, 1, 4) - 1))) : health;
    }

    boolean blackFox() { return this != ROGUE && this != KNIGHT; }
    boolean fastAim() { return this == WEDGE || this == BLACK_DIV_ELITE; }

    static BotRole parse(String id) {
        for (var role : values()) if (role.name().equals(id.toUpperCase(Locale.ROOT))) return role;
        return null;
    }
}
