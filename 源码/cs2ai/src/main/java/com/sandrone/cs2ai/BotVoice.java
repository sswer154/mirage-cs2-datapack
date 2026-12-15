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
        GRENADE_EVADE("blackdiv.grenade_evade"),
        RELOAD("blackdiv.reload"),
        HEAL("blackdiv.heal"),
        DEATH("blackdiv.death"),
        AGGRO("knight.aggro"),
        PEEK("wedge.peek"),
        GAS("wedge.gas");

        final String path;

        Cue(String suffix) {
            path = "voice." + suffix;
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

    static boolean emit(TrainingBot bot, String zoneId, Cue cue) {
        if (bot.raid == null || !bot.raid.zoneId.equals(zoneId)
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
            boolean urgent = cue == Cue.GRENADE_EVADE || cue == Cue.DEATH;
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
