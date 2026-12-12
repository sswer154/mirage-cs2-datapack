package com.sandrone.cs2fairplay;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

final class ClientHitTrace {
    private static final int HISTORY_CAPACITY = 24;
    private static final int MAX_SHOT_ANCHORS = 20;
    private static final int MAX_SHOT_AGE_TICKS = 20;

    private record PoseSample(long clientTick, Vec3 prevPos, Vec3 pos, AABB box, float eyeHeight) {
        Vec3 feetAt(float partial) {
            return prevPos.lerp(pos, partial);
        }

        AABB boxAt(float partial) {
            Vec3 feet = feetAt(partial);
            return box.move(feet.subtract(pos));
        }
    }

    private record ShotAnchor(long fireTick, float partialTick, Vec3 eyePos, Vec3 lookDir) {}

    private static volatile boolean enabled = true;
    private static ClientLevel lastLevel;
    private static int pruneCounter;
    private static final Map<Integer, ArrayDeque<PoseSample>> TARGET_HISTORY = new HashMap<>();
    private static final ArrayDeque<ShotAnchor> RECENT_SHOTS = new ArrayDeque<>();

    private ClientHitTrace() {}

    static void setEnabled(boolean value) {
        enabled = value;
        if (!value) {
            RECENT_SHOTS.clear();
        }
    }

    static void clear() {
        enabled = true;
        lastLevel = null;
        pruneCounter = 0;
        TARGET_HISTORY.clear();
        RECENT_SHOTS.clear();
    }

    static void tickClient() {
        var mc = Minecraft.getInstance();
        var level = mc.level;
        var self = mc.player;
        if (level == null || self == null) {
            if (lastLevel != null) {
                TARGET_HISTORY.clear();
                RECENT_SHOTS.clear();
                lastLevel = null;
            }
            return;
        }
        if (level != lastLevel) {
            TARGET_HISTORY.clear();
            RECENT_SHOTS.clear();
            lastLevel = level;
        }
        long now = level.getGameTime();
        while (!RECENT_SHOTS.isEmpty() && now - RECENT_SHOTS.peekFirst().fireTick() > MAX_SHOT_AGE_TICKS) {
            RECENT_SHOTS.removeFirst();
        }
        if (!enabled) return;
        for (Entity entity : level.entitiesForRendering()) {
            if (!isTrackableTarget(entity, self)) continue;
            var ring = TARGET_HISTORY.computeIfAbsent(entity.getId(), ignored -> new ArrayDeque<>(HISTORY_CAPACITY));
            Vec3 prev = new Vec3(entity.xOld, entity.yOld, entity.zOld);
            Vec3 pos = entity.position();
            PoseSample sample = new PoseSample(now, prev, pos, entity.getBoundingBox(), entity.getEyeHeight());
            if (!ring.isEmpty() && ring.peekLast().clientTick() == now) {
                ring.removeLast();
            }
            ring.addLast(sample);
            while (ring.size() > HISTORY_CAPACITY) ring.removeFirst();
        }
        if (++pruneCounter >= 40) {
            pruneCounter = 0;
            TARGET_HISTORY.entrySet().removeIf(entry -> {
                Entity e = level.getEntity(entry.getKey());
                return e == null || e.isRemoved() || !e.isAlive();
            });
        }
    }

    static void recordLocalShot(LivingEntity shooter) {
        if (!enabled) return;
        var mc = Minecraft.getInstance();
        if (mc.player == null || shooter != mc.player || mc.level == null) return;
        long fireTick = mc.level.getGameTime();
        float partial = Mth.clamp(mc.getTimer().getGameTimeDeltaPartialTick(false), 0f, 1f);
        Vec3 eyePos = shooter.getEyePosition(partial);
        Vec3 lookDir = shooter.getViewVector(partial).normalize();
        RECENT_SHOTS.addLast(new ShotAnchor(fireTick, partial, eyePos, lookDir));
        while (RECENT_SHOTS.size() > MAX_SHOT_ANCHORS) RECENT_SHOTS.removeFirst();
    }

    private static boolean isTrackableTarget(Entity entity, Entity self) {
        return entity != null && entity != self && entity.isAlive() && entity.isPickable() && !entity.isSpectator()
                && (entity instanceof Player || entity.getType() == EntityType.VINDICATOR
                || LagCompensation.isPracticeTarget(entity));
    }

