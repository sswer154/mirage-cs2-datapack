package com.sandrone.cs2ai;

import com.sandrone.cs2grenade.GrenadeManager;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

final class BotBrain {
    private enum State { IDLE, PATROL, INVESTIGATE, AIM, ENGAGE, SEARCH, COVER }

    private final TrainingBot bot;
    private final ServerLevel level;
    private final BotProfile profile;
    private final Vec3 anchor;
    private final List<Vec3> patrol = new ArrayList<>();
    private final List<Vec3> cover = new ArrayList<>();
    private State state = State.IDLE;
    private ServerPlayer candidate;
    private Vec3 lastSeen;
    private Vec3 soundPoint;
    private Vec3 destination;
    private double soundConfidence;
    private int confirmAt;
    private int expiresMemory;
    private int expiresSound;
    private int nextSense;
    private int nextPath;
    private int nextShot;
    private int recoveryEnds;
    private int patrolIndex;

    BotBrain(TrainingBot bot, BotProfile profile) {
        this.bot = bot;
        level = (ServerLevel) bot.level();
        this.profile = profile;
        anchor = bot.position();
    }

    boolean addPoint(Vec3 point, boolean isCover) {
        List<Vec3> points = isCover ? cover : patrol;
        BlockPos floor = BlockPos.containing(point).below();
        if (points.size() >= 12 || points.contains(point) || !inArea(point) || !level.hasChunkAt(floor)
                || !level.getBlockState(floor).isFaceSturdy(level, floor, Direction.UP)
                || !level.noCollision(bot, bot.getBoundingBox().move(point.subtract(bot.position())))) return false;
        points.add(point);
        return true;
    }

    private boolean inArea(Vec3 point) {
        return point.distanceToSqr(anchor) <= 48 * 48;
    }

    void hear(Vec3 origin, double range, int now) {
        double distance = bot.distanceToSqr(origin);
        if (!inArea(origin) || distance >= range * range) return;
        double effectiveRange = blocksClear(bot.getEyePosition(), origin) ? range : range * 0.65;
        if (Math.abs(origin.y - bot.getY()) > 3) effectiveRange *= 0.75;
        if (distance >= effectiveRange * effectiveRange) return;
        double confidence = 1 - Math.sqrt(distance) / effectiveRange;
        if (now < expiresSound && confidence < soundConfidence) return;
        double error = 0.8 + Math.sqrt(distance) * 0.10;
        double angle = bot.getRandom().nextDouble() * Math.TAU;
        soundPoint = origin.add(Math.cos(angle) * error, -0.8, Math.sin(angle) * error);
        expiresSound = now + 65;
        soundConfidence = confidence;
    }

    void hit(int now) {
        recoveryEnds = now + profile.recoveryTicks;
        nextSense = now;
    }

    void tick(int now) {
        bot.updateMagazine(now);
        if (candidate == null && now >= nextSense) sense(now);
        if (candidate != null) {
            Vec3 point = Cs2Ai.validTarget(candidate, level) && inArea(candidate.position())
                    ? visiblePoint(candidate) : null;
            if (point != null) {
                if (now < confirmAt) {
                    state = State.AIM;
                    stop();
                    turnToward(point);
                } else {
                    lastSeen = candidate.position();
                    expiresMemory = now + 100;
                    soundPoint = null;
                    engage(point, now);
                }
                return;
            }
            candidate = null;
        }

        if (lastSeen != null && now < expiresMemory) {
            state = State.SEARCH;
            moveAndWatch(lastSeen, now);
        } else if (soundPoint != null && now < expiresSound) {
            state = State.INVESTIGATE;
            moveAndWatch(soundPoint, now);
        } else if (!patrol.isEmpty()) {
            state = State.PATROL;
            if (bot.distanceToSqr(patrol.get(patrolIndex)) < 1.8) {
                patrolIndex = (patrolIndex + 1) % patrol.size();
            }
            moveAndWatch(patrol.get(patrolIndex), now);
        } else {
            state = State.IDLE;
            moveAndWatch(anchor, now);
        }
    }

    private void sense(int now) {
        nextSense = now + 8 + bot.getId() % 3;
        if (bot.hasEffect(MobEffects.BLINDNESS)) return;
        double limit = profile.sightRange * profile.sightRange;
        var nearby = level.players().stream()
                .filter(player -> bot.distanceToSqr(player) < limit && inArea(player.position())
                        && Cs2Ai.validTarget(player, level) && insideCone(player))
                .sorted(Comparator.comparingDouble(bot::distanceToSqr))
                .limit(4).toList();
        for (ServerPlayer player : nearby) {
            if (visiblePoint(player) == null) continue;
            double distance = bot.distanceToSqr(player);
            int extra = distance < 16 * 16 ? 0 : distance < 28 * 28 ? 3 : 6;
            candidate = player;
            confirmAt = now + profile.reactionTicks + extra;
            return;
        }
    }

