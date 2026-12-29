package com.sandrone.cs2ai;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Direct holders keep the dedicated server's registry compatible with vanilla clients. */
final class BotVoice {
    static final int RANGE = 24;

    enum Cue {
        ROGUE_SPOT("rogue.spot"),
        ROGUE_GRENADE_THROW("rogue.grenade_throw"),
        ROGUE_GRENADE_EVADE("rogue.grenade_evade", true),
        ROGUE_RELOAD("rogue.reload"),
        ROGUE_HEAL("rogue.heal"),
        ROGUE_DEATH("rogue.death", true),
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
        KNIGHT_DEATH("knight.death", true),
        KILLA_SPOT("killa.spot"),
        KILLA_AGGRO("killa.aggro"),
        KILLA_GRENADE_THROW("killa.grenade_throw"),
        KILLA_GRENADE_EVADE("killa.grenade_evade", true),
        KILLA_RELOAD("killa.reload"),
        KILLA_HEAL("killa.heal"),
        KILLA_DEATH("killa.death", true),
        TAGILLA_SPOT("tagilla.spot"),
        TAGILLA_AGGRO("tagilla.aggro"),
        TAGILLA_MELEE("tagilla.melee"),
        TAGILLA_RALLY("tagilla.rally"),
        TAGILLA_GRENADE_THROW("tagilla.grenade_throw"),
        TAGILLA_GRENADE_EVADE("tagilla.grenade_evade", true),
        TAGILLA_RELOAD("tagilla.reload"),
        TAGILLA_HEAL("tagilla.heal"),
        TAGILLA_DEATH("tagilla.death", true),
        RESHALA_SPOT("reshala.spot"),
        RESHALA_GRENADE_THROW("reshala.grenade_throw"),
        RESHALA_GRENADE_EVADE("reshala.grenade_evade", true),
        RESHALA_RELOAD("reshala.reload"),
        RESHALA_HEAL("reshala.heal"),
        RESHALA_DEATH("reshala.death", true),
        SANITAR_SPOT("sanitar.spot"),
        SANITAR_STIM("sanitar.stim"),
        SANITAR_GRENADE_THROW("sanitar.grenade_throw"),
        SANITAR_GRENADE_EVADE("sanitar.grenade_evade", true),
        SANITAR_RELOAD("sanitar.reload"),
        SANITAR_HEAL("sanitar.heal"),
        SANITAR_DEATH("sanitar.death", true),
        GLUHAR_SPOT("gluhar.spot"),
        GLUHAR_ASSAULT("gluhar.assault"),
        GLUHAR_GRENADE_THROW("gluhar.grenade_throw"),
        GLUHAR_GRENADE_EVADE("gluhar.grenade_evade", true),
        GLUHAR_RELOAD("gluhar.reload"),
        GLUHAR_HEAL("gluhar.heal"),
        GLUHAR_DEATH("gluhar.death", true);

        final String path;
        final boolean urgent;

        boolean death() {
            return this == DEATH || this == ROGUE_DEATH || this == KNIGHT_DEATH || this == WEDGE_DEATH
                    || this == KILLA_DEATH || this == TAGILLA_DEATH
                    || this == RESHALA_DEATH || this == SANITAR_DEATH || this == GLUHAR_DEATH;
        }

        boolean wedge() {
            return path.startsWith("voice.wedge.");
        }

