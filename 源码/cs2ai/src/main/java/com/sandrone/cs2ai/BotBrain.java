package com.sandrone.cs2ai;

import com.sandrone.cs2grenade.GrenadeManager;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.util.Mth;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

final class BotBrain {
    private enum State { IDLE, PATROL, INVESTIGATE, AIM, ENGAGE, SEARCH, COVER }

    private final TrainingBot bot;
    private final ServerLevel level;
    private final BotProfile profile;
    private final BotConfig.Tuning tuning;
    private final Vec3 anchor;
    private final List<Vec3> patrol = new ArrayList<>();
    private final List<Vec3> cover = new ArrayList<>();
    private State state = State.IDLE;
    private LivingEntity candidate;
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
    private boolean grenadeUsed;
    private double awareness;
    private int pressureUntil;
    private int shotsInBurst;
    private Vec3 pathProgress;
    private Vec3 retreat;
    private int progressAt;
    private int hitPenaltyUntil;
    private float hitOffset;
    private int panicUntil;
    private Vec3 wander;
    private int nextWander;

    BotBrain(TrainingBot bot, BotProfile profile) {
        this.bot = bot;
        level = (ServerLevel) bot.level();
        this.profile = profile;
        tuning = BotConfig.tuning(profile);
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
        recoveryEnds = now + tuning.recovery().get();
        retreat = null;
        pressureUntil = now + tuning.recovery().get() + 30;
        // 塔科夫 BotGlobalAimingSettings: 受击后 0.77 秒内不能精确瞄准，
        // 偏移角 4 到 18 度，恐慌持续 6 秒
        hitPenaltyUntil = now + 15;
        hitOffset = 4.0f + bot.getRandom().nextFloat() * 14.0f;
        panicUntil = now + 120;
        shotsInBurst = 0;
        nextSense = now;
    }

    void flash(Vec3 origin, double range, double holdSeconds) {
        Vec3 eye = bot.getEyePosition();
        double distance = eye.distanceTo(origin);
        if (distance >= range || !canSee(eye, origin)) return;
        double angle = Math.max(0, bot.getLookAngle().dot(origin.subtract(eye).normalize()));
        double power = (1 - distance / range) * Math.max(0.03, angle * angle);
        bot.addEffect(new MobEffectInstance(MobEffects.BLINDNESS,
                Math.max(4, (int) Math.round(holdSeconds * 20 * power)), 0));
        candidate = null;
        awareness = 0;
    }