    private void engage(Vec3 point, int now) {
        if (now < recoveryEnds) {
            state = State.COVER;
            Vec3 chosen = anchor;
            double closest = Double.POSITIVE_INFINITY;
            for (Vec3 marker : cover) {
                double distance = bot.distanceToSqr(marker);
                if (distance >= closest || blocksClear(point, marker.add(0, 1.3, 0))) continue;
                closest = distance;
                chosen = marker;
            }
            moveAndWatch(chosen, now);
            return;
        }
        state = State.ENGAGE;
        boolean moving = bot.getDeltaMovement().horizontalDistanceSqr() > 0.012;
        stop();
        if (!turnToward(point) || now < nextShot) return;
        nextShot = now + profile.shotInterval;
        float error = profile.aimError * (moving ? 1.6f : 1.0f);
        bot.shootAt(bot.getXRot() + scatter(error), bot.getYRot() + scatter(error), now);
    }

    private float scatter(float range) {
        return (bot.getRandom().nextFloat() + bot.getRandom().nextFloat() - 1) * range;
    }

    private boolean insideCone(ServerPlayer player) {
        Vec3 direction = player.getEyePosition().subtract(bot.getEyePosition()).normalize();
        return bot.getLookAngle().dot(direction) >= 0.5;
    }

    private Vec3 visiblePoint(ServerPlayer player) {
        if (bot.hasEffect(MobEffects.BLINDNESS)) return null;
        Vec3 origin = bot.getEyePosition();
        Vec3 chest = player.position().add(0, player.getBbHeight() * 0.62, 0);
        if (canSee(origin, chest)) return chest;
        Vec3 head = player.getEyePosition();
        return canSee(origin, head) ? head : null;
    }

    private boolean canSee(Vec3 origin, Vec3 target) {
        return blocksClear(origin, target) && !GrenadeManager.isRayOccludedBySmoke(level, origin, target);
    }

    private boolean blocksClear(Vec3 origin, Vec3 target) {
        int minX = Mth.floor(Math.min(origin.x, target.x)) >> 4;
        int minZ = Mth.floor(Math.min(origin.z, target.z)) >> 4;
        int maxX = Mth.floor(Math.max(origin.x, target.x)) >> 4;
        int maxZ = Mth.floor(Math.max(origin.z, target.z)) >> 4;
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                if (!level.getChunkSource().hasChunk(x, z)) return false;
            }
        }
        var hit = level.clip(new ClipContext(origin, target, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, bot));
        return hit.getType() == HitResult.Type.MISS;
    }

    private void moveAndWatch(Vec3 requested, int now) {
        Vec3 point = inArea(requested) ? requested : anchor;
        if (bot.distanceToSqr(point) < 1.35) {
            stop();
            if (state == State.SEARCH || state == State.INVESTIGATE) {
                bot.setYRot(bot.getYRot() + 4);
                bot.setYHeadRot(bot.getYRot());
            }
            return;
        }
        if (now >= nextPath && level.hasChunkAt(BlockPos.containing(point))
                && (destination == null || destination.distanceToSqr(point) > 1 || bot.getNavigation().isDone())) {
            bot.getNavigation().moveTo(point.x, point.y, point.z, 0.95);
            destination = point;
            nextPath = now + 14;
        }
        turnToward(point.add(0, 1.1, 0));
    }

    private void stop() {
        if (destination == null) return;
        bot.getNavigation().stop();
        destination = null;
    }

    private boolean turnToward(Vec3 target) {
        Vec3 delta = target.subtract(bot.getEyePosition());
        float yaw = (float) (Mth.atan2(delta.z, delta.x) * Mth.RAD_TO_DEG) - 90;
        float pitch = (float) (-Mth.atan2(delta.y, delta.horizontalDistance()) * Mth.RAD_TO_DEG);
        float yawChange = Mth.wrapDegrees(yaw - bot.getYRot());
        float pitchChange = pitch - bot.getXRot();
        bot.setYRot(bot.getYRot() + Mth.clamp(yawChange, -profile.turnPerTick, profile.turnPerTick));
        bot.setYHeadRot(bot.getYRot());
        bot.setXRot(bot.getXRot() + Mth.clamp(pitchChange, -profile.turnPerTick, profile.turnPerTick));
        return Math.abs(yawChange) <= profile.turnPerTick && Math.abs(pitchChange) <= profile.turnPerTick;
    }

    String status() {
        return state + " · " + bot.weaponStatus() + " · 巡逻点 " + patrol.size() + " · 掩体点 " + cover.size();
    }
}
