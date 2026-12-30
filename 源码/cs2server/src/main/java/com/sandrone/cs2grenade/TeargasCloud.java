package com.sandrone.cs2grenade;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.core.Holder;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.neoforge.event.entity.living.MobEffectEvent;

/** Chemical effects only. SmokeZone is the single source of occupancy, cuts and lifetime. */
final class TeargasCloud {
    private TeargasCloud() {}

    private static final Map<ServerPlayer, Exposure> EXPOSED = new HashMap<>();

    // Vanilla merges equal effects into the same instance. A flash that lands inside gas
    // must retain its own expiry even if the gas pulse would hide it.
    static void added(MobEffectEvent.Added event) {
        if (EXPOSED.isEmpty() || !(event.getEntity() instanceof ServerPlayer player)) return;
        Exposure exposure = EXPOSED.get(player);
        if (exposure == null || event.getOldEffectInstance() == null) return;
        var previous = event.getOldEffectInstance();
        if (previous == exposure.blindness.owned) exposure.blindness.external(event.getEffectInstance(), player.tickCount);
        if (previous == exposure.slow.owned) exposure.slow.external(event.getEffectInstance(), player.tickCount);
    }

    static void forget(ServerPlayer player) {
        var previous = EXPOSED.remove(player);
        if (previous != null) previous.removeEffects(player);
    }

    static void clear(ServerLevel level) {
        clear(level, null);
    }

    static void clear(ServerLevel level, Boolean terminal) {
        EXPOSED.entrySet().removeIf(entry -> {
            if (terminal != null && entry.getKey().getTags().contains("cs2_terminal") != terminal) return false;
            if (entry.getValue().level != level) return false;
            entry.getValue().removeEffects(entry.getKey());
            return true;
        });
    }

    static boolean affects(LivingEntity entity, List<SmokeZone> zones) {
        if (zones.isEmpty() || !entity.isAlive() || entity.isSpectator()
                || !RaidGrenadeRules.susceptible(entity.getTags())) return false;
        for (var zone : zones) {
            if (zone.teargas && zone.level == entity.level()
                    && zone.covers(entity.getBoundingBox().getCenter(), zone.level.getServer().getTickCount()))
                return true;
        }
        return false;
    }

    static void tick(MinecraftServer server, List<SmokeZone> zones) {
        if (server == null || zones.isEmpty() && EXPOSED.isEmpty()) return;
        // A damage callback can end the raid and clear its volumes. Never damage players
        // while iterating the volume list. Overlapping clouds share one clock per player.
        if (hasGas(zones)) applyPlayers(server, zones);
        EXPOSED.entrySet().removeIf(entry -> {
            var p = entry.getKey();
            var exposure = entry.getValue();
            if (exposure.level == p.level() && exposure.lastTick == server.getTickCount()) return false;
            exposure.removeEffects(p);
            // A momentary bullet hole must not reset the once-per-second damage cap.
            return exposure.level != p.level() || server.getTickCount() >= exposure.nextHit;
        });
    }

    private static boolean hasGas(List<SmokeZone> zones) {
        for (var zone : zones) if (zone.teargas) return true;
        return false;
    }

    private static void applyPlayers(MinecraftServer server, List<SmokeZone> zones) {
        for (var level : server.getAllLevels()) {
            for (var player : level.players()) {
                if (!affects(player, zones)) continue;
                var exposure = EXPOSED.get(player);
                if (exposure == null || exposure.level != level) {
                    if (exposure != null) exposure.removeEffects(player);
                    exposure = new Exposure(level);
                    EXPOSED.put(player, exposure);
                }
                exposure.apply(player);
            }
        }
    }

    private static final class Exposure {
        final ServerLevel level;
        int lastTick = -1;
        int nextHit;
        final Dose blindness = new Dose(MobEffects.BLINDNESS);
        final Dose slow = new Dose(MobEffects.MOVEMENT_SLOWDOWN);

        Exposure(ServerLevel level) { this.level = level; }