        int priority() {
            if (death()) return 100;
            if (urgent) return 80;
            return switch (this) {
                case GRENADE_THROW, ROGUE_GRENADE_THROW, WEDGE_GRENADE_THROW, GAS,
                     KILLA_GRENADE_THROW, TAGILLA_GRENADE_THROW, TAGILLA_MELEE,
                     RESHALA_GRENADE_THROW, SANITAR_GRENADE_THROW, SANITAR_STIM, GLUHAR_GRENADE_THROW -> 60;
                case SPOT, ROGUE_SPOT, WEDGE_SPOT, AGGRO,
                     KILLA_SPOT, KILLA_AGGRO, TAGILLA_SPOT, TAGILLA_AGGRO, TAGILLA_RALLY,
                     RESHALA_SPOT, SANITAR_SPOT, GLUHAR_SPOT, GLUHAR_ASSAULT -> 50;
                case FLANK, PEEK -> 40;
                case HEAL, ROGUE_HEAL, WEDGE_HEAL, KNIGHT_HEAL, KILLA_HEAL, TAGILLA_HEAL,
                     RESHALA_HEAL, SANITAR_HEAL, GLUHAR_HEAL -> 30;
                default -> 20;
            };
        }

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
    private static final Map<UUID, Request> PENDING = new LinkedHashMap<>();
    private record Request(ServerLevel level, String zone, Cue cue, BotVoiceWire voice) {}

    static {
        for (Cue cue : Cue.values()) {
            var key = ResourceLocation.fromNamespaceAndPath("cs2ai", cue.path);
            SOUNDS.put(cue, Holder.direct(SoundEvent.createFixedRangeEvent(key, RANGE)));
        }
    }

    private BotVoice() {}

    static Holder<SoundEvent> sound(Cue cue) { return SOUNDS.get(cue); }

    static void register(IEventBus bus) {
        bus.addListener(EventPriority.LOWEST, (ServerTickEvent.Post event) -> {
            if (PENDING.isEmpty()) return;
            var requests = java.util.List.copyOf(PENDING.values());
            PENDING.clear();
            for (var req : requests) {
                var level = req.level;
                if (level.getServer() != event.getServer()) continue;
                if (COOLDOWNS.claim(level.dimension().location().toString(), req.zone, req.voice.speaker(),
                        req.cue, level.getGameTime())) req.voice.send(level, req.cue);
            }
        });
        bus.addListener((net.neoforged.neoforge.event.server.ServerStoppedEvent event) -> clear());
    }

    static boolean supersedes(Cue queued, Cue next) {
        return next != null && (queued == null || next.priority() > queued.priority());
    }

    static Cue spotCue(BotRole role) {
        return switch (role) {
            case WEDGE -> Cue.WEDGE_SPOT;
            case KNIGHT -> Cue.AGGRO;
            case BLACK_DIV, BLACK_DIV_ELITE -> Cue.SPOT;
            case ROGUE -> Cue.ROGUE_SPOT;
            case BOSS_KILLA -> Cue.KILLA_SPOT;
            case BOSS_TAGILLA -> Cue.TAGILLA_SPOT;
            case BOSS_RESHALA, GUARD_RESHALA -> Cue.RESHALA_SPOT;
            case BOSS_SANITAR, GUARD_SANITAR -> Cue.SANITAR_SPOT;
            case BOSS_GLUHAR, GUARD_GLUHAR_ASSAULT, GUARD_GLUHAR_SCOUT, GUARD_GLUHAR_SECURITY -> Cue.GLUHAR_SPOT;
        };
    }

    static Cue grenadeThrowCue(BotRole role, boolean teargas) {
        return switch (role) {
            case WEDGE -> teargas ? Cue.GAS : Cue.WEDGE_GRENADE_THROW;
            case BLACK_DIV, BLACK_DIV_ELITE -> Cue.GRENADE_THROW;
            case KNIGHT -> null;
            case ROGUE -> Cue.ROGUE_GRENADE_THROW;
            case BOSS_KILLA -> Cue.KILLA_GRENADE_THROW;
            case BOSS_TAGILLA -> Cue.TAGILLA_GRENADE_THROW;
            case BOSS_RESHALA, GUARD_RESHALA -> Cue.RESHALA_GRENADE_THROW;
            case BOSS_SANITAR, GUARD_SANITAR -> Cue.SANITAR_GRENADE_THROW;
            case BOSS_GLUHAR, GUARD_GLUHAR_ASSAULT, GUARD_GLUHAR_SCOUT, GUARD_GLUHAR_SECURITY -> Cue.GLUHAR_GRENADE_THROW;
        };
    }

