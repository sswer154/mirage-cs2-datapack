package com.sandrone.cs2ai;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;

/** Direct holders keep the dedicated server's registry compatible with vanilla clients. */
final class BotVoice {
    static final int RANGE = 24;

    enum Cue {
        SPOT("blackdiv.spot"),
        FLANK("blackdiv.flank"),
        GRENADE_THROW("blackdiv.grenade_throw"),
        GRENADE_EVADE("blackdiv.grenade_evade", true),
        RELOAD("blackdiv.reload"),
        HEAL("blackdiv.heal"),
        DEATH("blackdiv.death", true),
        AGGRO("knight.aggro"),
        PEEK("wedge.peek"),
        GAS("wedge.gas"),
        WEDGE_SPOT("wedge.spot"),
        WEDGE_GRENADE_THROW("wedge.grenade_throw"),
        WEDGE_GRENADE_EVADE("wedge.grenade_evade", true),
        WEDGE_RELOAD("wedge.reload"),
        WEDGE_HEAL("wedge.heal"),
        WEDGE_DEATH("wedge.death", true),
        KNIGHT_GRENADE_EVADE("knight.grenade_evade", true),
        KNIGHT_RELOAD("knight.reload"),
        KNIGHT_HEAL("knight.heal"),
        KNIGHT_DEATH("knight.death", true);

        final String path;
        final boolean urgent;

        Cue(String suffix) {
            this(suffix, false);
        }

        Cue(String suffix, boolean urgent) {
            path = "voice." + suffix;
            this.urgent = urgent;
        }
    }

    private static final Map<Cue, Holder<SoundEvent>> SOUNDS = new EnumMap<>(Cue.class);
    private static final Cooldowns COOLDOWNS = new Cooldowns();

    static {
        for (Cue cue : Cue.values()) {
            var key = ResourceLocation.fromNamespaceAndPath("cs2ai", cue.path);
            SOUNDS.put(cue, Holder.direct(SoundEvent.createFixedRangeEvent(key, RANGE)));
        }
    }

    private BotVoice() {}

    static Cue spotCue(BotRole role) {
        return switch (role) {
            case WEDGE -> Cue.WEDGE_SPOT;
            case KNIGHT -> Cue.AGGRO;
            case BLACK_DIV, BLACK_DIV_ELITE -> Cue.SPOT;
            case ROGUE -> null;
        };
    }

    static Cue grenadeThrowCue(BotRole role, boolean teargas) {
        return switch (role) {
            case WEDGE -> teargas ? Cue.GAS : Cue.WEDGE_GRENADE_THROW;
            case BLACK_DIV, BLACK_DIV_ELITE -> Cue.GRENADE_THROW;
            case KNIGHT, ROGUE -> null;
        };
    }

    static Cue grenadeEvadeCue(BotRole role) {
        return switch (role) {
            case WEDGE -> Cue.WEDGE_GRENADE_EVADE;
            case KNIGHT -> Cue.KNIGHT_GRENADE_EVADE;
            case BLACK_DIV, BLACK_DIV_ELITE -> Cue.GRENADE_EVADE;
            case ROGUE -> null;
        };
    }

    static Cue reloadCue(BotRole role) {
        return switch (role) {
            case WEDGE -> Cue.WEDGE_RELOAD;
            case KNIGHT -> Cue.KNIGHT_RELOAD;
            case BLACK_DIV, BLACK_DIV_ELITE -> Cue.RELOAD;
            case ROGUE -> null;
        };
    }

    static Cue healCue(BotRole role) {
        return switch (role) {
            case WEDGE -> Cue.WEDGE_HEAL;
            case KNIGHT -> Cue.KNIGHT_HEAL;
            case BLACK_DIV, BLACK_DIV_ELITE -> Cue.HEAL;
            case ROGUE -> null;
        };
    }

    static Cue deathCue(BotRole role) {
        return switch (role) {
            case WEDGE -> Cue.WEDGE_DEATH;
            case KNIGHT -> Cue.KNIGHT_DEATH;
            case BLACK_DIV, BLACK_DIV_ELITE -> Cue.DEATH;
            case ROGUE -> null;
        };
    }

    static boolean emit(TrainingBot bot, String zoneId, Cue cue) {
        if (cue == null || bot.raid == null || !bot.raid.zoneId.equals(zoneId)
                || !(bot.level() instanceof ServerLevel level) || bot.isSilent()) return false;
        if (!COOLDOWNS.claim(level.dimension().location().toString(), zoneId, bot.getUUID(),
                cue, level.getGameTime())) return false;
        level.playSeededSound(null, bot.getX(), bot.getEyeY(), bot.getZ(), SOUNDS.get(cue),
                SoundSource.HOSTILE, 1f, 1f, level.getRandom().nextLong());
        return true;
    }

    static void clear() {
        COOLDOWNS.clear();
    }

    static void clear(ServerLevel level, String zoneId) {
        COOLDOWNS.clear(level.dimension().location().toString(), zoneId);
    }

    /** Server thread only. An urgent call may interrupt ordinary chatter, but cannot repeat. */
    static final class Cooldowns {
        private record Key(String dimension, String zone, UUID speaker, Cue cue) {}
        private final Map<Key, Long> deadlines = new HashMap<>();
        private long sweepAt;

        boolean claim(String dimension, String zone, UUID speaker, Cue cue, long now) {
            if (zone == null || zone.isBlank() || speaker == null || cue == null) return false;
            if (now >= sweepAt) {
                deadlines.values().removeIf(expiry -> expiry <= now);
                sweepAt = now + 128;
            }
            var personal = new Key(dimension, zone, speaker, cue);
            var squad = new Key(dimension, zone, null, cue);
            var anyPersonal = new Key(dimension, zone, speaker, null);
            var anySquad = new Key(dimension, zone, null, null);
            boolean urgent = cue.urgent;
            if (active(personal, now) || active(squad, now)
                    || !urgent && (active(anyPersonal, now) || active(anySquad, now))) return false;
            deadlines.put(personal, now + 36);
            deadlines.put(squad, now + 12);
            deadlines.put(anyPersonal, now + 8);
            deadlines.put(anySquad, now + 4);
            return true;
        }

        private boolean active(Key key, long now) {
            return deadlines.getOrDefault(key, Long.MIN_VALUE) > now;
        }

        void clear(String dimension, String zone) {
            deadlines.keySet().removeIf(k -> k.dimension.equals(dimension) && k.zone.equals(zone));
        }

        void clear() {
            deadlines.clear();
            sweepAt = 0;
        }
    }
}