        void apply(ServerPlayer player) {
            int tick = level.getServer().getTickCount();
            if (lastTick == tick) return;
            lastTick = tick;
            blindness.apply(player);
            slow.apply(player);
            if (tick >= nextHit) {
                nextHit = tick + 20;
                // Do not grant a window of invulnerability to subsequent regular attacks.
                int cooldown = player.invulnerableTime;
                float lastHurt = player.lastHurt;
                try {
                    player.hurt(level.damageSources().magic(), .5f);
                } finally {
                    player.invulnerableTime = cooldown;
                    player.lastHurt = lastHurt;
                }
            }
        }

        void removeEffects(ServerPlayer player) {
            blindness.clear(player);
            slow.clear(player);
        }
    }

    private static final class Dose {
        private static final int DURATION = 40;
        private final Holder<MobEffect> type;
        private MobEffectInstance owned, applying;
        // Allocated only for an actual overlap. Keep the longest independent expiry
        // per amplifier, in ascending order for vanilla's stronger/shorter stack.
        private TreeMap<Integer, Pending> deferred;
        private record Pending(MobEffectInstance effect, int start) {
            int left(int now) {
                return effect.isInfiniteDuration() ? MobEffectInstance.INFINITE_DURATION
                        : effect.getDuration() - (now - start);
            }
        }

        Dose(Holder<MobEffect> type) { this.type = type; }

        void apply(ServerPlayer player) {
            var current = player.getEffect(type);
            if (current != owned) {
                owned = null;
                deferred = null;
                if (current != null) return;
            } else if (current != null && current.getAmplifier() != 0) {
                // Hand the stack back to vanilla before its stronger effect can
                // resurrect a hidden gas pulse after the player put on a mask.
                clear(player);
                return;
            }
            // Check both effects independently. If a shorter external effect just ended,
            // gas takes over on this tick, without waiting for the next ten-tick refresh.
            if (current != null && !current.endsWithin(DURATION - 10)) return;
            applying = new MobEffectInstance(type, DURATION, 0, false, false, true);
            try {
                if (player.addEffect(applying) && current == null) owned = applying;
            } finally {
                applying = null;
            }
        }

        void external(MobEffectInstance other, int now) {
            if (other == applying || other == null) return;
            if (owned.getAmplifier() == 0 && (other.isInfiniteDuration() || other.getDuration() >= owned.getDuration())) {
                owned = null;
                deferred = null;
                return;
            }
            if (deferred == null) deferred = new TreeMap<>();
            var prior = deferred.get(other.getAmplifier());
            if (prior == null || other.isInfiniteDuration()
                    || (!prior.effect.isInfiniteDuration() && other.getDuration() > prior.left(now))) {
                deferred.put(other.getAmplifier(), new Pending(new MobEffectInstance(other), now));
            }
        }

        private MobEffectInstance remaining(int now) {
            MobEffectInstance stack = null;
            if (deferred == null) return null;
            for (var entry : deferred.values()) {
                var effect = entry.effect;
                int left = entry.left(now);
                if (!effect.isInfiniteDuration() && left <= 0) continue;
                if (effect.isInfiniteDuration() || stack != null && stack.endsWithin(left)) stack = null;
                stack = new MobEffectInstance(type, left, effect.getAmplifier(), effect.isAmbient(),
                        effect.isVisible(), effect.showIcon(), stack);
                stack.getCures().clear();
                stack.getCures().addAll(effect.getCures());
            }
            return stack;
        }

        void clear(ServerPlayer player) {
            var effect = owned;
            owned = null;
            var restore = remaining(player.tickCount);
            deferred = null;
            if (effect == null || player.getEffect(type) != effect) return;
            if (restore != null && player.isAlive()) {
                // A normal addEffect would merge the unwanted hidden pulse back in.
                player.forceAddEffect(restore, null);
            } else if (effect.getAmplifier() == 0 && effect.endsWithin(DURATION)) {
                player.removeEffect(type);
            }
        }
    }
}
