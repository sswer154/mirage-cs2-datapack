package com.sandrone.cs2ai;

import com.sandrone.cs2grenade.GrenadeManager;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.util.DefaultRandomPos;
import net.minecraft.util.Mth;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

final class BotBrain {
    private enum State { IDLE, PATROL, ROUTE, INVESTIGATE, AIM, ENGAGE, SEARCH, COVER }

    private final TrainingBot bot;
    private final ServerLevel level;
    private final BotProfile profile;
    private final BotConfig.Tuning tuning;
    private final Vec3 anchor;
    private final double weaponSight;
    private final java.util.function.BiConsumer<TrainingBot, Vec3> reportContact;
    private static final int SEARCH_TICKS = 120;
    private static final int MAX_PURSUIT_TICKS = 560;
    private final List<Vec3> patrol = new ArrayList<>();
    private final List<Vec3> route = new ArrayList<>();
    private final List<Vec3> cover = new ArrayList<>();
    private State state = State.IDLE;
    private LivingEntity candidate;
    private Vec3 lastSeen;
    private Vec3 searchPoint;
    private int nextSearchPoint;
    private boolean reachedLastSeen;
    private int nextReport;
    private int burstSize;
    private boolean plannedCombatMove;
    private Vec3 soundPoint;
    private Vec3 destination;
    private double soundConfidence;
    private double soundAlert;
    private Vec3 lastGunshot;
    private int alertTick;
    private boolean investigatingGunshot;
    private int routeIndex;
    private Vec3 routeStep;
    private int nextRouteStep;
    private int nextGrenadeAttempt;
    private int confirmAt;
    private int contactAt;
    private int pursuitUntil;
    private int searchUntil;
    private Vec3 pursuitStep;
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

    BotBrain(TrainingBot bot, BotProfile profile, double weaponSight,
             java.util.function.BiConsumer<TrainingBot, Vec3> reportContact) {
        this.bot = bot;
        level = (ServerLevel) bot.level();
        this.profile = profile;
        tuning = BotConfig.tuning(profile);
        anchor = bot.position();
        this.reportContact = reportContact;
        this.weaponSight = weaponSight;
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
        if (point.distanceToSqr(anchor) <= 48 * 48) return true;
        return route.stream().anyMatch(goal -> goal.distanceToSqr(point) <= 48 * 48)
                || !route.isEmpty() && bot.distanceToSqr(point) <= 36 * 36;
    }

    boolean addRoutePoint(Vec3 point) {
        if (route.size() >= 5 || route.contains(point) || point.distanceToSqr(anchor) > 160 * 160
                || point.distanceToSqr(anchor) < 16 || !level.getWorldBorder().isWithinBounds(BlockPos.containing(point))) return false;
        route.add(point);
        return true;
    }

    private double alertAt(int now) {
        return Math.max(0, soundAlert - (now - alertTick) * .007);
    }

    void hear(Vec3 origin, double range, boolean gunshot, int now) {
        Vec3 eye = bot.getEyePosition();
        double distance = eye.distanceTo(origin);
        if (distance >= range || !knownChunks(eye, origin)) return;
        boolean blocked = !blocksClear(eye, origin);
        double effectiveRange = blocked ? range * .65 : range;
        if (Math.abs(origin.y - eye.y) > 3) effectiveRange *= .75;
        if (distance >= effectiveRange) return;
        double confidence = 1 - distance / effectiveRange;
        if (gunshot) {
            soundAlert = alertAt(now);
            if (lastGunshot != null && lastGunshot.distanceToSqr(origin) > 100) soundAlert *= .35;
            soundAlert = Math.min(1, soundAlert + confidence * (blocked ? .44 : .62) * (range < 30 ? .66 : 1));
            lastGunshot = origin;
            alertTick = now;
        }
        double priority = confidence + (gunshot ? .25 : 0);
        if (now < expiresSound && priority + .12 < soundConfidence) return;
        double error = .8 + distance * (blocked ? .16 : .09);
        double angle = bot.getRandom().nextDouble() * Math.TAU;
        soundPoint = origin.add(Math.cos(angle) * error, gunshot ? -1.6 : -.8, Math.sin(angle) * error);
        expiresSound = now + (gunshot ? 80 : 45);
        soundConfidence = priority;
        investigatingGunshot = gunshot;
    }