    static Cue grenadeEvadeCue(BotRole role) {
        return switch (role) {
            case WEDGE -> Cue.WEDGE_GRENADE_EVADE;
            case KNIGHT -> Cue.KNIGHT_GRENADE_EVADE;
            case BLACK_DIV, BLACK_DIV_ELITE -> Cue.GRENADE_EVADE;
            case ROGUE -> Cue.ROGUE_GRENADE_EVADE;
            case BOSS_KILLA -> Cue.KILLA_GRENADE_EVADE;
            case BOSS_TAGILLA -> Cue.TAGILLA_GRENADE_EVADE;
            case BOSS_RESHALA, GUARD_RESHALA -> Cue.RESHALA_GRENADE_EVADE;
            case BOSS_SANITAR, GUARD_SANITAR -> Cue.SANITAR_GRENADE_EVADE;
            case BOSS_GLUHAR, GUARD_GLUHAR_ASSAULT, GUARD_GLUHAR_SCOUT, GUARD_GLUHAR_SECURITY -> Cue.GLUHAR_GRENADE_EVADE;
        };
    }

    static Cue reloadCue(BotRole role) {
        return switch (role) {
            case WEDGE -> Cue.WEDGE_RELOAD;
            case KNIGHT -> Cue.KNIGHT_RELOAD;
            case BLACK_DIV, BLACK_DIV_ELITE -> Cue.RELOAD;
            case ROGUE -> Cue.ROGUE_RELOAD;
            case BOSS_KILLA -> Cue.KILLA_RELOAD;
            case BOSS_TAGILLA -> Cue.TAGILLA_RELOAD;
            case BOSS_RESHALA, GUARD_RESHALA -> Cue.RESHALA_RELOAD;
            case BOSS_SANITAR, GUARD_SANITAR -> Cue.SANITAR_RELOAD;
            case BOSS_GLUHAR, GUARD_GLUHAR_ASSAULT, GUARD_GLUHAR_SCOUT, GUARD_GLUHAR_SECURITY -> Cue.GLUHAR_RELOAD;
        };
    }

    static Cue healCue(BotRole role) {
        return switch (role) {
            case WEDGE -> Cue.WEDGE_HEAL;
            case KNIGHT -> Cue.KNIGHT_HEAL;
            case BLACK_DIV, BLACK_DIV_ELITE -> Cue.HEAL;
            case ROGUE -> Cue.ROGUE_HEAL;
            case BOSS_KILLA -> Cue.KILLA_HEAL;
            case BOSS_TAGILLA -> Cue.TAGILLA_HEAL;
            case BOSS_RESHALA, GUARD_RESHALA -> Cue.RESHALA_HEAL;
            case BOSS_SANITAR, GUARD_SANITAR -> Cue.SANITAR_HEAL;
            case BOSS_GLUHAR, GUARD_GLUHAR_ASSAULT, GUARD_GLUHAR_SCOUT, GUARD_GLUHAR_SECURITY -> Cue.GLUHAR_HEAL;
        };
    }

    static Cue deathCue(BotRole role) {
        return switch (role) {
            case WEDGE -> Cue.WEDGE_DEATH;
            case KNIGHT -> Cue.KNIGHT_DEATH;
            case BLACK_DIV, BLACK_DIV_ELITE -> Cue.DEATH;
            case ROGUE -> Cue.ROGUE_DEATH;
            case BOSS_KILLA -> Cue.KILLA_DEATH;
            case BOSS_TAGILLA -> Cue.TAGILLA_DEATH;
            case BOSS_RESHALA, GUARD_RESHALA -> Cue.RESHALA_DEATH;
            case BOSS_SANITAR, GUARD_SANITAR -> Cue.SANITAR_DEATH;
            case BOSS_GLUHAR, GUARD_GLUHAR_ASSAULT, GUARD_GLUHAR_SCOUT, GUARD_GLUHAR_SECURITY -> Cue.GLUHAR_DEATH;
        };
    }

