package com.sandrone.cs2fairplay;

import java.util.Comparator;
import java.util.List;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Ranged caster in challenge sessions. Stops via movement modifier rather than setNoAi so physics stay active. */
final class ChallengeSpore {
    private static final ResourceLocation HOLD_MODIFIER = ResourceLocation.fromNamespaceAndPath("cs2", "challenge_spore_hold");
    private static final int RANGE = 18;
    private static final int WINDUP = 20;
    private static final int INTERVAL = 80;
    private static final int INTERRUPT_COOLDOWN = 15;
    private static final double STEP = 0.5;
    final Zombie mob;
    final float damage;
    private int readyAt;
    private int releaseAt;
    private ServerPlayer target;
    private Vec3 mark;
    private Vec3 position;
    private Vec3 velocity;
    private int remaining;
    private boolean holding;
    private Vec3 lastImpact;

    ChallengeSpore(Zombie mob, float damage) {
        this.mob = mob;
        this.damage = damage;
        mob.setGlowingTag(true);
        mob.setCustomNameVisible(true);
    }

    boolean casting() { return target != null; }

    boolean holding() { return holding; }

    Vec3 pollImpact() {
        Vec3 impact = lastImpact;
        lastImpact = null;
        return impact;
    }

    private void setHolding(boolean hold) {
        if (holding == hold) return;
        holding = hold;
        var speed = mob.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed == null) return;
        if (hold) {
            speed.addOrUpdateTransientModifier(new AttributeModifier(
                    HOLD_MODIFIER, -1.0, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
            mob.getNavigation().stop();
        } else {
            speed.removeModifier(HOLD_MODIFIER);
        }
    }

    // The World pauses the caster, but a projectile that already left it still resolves normally.
    void stopCastingClock(List<ServerPlayer> alive) {
        if (target != null) releaseAt++;
        if (readyAt > 0) readyAt++;
        if (position != null) advance((ServerLevel) mob.level(), alive);
    }

    void tick(int now, List<ServerPlayer> alive, boolean frozen) {
        if (frozen) {
            target = null;
            position = null;
            setHolding(false);
            if (!mob.isNoAi()) mob.setNoAi(true);
            return;
        }
        if (mob.isNoAi()) mob.setNoAi(false);
        var level = (ServerLevel) mob.level();
        if (position != null) advance(level, alive);
        if (target != null && (!alive.contains(target) || !visible(target))) {
            target = null;
            if (now < releaseAt) readyAt = Math.max(readyAt, now + INTERRUPT_COOLDOWN);
        }
        var player = target != null ? target : alive.stream().filter(this::visible)
                .min(Comparator.comparingDouble(mob::distanceToSqr)).orElse(null);
        // Pause walking via speed modifier while keeping gravity, knockback, and physics active.
        setHolding(player != null);
        if (player == null) return;
        mob.getNavigation().stop();
        mob.lookAt(player, 45, 45);
        if (now < readyAt) return;
        if (target == null) {
            target = player;
            mark = player.getBoundingBox().getCenter();
            releaseAt = now + WINDUP;
        }
        var eye = mob.getEyePosition();
        if (now < releaseAt) {
            if (now % 4 == 0) {
                level.sendParticles(ParticleTypes.GLOW, eye.x, eye.y, eye.z, 10, 0.25, 0.25, 0.25, 0.02);
                level.sendParticles(ParticleTypes.END_ROD, mark.x, mark.y, mark.z, 5, 0.3, 0.3, 0.3, 0.01);
            }
            return;
        }
        position = eye;
        Vec3 diff = mark.subtract(eye);
        velocity = (diff.lengthSqr() < 1e-6 ? mob.getLookAngle() : diff.normalize()).scale(STEP);
        remaining = (int) (RANGE / STEP);
        target = null;
        readyAt = now + INTERVAL - WINDUP;
    }

    private boolean visible(ServerPlayer player) {
        return player.level() == mob.level() && mob.distanceToSqr(player) <= RANGE * RANGE
                && mob.hasLineOfSight(player);
    }

    private void advance(ServerLevel level, List<ServerPlayer> alive) {
        var hit = level.clip(new ClipContext(position, position.add(velocity),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, mob));
        var end = hit.getLocation();
        level.sendParticles(ParticleTypes.END_ROD, end.x, end.y, end.z, 3, 0.06, 0.06, 0.06, 0);
        ServerPlayer first = null;
        double closest = Double.POSITIVE_INFINITY;
        for (var player : alive) {
            if (player.level() != level) continue;
            var box = player.getBoundingBox();
            var point = box.contains(position) ? position : box.clip(position, end).orElse(null);
            if (point != null && point.distanceToSqr(position) < closest) {
                first = player;
                closest = point.distanceToSqr(position);
            }
        }
        if (first != null) {
            first.hurt(level.damageSources().mobProjectile(mob, mob), damage);
            lastImpact = first.position();
        } else if (hit.getType() != HitResult.Type.MISS) {
            lastImpact = end;
        }
        position = first == null && hit.getType() == HitResult.Type.MISS && --remaining > 0 ? end : null;
    }
}
