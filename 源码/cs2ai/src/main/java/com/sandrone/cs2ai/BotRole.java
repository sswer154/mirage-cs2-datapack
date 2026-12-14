package com.sandrone.cs2ai;

import java.util.Locale;

/** Raid roles are independent of the legacy difficulty and squad assignment. */
enum BotRole {
    ROGUE(20, .60, 9),
    KNIGHT(42, .80, 10),
    BLACK_DIV(32, .85, 10),
    BLACK_DIV_ELITE(48, 1.00, 11),
    WEDGE(180, 1.10, 12);

    final int health;
    final double damage;
    final int cap;

    BotRole(int health, double damage, int cap) {
        this.health = health;
        this.damage = damage;
        this.cap = cap;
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