    // A pack can give a key several files or reference a second event. Reject a resolved file
    // under a different known voice directory, but preserve packs with their own layout.
    static boolean matchesFile(Cue cue, String path) {
        if (!path.startsWith("voice/")) return true;
        int end = path.indexOf('/', 6);
        if (end < 0) return true;
        String folder = path.substring(6, end);
        return switch (folder) {
            case "blackdiv", "rogue", "knight", "wedge", "killa", "tagilla", "reshala", "sanitar", "gluhar" ->
                    cue.path.startsWith("voice." + folder + ".");
            default -> true;
        };
    }

    // Also guard direct tactical calls (flank, peek) that do not pass a role-specific selector.
    static boolean accepts(BotRole role, Cue cue) {
        if (cue == null || role == null) return false;
        return cue.path.startsWith(switch (role) {
            case BLACK_DIV, BLACK_DIV_ELITE -> "voice.blackdiv.";
            case KNIGHT -> "voice.knight.";
            case WEDGE -> "voice.wedge.";
            case ROGUE -> "voice.rogue.";
            case BOSS_KILLA -> "voice.killa.";
            case BOSS_TAGILLA -> "voice.tagilla.";
            case BOSS_RESHALA, GUARD_RESHALA -> "voice.reshala.";
            case BOSS_SANITAR, GUARD_SANITAR -> "voice.sanitar.";
            case BOSS_GLUHAR, GUARD_GLUHAR_ASSAULT, GUARD_GLUHAR_SCOUT, GUARD_GLUHAR_SECURITY -> "voice.gluhar.";
        });
    }

    static boolean emit(TrainingBot bot, String zoneId, Cue cue) {
        if (bot.raid == null || !accepts(bot.raid.role, cue) || !bot.raid.zoneId.equals(zoneId)
                || !(bot.level() instanceof ServerLevel level) || bot.isSilent()) return false;
        if (!cue.death() && !bot.isAlive()) return false;
        var id = bot.getUUID();
        var queued = PENDING.get(id);
        if (!supersedes(queued == null ? null : queued.cue, cue)) return false;
        PENDING.put(id, new Request(level, zoneId, cue,
                new BotVoiceWire(id, cue.path, bot.getX(), bot.getEyeY(), bot.getZ())));
        return true;
    }

    static void clear() {
        PENDING.clear();
        COOLDOWNS.clear();
    }

    static void clear(ServerLevel level, String zoneId) {
        PENDING.values().removeIf(r -> r.level == level && r.zone.equals(zoneId));
        COOLDOWNS.clear(level.dimension().location().toString(), zoneId);
    }

    /** Server thread only. An urgent call may interrupt ordinary chatter, but cannot repeat. */
    static final class Cooldowns {
        private record Key(String dimension, String zone, UUID speaker, Cue cue) {}
        private final Map<Key, Long> deadlines = new HashMap<>();
        private long sweepAt;

        static int personalCooldown(Cue cue) {
            if (cue == null || !cue.wedge() || cue.death()) return 36;
            if (cue == Cue.PEEK) return 400;
            if (cue == Cue.WEDGE_GRENADE_EVADE) return 160;
            return 300;
        }

        static int anyPersonalCooldown(Cue cue) {
            return cue != null && cue.wedge() ? 240 : 8;
        }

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
            if (active(personal, now) || (!cue.death() && active(squad, now))
                    || !urgent && (active(anyPersonal, now) || active(anySquad, now))) return false;
            deadlines.put(personal, now + personalCooldown(cue));
            deadlines.put(squad, now + 12);
            deadlines.put(anyPersonal, Math.max(deadlines.getOrDefault(anyPersonal, Long.MIN_VALUE),
                    now + anyPersonalCooldown(cue)));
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