    static boolean report(Projectile shot, HitClaim.Flight flight) {
        if (!enabled) return false;
        var mc = Minecraft.getInstance();
        if (mc.player == null || shot.getOwner() != mc.player || mc.getConnection() == null
                || !NetworkRegistry.hasChannel(mc.getConnection(), HitClaim.TYPE.id())) return false;
        var claim = trace(shot, flight, mc);
        if (claim == null) return false;
        PacketDistributor.sendToServer(claim);
        return true;
    }

    private static void bindFireAnchor(Projectile shot, HitClaim.Flight flight, Minecraft mc) {
        long now = shot.level().getGameTime();
        int rttTicks = 0;
        var conn = mc.getConnection();
        if (conn != null && mc.player != null) {
            var info = conn.getPlayerInfo(mc.player.getUUID());
            if (info != null && info.getLatency() > 0) {
                rttTicks = Mth.clamp((int) Math.round(info.getLatency() / 50.0), 0, 10);
            }
        }
        Vec3 vel = shot.getDeltaMovement();
        Vec3 dir = vel.lengthSqr() > 1e-8 ? vel.normalize() : mc.player.getLookAngle().normalize();
        Vec3 bulletPos = shot.position();

        ShotAnchor best = null;
        double bestScore = Double.POSITIVE_INFINITY;
        for (ShotAnchor anchor : RECENT_SHOTS) {
            long age = now - anchor.fireTick();
            if (age < 0 || age > 14) continue;
            double posErr = bulletPos.distanceTo(anchor.eyePos());
            double dirErr = (1.0 - Mth.clamp(dir.dot(anchor.lookDir()), -1.0, 1.0)) * 4.0;
            double timeErr = Math.abs(age - rttTicks) * 0.25;
            double score = posErr + dirErr + timeErr;
            if (score < bestScore) {
                bestScore = score;
                best = anchor;
            }
        }
        if (best != null) {
            flight.bindFireAnchor(best.fireTick(), best.partialTick());
        } else {
            flight.bindFireAnchor(now - rttTicks, 0.5f);
        }
    }

    private static PoseSample lookupPose(Entity entity, long evalTick, long nowTick) {
        if (evalTick >= nowTick) return null;
        var ring = TARGET_HISTORY.get(entity.getId());
        if (ring == null || ring.isEmpty()) return null;
        PoseSample closest = null;
        long bestDiff = Long.MAX_VALUE;
        for (PoseSample sample : ring) {
            long diff = Math.abs(sample.clientTick() - evalTick);
            if (diff < bestDiff) {
                bestDiff = diff;
                closest = sample;
            }
        }
        return bestDiff <= 2 ? closest : null;
    }

    static HitClaim trace(Projectile shot, HitClaim.Flight flight, Minecraft mc) {
        if (!flight.hasFireAnchor()) {
            bindFireAnchor(shot, flight, mc);
        }
        long nowTick = shot.level().getGameTime();
        long evalTick = Math.min(nowTick, flight.fireTick() + flight.clientSegments());
        float evalAlpha = flight.firePartial();
        flight.nextClientSegment();

        Vec3 start = shot.position(), end = start.add(shot.getDeltaMovement());
        if (start.distanceToSqr(end) > 256 * 256) return null;
        end = shot.level().clip(new ClipContext(start, end, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, shot)).getLocation();

        HitClaim nearest = null;
        // Inflate search AABB because the target's live client position may have moved since fireTick.
        for (Entity entity : shot.level().getEntities(shot, new AABB(start, end).inflate(4.0))) {
            if (!isTrackableTarget(entity, shot.getOwner())) continue;
            PoseSample sample = lookupPose(entity, evalTick, nowTick);
            Vec3 feet;
            AABB box;
            double eyeY;
            if (sample != null) {
                feet = sample.feetAt(evalAlpha);
                box = sample.boxAt(evalAlpha);
                eyeY = feet.y + sample.eyeHeight();
            } else {
                Vec3 prev = new Vec3(entity.xOld, entity.yOld, entity.zOld);
                Vec3 livePos = entity.position();
                feet = prev.lerp(livePos, evalAlpha);
                box = entity.getBoundingBox().move(feet.subtract(livePos));
                eyeY = feet.y + entity.getEyeHeight();
            }
            Vec3 hit = box.clip(start, end).orElse(null);
            if (hit == null) continue;
            nearest = new HitClaim(shot.getId(), entity.getId(), hit, feet, Math.abs(hit.y - eyeY) < 0.25);
            end = hit;
        }
        return nearest;
    }
}
