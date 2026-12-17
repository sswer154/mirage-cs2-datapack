package com.sandrone.cs2fairplay;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

/** Lingering spore hazard zone left on impact in Hard/Hell challenge difficulties. */
final class ChallengeSporeZone {
    static final int MAX_ACTIVE = 16;
    static final int DAMAGE_INTERVAL_TICKS = 10;
    private static final DustParticleOptions SPORE_RING =
            new DustParticleOptions(new Vector3f(0.22f, 0.92f, 0.68f), 1.25f);

    private final ServerLevel level;
    private final Vec3 center;
    private final double radius;
    private final int expiresAt;
    private final float damagePerTick;
    private int nextDamageTick;

    ChallengeSporeZone(ServerLevel level, Vec3 center, double radius, int now, int durationTicks, float damagePerTick) {
        this.level = level;
        this.center = center;
        this.radius = radius;
        this.expiresAt = now + durationTicks;
        this.damagePerTick = damagePerTick;
        this.nextDamageTick = now;
    }

    static Vec3 snapToGround(ServerLevel level, Vec3 impact) {
        if (level == null) return impact;
        var base = BlockPos.containing(impact.x, impact.y, impact.z);
        for (int dy = 0; dy <= 2; dy++) {
            var below = base.below(dy + 1);
            if (!level.getBlockState(below).getCollisionShape(level, below).isEmpty()) {
                return new Vec3(impact.x, below.getY() + 1.0, impact.z);
            }
        }
        return impact;
    }

    boolean expired(int now) {
        return now >= expiresAt;
    }

    boolean contains(Vec3 point) {
        double dx = point.x - center.x;
        double dz = point.z - center.z;
        double dy = point.y - center.y;
        return dx * dx + dz * dz <= radius * radius && dy >= -1.2 && dy <= 2.2;
    }

    boolean dueDamage(int now) {
        if (now < nextDamageTick) return false;
        nextDamageTick = now + DAMAGE_INTERVAL_TICKS;
        return true;
    }

    void tick(int now, List<ServerPlayer> alive) {
        if (level != null && now % 4 == 0) {
            int points = 14;
            for (int i = 0; i < points; i++) {
                double angle = (Math.PI * 2 * i) / points + (now * 0.03);
                double px = center.x + Math.cos(angle) * radius;
                double pz = center.z + Math.sin(angle) * radius;
                level.sendParticles(SPORE_RING, px, center.y + 0.15, pz, 1, 0.05, 0.05, 0.05, 0);
            }
            level.sendParticles(ParticleTypes.GLOW, center.x, center.y + 0.4, center.z,
                    4, radius * 0.45, 0.25, radius * 0.45, 0.01);
        }
        if (damagePerTick <= 0f || !dueDamage(now)) return;
        for (var player : alive) {
            if (level != null && player.level() != level) continue;
            if (!contains(player.position())) continue;
            if (level != null) {
                player.hurt(level.damageSources().magic(), damagePerTick);
                level.playSound(null, player.blockPosition(), SoundEvents.BUBBLE_COLUMN_BUBBLE_POP,
                        SoundSource.HOSTILE, 0.35f, 0.85f);
            }
        }
    }

    Vec3 center() { return center; }
    double radius() { return radius; }
    int expiresAt() { return expiresAt; }
    float damagePerTick() { return damagePerTick; }
}