    void hit(int now, Vec3 direction) {
        if (candidate == null) remember(direction, now);
        alertTeam(direction, now);
        recoveryEnds = now + tuning.recovery().get();
        retreat = null;
        plannedCombatMove = false;
        pressureUntil = now + tuning.recovery().get() + 30;
        // 塔科夫 BotGlobalAimingSettings: 受击后 0.77 秒内不能精确瞄准，
        // 偏移角 4 到 18 度，恐慌持续 6 秒
        hitPenaltyUntil = now + 15;
        hitOffset = 4.0f + bot.getRandom().nextFloat() * 14.0f;
        panicUntil = now + 120;
        shotsInBurst = 0;
        burstSize = 0;
        nextSense = now;
    }

    private double sightRange() {
        return Math.clamp(tuning.sightRange().get() * profile.sightScale * weaponSight, 6, 112);
    }

    double sightRangeSquared() {
        double range = sightRange();
        return range * range;
    }

    void receiveContact(Vec3 point, int now) {
        if (candidate == null && lastSeen == null) remember(point, now);
    }

    private void alertTeam(Vec3 point, int now) {
        if (now - nextReport < 0) return;
        nextReport = now + 40;
        reportContact.accept(bot, point);
    }

    private void remember(Vec3 point, int now) {
        var offset = point.subtract(anchor);
        lastSeen = !route.isEmpty() || inArea(point) ? point : anchor.add(offset.normalize().scale(47));
        contactAt = now;
        pursuitUntil = now + Math.clamp(100 + (int) (bot.position().distanceTo(lastSeen) * 8),
                180, MAX_PURSUIT_TICKS);
        searchUntil = 0;
        pursuitStep = null;
        searchPoint = null;
        reachedLastSeen = false;
        nextSearchPoint = now;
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
            Vec3 point = Cs2Ai.validTarget(bot, candidate, level) && bot.distanceToSqr(candidate) <= sightRangeSquared()
                    ? visiblePoint(candidate) : null;
            if (point != null) {
                remember(candidate.position(), now);
                if (now >= nextSense) {
                    awareness = Math.min(1, awareness + visibility(candidate));
                    nextSense = now + 5;
                }
                if (now < confirmAt || awareness < 0.7) {
                    state = State.AIM;
                    stop();
                    turnToward(point);
                } else {
                    alertTeam(lastSeen, now);
                    soundPoint = null;
                    engage(point, now);
                }
                return;
            }
            candidate = null;
            awareness = 0;
            shotsInBurst = 0;
            burstSize = 0;
        }