    void tick(int now) {
        bot.updateMagazine(now);
        if (candidate == null && now >= nextSense) sense(now);
        if (candidate != null) {
            Vec3 point = Cs2Ai.validTarget(bot, candidate, level) && inArea(candidate.position())
                    ? visiblePoint(candidate) : null;
            if (point != null) {
                if (now >= nextSense) {
                    awareness = Math.min(1, awareness + visibility(candidate));
                    nextSense = now + 5;
                }
                if (now < confirmAt || awareness < 0.7) {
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
            awareness = 0;
            shotsInBurst = 0;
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
            if (wander == null || now >= nextWander) {
                double angle = bot.getRandom().nextDouble() * Math.TAU;
                double radius = 3 + bot.getRandom().nextDouble() * 5;
                wander = anchor.add(Math.cos(angle) * radius, 0, Math.sin(angle) * radius);
                nextWander = now + 120 + bot.getRandom().nextInt(100);
            }
            moveAndWatch(wander, now);
        }
    }

    private void sense(int now) {
        nextSense = now + 8 + bot.getId() % 3;
        if (bot.hasEffect(MobEffects.BLINDNESS)) return;
        double limit = tuning.sightRange().get() * tuning.sightRange().get();
        var nearby = java.util.stream.Stream.concat(level.players().stream(),
                        level.getEntitiesOfClass(TrainingBot.class, bot.getBoundingBox().inflate(tuning.sightRange().get())).stream())
                .filter(player -> bot.distanceToSqr(player) < limit && inArea(player.position())
                        && Cs2Ai.validTarget(bot, player, level) && insideCone(player))
                .sorted(Comparator.comparingDouble(bot::distanceToSqr))
                .limit(4).toList();
        for (LivingEntity player : nearby) {
            if (visiblePoint(player) == null) continue;
            double distance = bot.distanceToSqr(player);
            int extra = distance < 16 * 16 ? 0 : distance < 28 * 28 ? 3 : 6;
            candidate = player;
            awareness = visibility(player);
            nextSense = now + 5;
            confirmAt = now + tuning.reactionTicks().get() + extra;
            if (distance < 9) pressureUntil = now + 18;
            return;
        }
    }

    private void engage(Vec3 point, int now) {
        if (now < recoveryEnds) {
            state = State.COVER;
            if (retreat == null) retreat = selectCover(point);
            if (retreat != null) moveAndWatch(retreat, now);
            else stop();
            return;
        }
        retreat = null;
        state = State.ENGAGE;
        boolean moving = bot.getDeltaMovement().horizontalDistanceSqr() > 0.012;
        stop();
        if (now < hitPenaltyUntil) {
            turnToward(point);
            return;
        }
        if (!turnToward(point) || now < nextShot || !blocksClear(bot.getEyePosition(), point)) return;
        double distance = bot.distanceTo(candidate);
        if (!grenadeUsed && tuning.grenades().get() > 0 && distance >= 9 && distance <= 15 && awareness >= .85) {
            var he = net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("cs2", "he");
            if (GrenadeManager.throwBotGrenade(bot, he)) {
                grenadeUsed = true;
                nextShot = now + tuning.recovery().get();
                Cs2Ai.audit(level, bot.getId(), "grenade");
                return;
            }
        }
        float error = tuning.error().get().floatValue() * (moving ? 1.6f : 1.0f) * (bot.onGround() ? 1.0f : 1.55f)
                * (candidate.onGround() ? 1.0f : 1.25f)
                * (candidate.getDeltaMovement().horizontalDistanceSqr() > .025 ? 1.22f : 1.0f)
                * (now < pressureUntil ? 1.65f : 1.0f)
                * (now < panicUntil ? 1.35f : 1.0f)
                * (float) Mth.clamp(distance / 22, 0.6, 1.9)
                + (now < panicUntil ? hitOffset : 0.0f);
        if (profile == BotProfile.HARD && shotsInBurst == 0 && distance < 18
                && canSee(bot.getEyePosition(), candidate.getEyePosition())) {
            if (!turnToward(candidate.getEyePosition())) return;
        }
        nextShot = now + tuning.shotInterval().get();
        if (bot.shootAt(bot.getXRot() + scatter(error), bot.getYRot() + scatter(error), now)
                && ++shotsInBurst >= profile.ordinal() + 2) {
            shotsInBurst = 0;
            nextShot += tuning.recovery().get();
            recoveryEnds = now + Math.min(12, tuning.recovery().get());
        }
    }

    private Vec3 selectCover(Vec3 enemy) {
        var candidates = new ArrayList<>(cover);
        var centre = bot.position();
        for (int i = 0; i < 8; i++) {
            double angle = i * Math.PI / 4;
            var point = centre.add(Math.cos(angle) * 3.0, 0, Math.sin(angle) * 3.0);
            var floor = BlockPos.containing(point).below();
            if (inArea(point) && level.hasChunkAt(floor)
                    && level.getBlockState(floor).isFaceSturdy(level, floor, Direction.UP)
                    && level.noCollision(bot, bot.getBoundingBox().move(point.subtract(centre)))) candidates.add(point);
        }
        return candidates.stream().filter(point -> !blocksClear(enemy, point.add(0, 1.3, 0)))
                .min(Comparator.comparingDouble(bot::distanceToSqr)).orElse(null);
    }

    private float scatter(float range) {
        return (bot.getRandom().nextFloat() + bot.getRandom().nextFloat() - 1) * range;
    }

    private double visibility(LivingEntity player) {
        Vec3 offset = player.getEyePosition().subtract(bot.getEyePosition());
        double distance = offset.length() / tuning.sightRange().get();
        double distanceFactor = 1.18 - Math.min(1, distance * distance) * 0.70;
        double angle = Math.max(0.18, bot.getLookAngle().dot(offset.normalize()));
        int light = level.getMaxLocalRawBrightness(player.blockPosition());
        double lightFactor = 0.42 + 0.58 * light / 15;
        double posture = player.isCrouching() ? .62 : player.isSprinting() ? 1.14 : 1.0;
        double vegetation = level.getBlockState(player.blockPosition()).is(BlockTags.LEAVES)
                || level.getBlockState(BlockPos.containing(player.getEyePosition())).is(BlockTags.LEAVES) ? .45 : 1;
        double weather = level.isThundering() ? .70 : level.isRaining() ? .85 : 1.0;
        return Mth.clamp(.43 * distanceFactor * angle * lightFactor * posture * vegetation * weather, .015, .62);
    }

    private boolean insideCone(LivingEntity player) {
        Vec3 direction = player.getEyePosition().subtract(bot.getEyePosition()).normalize();
        return bot.getLookAngle().dot(direction) >= 0.5;
    }

    private Vec3 visiblePoint(LivingEntity player) {
        if (bot.hasEffect(MobEffects.BLINDNESS)) return null;
        Vec3 origin = bot.getEyePosition();
        Vec3 chest = player.position().add(0, player.getBbHeight() * 0.62, 0);
        if (canSee(origin, chest)) return chest;
        Vec3 head = player.getEyePosition();
        return canSee(origin, head) ? head : null;
    }

    private boolean canSee(Vec3 origin, Vec3 target) {
        return knownChunks(origin, target)
                && !com.sandrone.cs2grenade.VisibilityGeometry.solidWallBetween(bot, origin, target, false)
                && !GrenadeManager.isRayOccludedBySmoke(level, origin, target);
    }

    private boolean knownChunks(Vec3 origin, Vec3 target) {
        int minX = Mth.floor(Math.min(origin.x, target.x)) >> 4;
        int minZ = Mth.floor(Math.min(origin.z, target.z)) >> 4;
        int maxX = Mth.floor(Math.max(origin.x, target.x)) >> 4;
        int maxZ = Mth.floor(Math.max(origin.z, target.z)) >> 4;
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                if (!level.getChunkSource().hasChunk(x, z)) return false;
            }
        }
        return true;
    }

