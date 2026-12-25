package com.sandrone.cs2grenade;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.Holder;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

/** Server-thread only. Geometry, particles and exposure use the same center and radius. */
record TeargasCloud(ServerLevel level, Vec3 center, double radius, int start, int duration) {
    private static final List<TeargasCloud> ACTIVE = new ArrayList<>();
    private static final Map<ServerPlayer, Exposure> EXPOSED = new HashMap<>();
    private static final DustParticleOptions HAZE = new DustParticleOptions(new Vector3f(.49f, .53f, .37f), 1.6f);

    static void release(ServerLevel level, Vec3 at, GrenadeType type) {
        var cloud = new TeargasCloud(level, at.add(0, .75, 0),
                Math.clamp(type.cloudRadius(), 1.0, 8.0), level.getServer().getTickCount(),
                Math.clamp(type.cloudSeconds(), 1, 60) * 20);
        ACTIVE.add(cloud);
        cloud.emit(0);
        cloud.affectPlayers();
    }

    static void clear(ServerLevel level) {
        ACTIVE.removeIf(cloud -> cloud.level == level);
        EXPOSED.entrySet().removeIf(entry -> {
            if (entry.getValue().level != level) return false;
            entry.getValue().removeEffects(entry.getKey());
            return true;
        });
    }

    static boolean active(ServerLevel level) {
        for (var cloud : ACTIVE) if (cloud.level == level) return true;
        return false;
    }

    static void volumes(ServerLevel level, List<GrenadeManager.SmokeVolume> result) {
        for (var cloud : ACTIVE) {
            if (cloud.level != level) continue;
            Vec3 c = cloud.center;
            result.add(new GrenadeManager.SmokeVolume(level.dimension(), c.x, c.y, c.z, cloud.radius,
                    cloud.start + cloud.duration - level.getServer().getTickCount()));
        }
    }

    static boolean obscures(ServerLevel level, Vec3 start, Vec3 end) {
        for (var cloud : ACTIVE) {
            if (cloud.level == level && RaidGrenadeRules.obscures(cloud.center, cloud.radius, start, end)) return true;
        }
        return false;
    }

    static boolean affects(LivingEntity entity) {
        if (ACTIVE.isEmpty() || !entity.isAlive() || entity.isSpectator()
                || !RaidGrenadeRules.susceptible(entity.getTags())) return false;
        for (var cloud : ACTIVE) if (cloud.contains(entity)) return true;
        return false;
    }

    private boolean contains(LivingEntity entity) {
        Vec3 at = entity.getBoundingBox().getCenter();
        return level == entity.level() && at.distanceToSqr(center) <= radius * radius
                && RaidGrenades.clear(level, center, at, entity);
    }

    static void tick() {
        if (ACTIVE.isEmpty() && EXPOSED.isEmpty()) return;
        ACTIVE.removeIf(cloud -> cloud.level.getServer().getTickCount() - cloud.start >= cloud.duration);
        for (var cloud : ACTIVE) {
            int age = cloud.level.getServer().getTickCount() - cloud.start;
            if (age % 4 == 0) cloud.emit(age);
            cloud.affectPlayers();
        }
        EXPOSED.entrySet().removeIf(entry -> {
            ServerPlayer player = entry.getKey();
            Exposure exposure = entry.getValue();
            if (exposure.lastTick == exposure.level.getServer().getTickCount() && player.level() == exposure.level)
                return false;
            exposure.removeEffects(player);
            return true;
        });
    }

    private void affectPlayers() {
        for (var player : level.getEntitiesOfClass(ServerPlayer.class, new AABB(center, center).inflate(radius))) {
            if (!player.isAlive() || player.isSpectator() || !RaidGrenadeRules.susceptible(player.getTags())
                    || !contains(player)) continue;
            EXPOSED.computeIfAbsent(player, p -> new Exposure(level)).apply(player);
        }
    }

    // Translucent chemical mist: marks the hazard volume without acting as an opaque smoke wall.
    private void emit(int age) {
        level.sendParticles(ParticleTypes.SMOKE, center.x, center.y, center.z, 8,
                radius * .35, radius * .25, radius * .35, .005);
        for (int i = 0; i < 18; i++) {
            boolean rim = i < 12;
            double y = 1 - 2 * ((rim ? i : i - 12) + .5) / (rim ? 12 : 6);
            double angle = i * 2.3999632297 + age * .14;
            double r = radius * (rim ? .88 : .48);
            double horizontal = Math.sqrt(1 - y * y) * r;
            var point = center.add(horizontal * Math.cos(angle), y * r, horizontal * Math.sin(angle));
            double spread = radius * (rim ? .12 : .18);
            level.sendParticles(HAZE, point.x, point.y, point.z, rim ? 3 : 4, spread, spread, spread, 0);
        }
    }

    // Overlapping clouds share a clock. Never remove pre-existing effects or stronger replacements.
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
        }

        private void remove(ServerPlayer player, MobEffectInstance effect) {
            if (effect != null && player.getEffect(effect.getEffect()) == effect
                    && effect.getAmplifier() == 0 && effect.endsWithin(40)) player.removeEffect(effect.getEffect());
        }
    }
}