        if (lastSeen != null && (reachedLastSeen ? now >= searchUntil : now >= pursuitUntil)) lastSeen = null;
        if (lastSeen != null) {
            state = State.SEARCH;
            search(now);
        } else if (soundPoint != null && now < expiresSound) {
            state = State.INVESTIGATE;
            if (!investigatingGunshot || alertAt(now) >= .32 || destination != null && destination.equals(soundPoint)) {
                moveAndWatch(soundPoint, now);
            } else {
                stop();
                turnToward(soundPoint.add(0, 1.2, 0));
            }
        } else if (!patrol.isEmpty()) {
            state = State.PATROL;
            if (bot.distanceToSqr(patrol.get(patrolIndex)) < 1.8) {
                patrolIndex = (patrolIndex + 1) % patrol.size();
            }
            moveAndWatch(patrol.get(patrolIndex), now);
        } else if (!route.isEmpty()) {
            state = State.ROUTE;
            followRoute(now);
        } else {
            state = State.IDLE;
            if (wander == null || now >= nextWander) {
                wander = reachableNearby(anchor, 3, 8);
                nextWander = now + (wander == null ? 20 : 120 + bot.getRandom().nextInt(100));
            }
            if (wander != null) moveAndWatch(wander, now);
        }
    }

    private void followRoute(int now) {
        var goal = route.get(routeIndex);
        if (bot.distanceToSqr(goal) < 5) {
            if (route.size() == 1) {
                if (wander == null || now >= nextWander) {
                    wander = reachableNearby(goal, 2, 6);
                    nextWander = now + 65;
                }
                if (wander != null) moveAndWatch(wander, now);
                return;
            }
            routeIndex = (routeIndex + 1) % route.size();
            routeStep = null;
            goal = route.get(routeIndex);
        }
        if (now >= nextRouteStep && (routeStep == null || bot.distanceToSqr(routeStep) < 3)) {
            routeStep = bot.distanceToSqr(goal) < 26 * 26 && walkable(goal) ? goal
                    : DefaultRandomPos.getPosTowards(bot, 16, 6, goal, Math.PI / 3);
            nextRouteStep = now + 15;
        }
        if (routeStep != null) moveAndWatch(routeStep, now);
        else turnToward(goal.add(0, 1, 0));
    }

    private void search(int now) {
        if (now - contactAt <= 65 && tryGrenade(lastSeen, true, now)) return;
        if (!reachedLastSeen) {
            if (bot.distanceToSqr(lastSeen) < 2.5) {
                reachedLastSeen = true;
                searchUntil = now + SEARCH_TICKS;
                nextSearchPoint = now;
            } else {
                pursueLastSeen(now);
                return;
            }
        }
        if (now >= nextSearchPoint && (searchPoint == null || bot.distanceToSqr(searchPoint) < 1.8)) {
            searchPoint = reachableNearby(lastSeen, 2, 5);
            nextSearchPoint = now + 18;
        }
        if (searchPoint != null) moveAndWatch(searchPoint, now);
        else {
            stop();
            bot.setYRot(bot.getYRot() + 10f);
            bot.setYHeadRot(bot.getYRot());
        }
    }

    private void pursueLastSeen(int now) {
        if (now >= nextSearchPoint && (pursuitStep == null || bot.distanceToSqr(pursuitStep) < 2.5)) {
            pursuitStep = bot.distanceToSqr(lastSeen) <= 26 * 26 && walkable(lastSeen) ? lastSeen
                    : DefaultRandomPos.getPosTowards(bot, 16, 6, lastSeen, Math.PI / 3);
            nextSearchPoint = now + 12;
        }
        if (pursuitStep != null) moveAndWatch(pursuitStep, now);
        else turnToward(lastSeen.add(0, 1, 0));
    }

    private Vec3 reachableNearby(Vec3 centre, double min, double max) {
        for (int attempt = 0; attempt < 6; attempt++) {
            double angle = bot.getRandom().nextDouble() * Math.TAU;
            double radius = Mth.lerp(bot.getRandom().nextDouble(), min, max);
            var point = centre.add(Math.cos(angle) * radius, 0, Math.sin(angle) * radius);
            if (walkable(point)) return point;
        }
        return null;
    }

    private boolean walkable(Vec3 point) {
        var pos = BlockPos.containing(point);
        if (!inArea(point) || !level.hasChunkAt(pos) || !level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP)
                || !level.noCollision(bot, bot.getBoundingBox().move(point.subtract(bot.position())))) return false;
        var path = bot.getNavigation().createPath(pos, 0);
        return path != null && path.canReach();
    }

    private void sense(int now) {
        nextSense = now + 8 + bot.getId() % 3;
        if (bot.hasEffect(MobEffects.BLINDNESS)) return;
        double limit = sightRangeSquared();
        var nearby = java.util.stream.Stream.concat(level.players().stream(),
                        level.getEntitiesOfClass(TrainingBot.class, bot.getBoundingBox().inflate(sightRange())).stream())
                .filter(player -> bot.distanceToSqr(player) < limit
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
        double distance = bot.distanceTo(candidate);
        if (now < recoveryEnds) {
            state = State.COVER;
            if (!plannedCombatMove) {
                retreat = reposition(point, distance);
                plannedCombatMove = true;
            }
            if (retreat != null) moveAndWatch(retreat, now);
            else stop();
            return;
        }
        retreat = null;
        plannedCombatMove = false;
        state = State.ENGAGE;
        boolean moving = bot.getDeltaMovement().horizontalDistanceSqr() > 0.012;
        stop();
        if (now < hitPenaltyUntil) {
            turnToward(point);
            return;
        }
        var head = candidate.getEyePosition();
        boolean aimHead = profile.ordinal() >= BotProfile.HARD.ordinal() && shotsInBurst == 0 && distance < 18
                && canSee(bot.getEyePosition(), head) && blocksClear(bot.getEyePosition(), head);
        var aim = aimHead ? head : point;
        if (!turnToward(aim) || now < nextShot || !blocksClear(bot.getEyePosition(), aim)) return;
        if (shotsInBurst == 0 && awareness >= .85 && tryGrenade(candidate.position(), false, now)) return;
        float error = tuning.error().get().floatValue() * (moving ? 1.6f : 1.0f) * (bot.onGround() ? 1.0f : 1.55f)
                * (candidate.onGround() ? 1.0f : 1.25f)
                * (candidate.getDeltaMovement().horizontalDistanceSqr() > .025 ? 1.22f : 1.0f)
                * (now < pressureUntil ? 1.65f : 1.0f)
                * (now < panicUntil ? 1.35f : 1.0f)
                * (float) Mth.clamp(distance / 22, 0.6, 1.9)
                + (now < panicUntil ? hitOffset : 0.0f);
        boolean close = distance < 12;
        int interval = close ? Math.max(2, tuning.shotInterval().get() / 3)
                : distance < 24 ? Math.max(3, tuning.shotInterval().get() / 2) : tuning.shotInterval().get();
        if (!bot.shootAt(bot.getXRot() + scatter(error), bot.getYRot() + scatter(error), now)) {
            nextShot = now + 2;
            return;
        }
        if (burstSize == 0) {
            int confidenceBonus = awareness >= .85 && error <= 2.5f ? 1 : 0;
            burstSize = close ? 5 + profile.ordinal() + confidenceBonus + bot.getRandom().nextInt(3)
                    : distance < 24 ? 3 + confidenceBonus + bot.getRandom().nextInt(3) : 2 + bot.getRandom().nextInt(2);
        }
        nextShot = now + interval + bot.getRandom().nextInt(3);
        if (++shotsInBurst >= burstSize) {
            shotsInBurst = 0;
            burstSize = 0;
            recoveryEnds = now + Math.clamp(tuning.recovery().get(), 10, 24);
            nextShot = recoveryEnds + bot.getRandom().nextInt(5);
        }
    }

    private boolean tryGrenade(Vec3 contact, boolean behindCover, int now) {
        if (grenadeUsed || tuning.grenades().get() == 0 || now < nextGrenadeAttempt || now < hitPenaltyUntil) return false;
        nextGrenadeAttempt = now + 35 + bot.getRandom().nextInt(20);
        var kind = BotGrenades.throwAt(bot, contact, behindCover);
        if (kind == null) return false;
        grenadeUsed = true;
        nextShot = now + tuning.recovery().get();
        Cs2Ai.audit(level, bot.getId(), "grenade " + kind);
        return true;
    }

    private Vec3 reposition(Vec3 enemy, double distance) {
        if (distance < 14) {
            Vec3 toward = enemy.subtract(bot.position());
            Vec3 side = new Vec3(-toward.z, 0, toward.x).normalize().scale(bot.getRandom().nextBoolean() ? 2.5 : -2.5);
            for (var offset : List.of(side, side.scale(-1), new Vec3(-toward.x, 0, -toward.z).normalize().scale(2))) {
                var point = bot.position().add(offset);
                if (walkable(point)) return point;
            }
        }
        var candidate = selectCover(enemy);
        return candidate != null && walkable(candidate) ? candidate : reachableNearby(bot.position(), 2, 4);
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
        double distance = offset.length() / sightRange();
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
        return bot.getLookAngle().dot(direction) >= Math.cos(Math.toRadians(profile.fov / 2.0));
    }

    private Vec3 visiblePoint(LivingEntity player) {
        if (bot.hasEffect(MobEffects.BLINDNESS)) return null;
        Vec3 origin = bot.getEyePosition();
        Vec3 chest = player.position().add(0, player.getBbHeight() * 0.62, 0);
        Vec3 head = player.getEyePosition();
        if (canSee(origin, chest) && blocksClear(origin, chest)) return chest;
        return canSee(origin, head) && blocksClear(origin, head) ? head : null;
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
            else if (state == State.ROUTE) {
                routeStep = null;
                nextRouteStep = now + 10;
                if (route.size() > 1) routeIndex = (routeIndex + 1) % route.size();
            }
            else if (state == State.SEARCH) {
                pursuitStep = null;
                searchPoint = null;
                nextSearchPoint = now + 5;
            }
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
        return state + " · " + profile + " · " + bot.weaponStatus() + " · 巡逻点 " + patrol.size() + " · 掩体点 " + cover.size();
    }
}
