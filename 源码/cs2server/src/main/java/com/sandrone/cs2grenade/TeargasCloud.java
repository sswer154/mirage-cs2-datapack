package com.sandrone.cs2grenade;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.Holder;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;

/** Chemical effects only. SmokeZone is the single source of occupancy, cuts and lifetime. */
final class TeargasCloud {
    private TeargasCloud() {}

    private static final Map<ServerPlayer, Exposure> EXPOSED = new HashMap<>();

    static void clear(ServerLevel level) {
        EXPOSED.entrySet().removeIf(entry -> {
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
        int nextRefresh;
        MobEffectInstance blindness;
        MobEffectInstance slow;

        Exposure(ServerLevel level) { this.level = level; }

        void apply(ServerPlayer player) {
            int tick = level.getServer().getTickCount();
            if (lastTick == tick) return;
            lastTick = tick;
            if (tick >= nextRefresh) {
                blindness = refresh(player, MobEffects.BLINDNESS, blindness);
                slow = refresh(player, MobEffects.MOVEMENT_SLOWDOWN, slow);
                nextRefresh = tick + 10;
            }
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

        private MobEffectInstance refresh(ServerPlayer player, Holder<MobEffect> type, MobEffectInstance owned) {
            var current = player.getEffect(type);
            if (current != null && (current != owned || current.getAmplifier() != 0 || !current.endsWithin(40))) {
                return null;
            }
            var effect = new MobEffectInstance(type, 40, 0, false, false, true);
            player.addEffect(effect);
            return current == null ? effect : current;
        }

        void removeEffects(ServerPlayer player) {
            remove(player, blindness);
            remove(player, slow);
            blindness = slow = null;
            nextRefresh = 0;
        }

        private void remove(ServerPlayer player, MobEffectInstance effect) {
            if (effect != null && player.getEffect(effect.getEffect()) == effect
                    && effect.getAmplifier() == 0 && effect.endsWithin(40)) player.removeEffect(effect.getEffect());
        }
    }
}