    private boolean blocksClear(Vec3 origin, Vec3 target) {
        if (!knownChunks(origin, target)) return false;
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
        if (pathProgress == null || bot.distanceToSqr(pathProgress) > .16) {
            pathProgress = bot.position();
            progressAt = now;
        } else if (now - progressAt >= 45) {
            stop();
            progressAt = now;
            if (state == State.PATROL) patrolIndex = (patrolIndex + 1) % patrol.size();
            else if (state == State.SEARCH) lastSeen = null;
            else if (state == State.INVESTIGATE) soundPoint = null;
            nextPath = now + 5;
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
        bot.setYRot(bot.getYRot() + Mth.clamp(yawChange, -tuning.turn().get().floatValue(), tuning.turn().get().floatValue()));
        bot.setYHeadRot(bot.getYRot());
        bot.setXRot(bot.getXRot() + Mth.clamp(pitchChange, -tuning.turn().get().floatValue(), tuning.turn().get().floatValue()));
        return Math.abs(yawChange) <= tuning.turn().get().floatValue() && Math.abs(pitchChange) <= tuning.turn().get().floatValue();
    }

    String status() {
        return state + " · " + bot.weaponStatus() + " · 巡逻点 " + patrol.size() + " · 掩体点 " + cover.size();
    }
}
