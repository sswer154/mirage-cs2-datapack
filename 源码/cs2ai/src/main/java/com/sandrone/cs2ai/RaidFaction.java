package com.sandrone.cs2ai;

import com.google.gson.JsonObject;
import java.util.Locale;

/** Opt in per placement. Existing single-faction maps never gain AI targets. */
enum RaidFaction {
    LEGACY, FOX, SCAV, BOSS, RUAF, CIVILIAN;

    static RaidFaction placement(JsonObject row, BotRole role) {
        if (!row.has("faction")) return LEGACY;
        var team = valueOf(row.get("faction").getAsString().toUpperCase(Locale.ROOT));
        if (team == LEGACY || role.blackFox() != (team == FOX) || role.terminalUnit() && team != BOSS)
            throw new IllegalArgumentException("兵种与阵营不匹配 " + role + " " + team);
        return team;
    }

    boolean hostilePlayer(boolean provoked) {
        return this != CIVILIAN && (this != RUAF || provoked);
    }

    boolean fights(RaidFaction other) {
        return this != other && this != LEGACY && other != LEGACY
                && this != CIVILIAN && other != CIVILIAN;
    }
}
