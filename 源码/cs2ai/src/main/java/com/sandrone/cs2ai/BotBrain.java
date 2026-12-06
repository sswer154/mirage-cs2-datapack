package com.sandrone.cs2ai;

import com.sandrone.cs2grenade.GrenadeManager;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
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
    private enum State { IDLE, PATROL, ROUTE, INVESTIGATE, AIM, ENGAGE, SEARCH, COVER, EVADE }

    private final TrainingBot bot;
    private final ServerLevel level;
    private final BotProfile profile;
    private final BotConfig.Tuning tuning;
    private final Vec3 anchor;
    private final double weaponSight;
    private final java.util.function.BiConsumer<TrainingBot, Vec3> reportContact;
    private final BotWork work;
    private final BotDebug debug;
    private static final int VISUAL_MEMORY_TICKS = 24;
    private static final int ACQUISITION_CANDIDATES = 4;
    private final Map<UUID, VisualMemory> visualMemory = new HashMap<>();
    private int candidateCursor;
    private static final int SEARCH_TICKS = 120;
    private static final int MAX_PURSUIT_TICKS = 560;
    private final List<Vec3> patrol = new ArrayList<>();
    private final List<Vec3> route = new ArrayList<>();
    private final List<Vec3> cover = new ArrayList<>();
    private boolean configuredRoute;
    private net.minecraft.world.phys.AABB expeditionBounds;
    private boolean reachedRoute;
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
    private Cs2Ai.NoiseKind soundKind;
    private double quietAlert;
    private int quietTick;
    private Vec3 lastQuietSound;
    private int routeIndex;
    private Vec3 routeStep;
    private int nextRouteStep;
    private int routeMisses;
    private int routeRetryAt;
    private static final int GRENADE_WINDUP_TICKS = 12;
    private record GrenadeWindup(BotGrenades.Throw grenade, BotGrenades.Aim aim, LivingEntity target,
                                 Vec3 contact, int startTick) {}

    private int nextGrenadeAttempt;
    private GrenadeWindup grenadeWindup;
    private int confirmAt;
    private int contactAt;
    private int pursuitUntil;
    private int searchUntil;
    private Vec3 pursuitStep;
    private int expiresSound;
    private int nextSense;
    private int nextRetarget;
    private LivingEntity recentAttacker;
    private int attackerUntil;
    private int nextGrenadeCheck;
    private com.sandrone.cs2grenade.GrenadeManager.BotThreat grenadeThreat;
    private Vec3 escape;
    private int nextCombatStep;
    private net.minecraft.nbt.CompoundTag customDifficulty = new net.minecraft.nbt.CompoundTag();

    void customDifficulty(net.minecraft.nbt.CompoundTag values) {
        customDifficulty = values.copy();
    }

    private double setting(BotDifficulty field, double standard) {
        return field.get(customDifficulty, standard);
    }
    private int nextPath;
    private int nextShot;
    private int recoveryEnds;
    private int patrolIndex;
    private int patrolDirection = 1;
    private boolean patrolReturns;
    private boolean grenadeUsed;
    private double awareness;
    private int pressureUntil;
    private int allyContactUntil;
    private int lastVisualTick = -20;
    private int reloadCoverAt;
    private int holdUntil;
    private int shotsInBurst;
    private Vec3 pathProgress;
    private Vec3 retreat;
    private int progressAt;
    private int hitPenaltyUntil;
    private float hitOffset;
    private int panicUntil;
    private Vec3 wander;
    private int nextWander;
    private int lastRecordedSound;
    private Cs2Ai.NoiseKind recordedSoundKind;

    BotBrain(TrainingBot bot, BotProfile profile, double weaponSight,
             java.util.function.BiConsumer<TrainingBot, Vec3> reportContact, BotWork work, BotDebug debug) {
        this.bot = bot;
        level = (ServerLevel) bot.level();
        this.profile = profile;
        tuning = BotConfig.tuning(profile);
        anchor = bot.position();
        this.reportContact = reportContact;
        this.weaponSight = weaponSight;
        this.work = work;
        this.debug = debug;
    }

    void setPatrolReturns(boolean value) {
        patrolReturns = value;
    }

    private void advancePatrol() {
        if (patrol.size() <= 1) return;
        if (patrolReturns) {
            if (patrolIndex == patrol.size() - 1) patrolDirection = -1;
            else if (patrolIndex == 0) patrolDirection = 1;
            patrolIndex += patrolDirection;
        } else patrolIndex = (patrolIndex + 1) % patrol.size();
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

    void setExpeditionBounds(net.minecraft.world.phys.AABB bounds) {
        expeditionBounds = bounds;
    }

    boolean withinExpeditionBounds(Vec3 point) {
        return expeditionBounds == null || expeditionBounds.contains(point);
    }

    private boolean inArea(Vec3 point) {
        if (expeditionBounds != null) return expeditionBounds.contains(point);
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

    boolean addMapPoint(String kind, Vec3 point) {
        var points = switch (kind) {
            case "route" -> route;
            case "patrol" -> patrol;
            case "cover" -> cover;
            default -> null;
        };
        if (points == null || points.size() >= 12 || points.contains(point) || point.distanceToSqr(anchor) > 160 * 160
                || !level.getWorldBorder().isWithinBounds(BlockPos.containing(point))) return false;
        points.add(point);
        if (points == route) configuredRoute = true;
        return true;
    }

    private double alertAt(int now) {
        return Math.max(0, soundAlert - (now - alertTick) * .007);
    }

    void hear(Vec3 origin, double range, Cs2Ai.NoiseKind kind, int now) {
        boolean gunshot = kind == Cs2Ai.NoiseKind.SHOT;
        boolean quiet = kind == Cs2Ai.NoiseKind.DOOR || kind == Cs2Ai.NoiseKind.RELOAD;
        Vec3 eye = bot.getEyePosition();
        double distance = eye.distanceTo(origin);
        if (distance >= range || !knownChunks(eye, origin)) return;
        boolean blocked = !blocksClear(eye, origin);
        double effectiveRange = blocked ? range * (quiet ? .45 : .65) : range;
        if (Math.abs(origin.y - eye.y) > 3) effectiveRange *= quiet ? .55 : .75;
        if (distance >= effectiveRange) return;
        double confidence = 1 - distance / effectiveRange;
        if (gunshot) {
            soundAlert = alertAt(now);
            if (lastGunshot != null && lastGunshot.distanceToSqr(origin) > 100) soundAlert *= .35;
            soundAlert = Math.min(1, soundAlert + confidence * (blocked ? .44 : .62) * (range < 30 ? .66 : 1));
            lastGunshot = origin;
            alertTick = now;
        }
        if (quiet) {
            quietAlert = lastQuietSound != null && lastQuietSound.distanceToSqr(origin) < 16
                    ? Math.max(0, quietAlert - (now - quietTick) * .01) : 0;
            quietAlert = Math.min(1, quietAlert + confidence * (kind == Cs2Ai.NoiseKind.RELOAD ? .54 : .46));
            lastQuietSound = origin;
            quietTick = now;
        }
        double priority = quiet ? confidence * .65 : confidence + (gunshot ? .25 : 0);
        if (now < expiresSound && priority + .12 < soundConfidence) return;
        double error = .8 + distance * (blocked ? .16 : .09);
        double angle = bot.getRandom().nextDouble() * Math.TAU;
        double height = kind == Cs2Ai.NoiseKind.DOOR ? -.5 : gunshot || kind == Cs2Ai.NoiseKind.RELOAD ? -1.6 : -.8;
        soundPoint = origin.add(Math.cos(angle) * error, height, Math.sin(angle) * error);
        expiresSound = now + (gunshot ? 80 : 45);
        soundConfidence = priority;
        soundKind = kind;
        if (debug.recording() && (kind != recordedSoundKind || now - lastRecordedSound >= 20)) {
            recordedSoundKind = kind;
            lastRecordedSound = now;
            trace(now, "heard", kind.name(), soundPoint);
        }
    }

    void hit(int now, Vec3 direction) {
        hit(now, direction, null);
    }

    void hit(int now, Vec3 direction, LivingEntity attacker) {
        bot.cancelMedical(now);
        recentAttacker = attacker;
        attackerUntil = now + 45;
        nextRetarget = now;
        cancelGrenade(now);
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
        return Math.clamp(setting(BotDifficulty.SIGHT, tuning.sightRange().get() * profile.sightScale) * weaponSight, 6, 112);
    }

    double sightRangeSquared() {
        double range = sightRange();
        return range * range;
    }

    void receiveContact(Vec3 point, int now) {
        allyContactUntil = now + 45;
        if (candidate == null && lastSeen == null) {
            remember(point, now);
            trace(now, "contact", "teammate", point);
        }
    }

    private void alertTeam(Vec3 point, int now) {
        if (now - nextReport < 0) return;
        nextReport = now + 40;
        reportContact.accept(bot, point);
    }

    private void remember(Vec3 point, int now) {
        var offset = point.subtract(anchor);
        lastSeen = expeditionBounds != null ? inArea(point) ? point : anchor
                : !route.isEmpty() || inArea(point) ? point : anchor.add(offset.normalize().scale(47));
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
        int now = level.getServer().getTickCount();
        cancelGrenade(now);
        if (candidate != null) trace(now, "lost", "flash", lastSeen);
        candidate = null;
        awareness = 0;
        visualMemory.clear();
    }

    void tick(int now) {
        State previous = state;
        decide(now);
        if (debug.recording() && previous != state) {
            String reason = switch (state) {
                case AIM -> "visible_unconfirmed";
                case ENGAGE -> "visual_contact";
                case SEARCH -> lastSeen == null ? "search_expired" : "last_known_contact";
                case INVESTIGATE -> "noise_" + soundKind.name().toLowerCase(Locale.ROOT);
                case EVADE -> "grenade";
                case COVER -> retreat == null ? "recovery" : "selected_cover_or_flank";
                case PATROL -> "map_patrol";
                case ROUTE -> "route_waypoint";
                case IDLE -> "no_contact";
            };
            trace(now, state.name().toLowerCase(Locale.ROOT), reason,
                    state == State.INVESTIGATE ? soundPoint : state == State.COVER ? retreat : lastSeen);
        }
    }

    private void decide(int now) {
        bot.updateMagazine(now);
        if (evadeGrenade(now)) {
            bot.cancelMedical(now);
            bot.cancelBackpackUse();
            return;
        }
        if (advanceGrenade(now)) {
            bot.cancelBackpackUse();
            return;
        }
        if (bot.hasEffect(MobEffects.BLINDNESS)) visualMemory.clear();
        if (candidate == null && now >= nextSense) sense(now);
        else if (candidate != null && now >= nextRetarget) retarget(now);
        boolean safeToUseItem = candidate == null && now >= pressureUntil && now >= hitPenaltyUntil;
        if (bot.tryMedical(now, safeToUseItem)) {
            bot.cancelBackpackUse();
            stop();
            return;
        }
        if (bot.tryBackpackConsumable(now, safeToUseItem)) {
            stop();
            return;
        }
        if (candidate != null) {
            Vec3 point = Cs2Ai.validTarget(bot, candidate, level) && bot.distanceToSqr(candidate) <= sightRangeSquared()
                    ? visiblePoint(candidate) : null;
            if (point != null) {
                lastVisualTick = now;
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
                    if (state == State.AIM) trace(now, "confirmed", "visual_threshold", point);
                    alertTeam(lastSeen, now);
                    soundPoint = null;
                    engage(point, now);
                }
                return;
            }
            trace(now, "lost", bot.hasEffect(MobEffects.BLINDNESS) ? "blindness"
                    : !Cs2Ai.validTarget(bot, candidate, level) ? "invalid_target"
                    : bot.distanceToSqr(candidate) > sightRangeSquared() ? "out_of_range" : "occluded", lastSeen);
            if (bot.hasEffect(MobEffects.BLINDNESS)) {
                visualMemory.clear();
            } else if (Cs2Ai.validTarget(bot, candidate, level) && awareness > 0) {
                visualMemory.put(candidate.getUUID(), new VisualMemory(awareness, now, confirmAt));
            }
            if (lastSeen != null && !configuredRoute && bot.getRandom().nextDouble() < tuning.holdPosition().get()) {
                holdUntil = now + 35;
            }
            candidate = null;
            nextSense = now;
            awareness = 0;
            shotsInBurst = 0;
            burstSize = 0;
        }

        bot.reloadIfNeeded(now, now - lastVisualTick >= 10 && now >= pressureUntil);
        if (lastSeen != null && (reachedLastSeen ? now >= searchUntil : now >= pursuitUntil)) {
            trace(now, "abandoned", reachedLastSeen ? "search_timeout" : "pursuit_timeout", lastSeen);
            lastSeen = null;
        }
        if (lastSeen != null) {
            state = State.SEARCH;
            if (now < holdUntil) {
                stop();
                turnToward(lastSeen.add(0, 1.3, 0));
            } else search(now);
        } else if (soundPoint != null && now < expiresSound) {
            state = State.INVESTIGATE;
            if (followsSound(now) || destination != null && destination.equals(soundPoint)) {
                moveAndWatch(soundPoint, now);
            } else {
                stop();
                turnToward(soundPoint.add(0, 1.2, 0));
            }
        } else if (!patrol.isEmpty() && (!configuredRoute || reachedRoute || now < routeRetryAt)) {
            state = State.PATROL;
            if (bot.distanceToSqr(patrol.get(patrolIndex)) < 1.8) {
                advancePatrol();
            }
            moveAndWatch(patrol.get(patrolIndex), now);
        } else if (!route.isEmpty() && now >= routeRetryAt) {
            state = State.ROUTE;
            followRoute(now);
        } else {
            state = State.IDLE;
            if (now >= nextWander) {
                wander = reachableNearby(anchor, 3, 8);
                nextWander = now + (wander == null ? 20 : 120 + bot.getRandom().nextInt(100));
            }
            if (wander != null) moveAndWatch(wander, now);
        }
    }

    private boolean followsSound(int now) {
        return switch (soundKind) {
            case SHOT -> alertAt(now) >= .32;
            case DOOR, RELOAD -> quietAlert - (now - quietTick) * .01 >= .62;
            case STEP, EXPLOSION -> true;
        };
    }

    private void followRoute(int now) {
        var goal = route.get(routeIndex);
        if (bot.distanceToSqr(goal) < 5) {
            routeMisses = 0;
            if (configuredRoute && routeIndex == route.size() - 1 && !patrol.isEmpty()) {
                reachedRoute = true;
                return;
            }
            if (route.size() == 1) {
                if (now >= nextWander) {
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
            if (routeStep == null) skipRoutePoint(now);
        }
        if (routeStep != null) moveAndWatch(routeStep, now);
        else turnToward(goal.add(0, 1, 0));
    }

    private void skipRoutePoint(int now) {
        trace(now, "route_blocked", "waypoint_unreachable", route.get(routeIndex));
        routeIndex = (routeIndex + 1) % route.size();
        routeStep = null;
        if (++routeMisses >= route.size()) {
            routeMisses = 0;
            routeRetryAt = now + 100;
        }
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
        if (!work.path()) return false;
        long started = work.measure();
        var path = bot.getNavigation().createPath(pos, 0);
        work.path(started);
        return path != null && path.canReach();
    }

    private void sense(int now) {
        nextSense = now + 12 + Math.floorMod(bot.getId(), 4);
        if (bot.hasEffect(MobEffects.BLINDNESS)) return;
        visualMemory.values().removeIf(memory -> now - memory.lostAt() >= VISUAL_MEMORY_TICKS);
        double limit = sightRangeSquared();
        var nearby = java.util.stream.Stream.concat(level.players().stream(),
                        level.getEntitiesOfClass(TrainingBot.class, bot.getBoundingBox().inflate(sightRange())).stream())
                .filter(player -> bot.distanceToSqr(player) < limit
                        && Cs2Ai.validTarget(bot, player, level) && insideCone(player))
                .sorted(Comparator.<LivingEntity>comparingDouble(bot::distanceToSqr).thenComparingInt(LivingEntity::getId))
                .toList();
        int size = nearby.size();
        if (size == 0) {
            candidateCursor = 0;
            return;
        }
        nextSense = now + (bot.distanceToSqr(nearby.getFirst()) < 20 * 20 ? 6 : 10) + Math.floorMod(bot.getId(), 4);
        for (int checked = 0; checked < Math.min(size, ACQUISITION_CANDIDATES); checked++) {
            if (!work.acquire()) {
                nextSense = now + 1;
                return;
            }
            LivingEntity player = nearby.get(Math.floorMod(candidateCursor++, size));
            if (visiblePoint(player) == null) continue;
            double distance = bot.distanceToSqr(player);
            int extra = distance < 16 * 16 ? 0 : distance < 28 * 28 ? 3 : 6;
            candidate = player;
            var memory = visualMemory.remove(player.getUUID());
            double retained = memory == null ? 0 : memory.progress() * (1 - (now - memory.lostAt()) / (double) VISUAL_MEMORY_TICKS);
            awareness = Math.min(1, retained + visibility(player));
            nextSense = now + 5;
            confirmAt = memory == null ? now + (int) setting(BotDifficulty.REACTION, tuning.reactionTicks().get()) + (int) setting(BotDifficulty.CONFIRM, extra) : Math.max(now + 1, memory.confirmAt());
            if (distance < 9) pressureUntil = now + 18;
            trace(now, "acquired", memory == null ? "visible" : "visual_memory", player.position());
            return;
        }
    }

    private void retarget(int now) {
        nextRetarget = now + 16;
        double oldScore = threatScore(candidate, now);
        var players = level.players().stream()
                .filter(target -> target != candidate && bot.distanceToSqr(target) < sightRangeSquared()
                        && Cs2Ai.validTarget(bot, target, level) && (target == recentAttacker || insideCone(target)))
                .filter(target -> threatScore(target, now) + 3 < oldScore)
                .sorted(Comparator.comparingDouble(target -> threatScore(target, now)))
                .limit(ACQUISITION_CANDIDATES).toList();
        for (var target : players) {
            if (!work.acquire()) return;
            if (visiblePoint(target) == null) continue;
            candidate = target;
            awareness = Math.max(.55, visibility(target));
            confirmAt = now + Math.max(3, (int) setting(BotDifficulty.REACTION, tuning.reactionTicks().get()) / 2);
            nextSense = now + 3;
            nextRetarget = now + 24;
            shotsInBurst = 0;
            burstSize = 0;
            trace(now, "retarget", target == recentAttacker ? "attacker" : "threat", target.position());
            return;
        }
    }

    private double threatScore(LivingEntity target, int now) {
        double injury = 1 - target.getHealth() / Math.max(1, target.getMaxHealth());
        return bot.distanceTo(target) - injury * 4 - (target == recentAttacker && now < attackerUntil ? 12 : 0);
    }

    private boolean evadeGrenade(int now) {
        if (now >= nextGrenadeCheck) {
            nextGrenadeCheck = now + 4;
            var threat = GrenadeManager.nearbyBotThreat(level, bot.position());
            if (threat == null || !canSee(bot.getEyePosition(), threat.position())) {
                grenadeThreat = null;
                escape = null;
            } else {
                if (grenadeThreat == null || !grenadeThreat.id().equals(threat.id())) {
                    cancelGrenade(now);
                    escape = selectCover(threat.position());
                    if (escape == null && !threat.flash() && threat.ticks() >= 9) {
                        Vec3 away = bot.position().subtract(threat.position()).multiply(1, 0, 1).normalize();
                        Vec3 side = new Vec3(-away.z, 0, away.x);
                        for (var offset : List.of(away.scale(5), side.scale(3), side.scale(-3))) {
                            Vec3 point = bot.position().add(offset);
                            if (walkable(point)) {
                                escape = point;
                                break;
                            }
                        }
                    }
                }
                grenadeThreat = threat;
            }
        }
        if (grenadeThreat == null) return false;
        state = State.EVADE;
        if (escape != null) moveAndWatch(escape, now);
        else {
            stop();
            if (grenadeThreat.flash()) turnToward(bot.getEyePosition().scale(2).subtract(grenadeThreat.position()));
        }
        return true;
    }

    private void engage(Vec3 point, int now) {
        double distance = bot.distanceTo(candidate);
        boolean reloading = bot.reloadIfNeeded(now, false);
        if ((reloading || bot.lowAmmo()) && now >= reloadCoverAt) {
            reloadCoverAt = now + 30;
            Vec3 reloadCover = selectCover(point);
            if (reloadCover != null) {
                retreat = reloadCover;
                plannedCombatMove = true;
                recoveryEnds = Math.max(recoveryEnds, now + 25);
            }
        }
        if (now < recoveryEnds) {
            state = State.COVER;
            if (!plannedCombatMove) {
                if (now < allyContactUntil && bot.getRandom().nextDouble() < tuning.flankOnTeamContact().get()) {
                    retreat = reposition(point, distance);
                } else if (now < pressureUntil && bot.getRandom().nextDouble() < setting(BotDifficulty.COVER, tuning.coverUnderPressure().get())) {
                    retreat = selectCover(point);
                }
                plannedCombatMove = true;
            }
            if (retreat == null && now >= nextCombatStep) {
                nextCombatStep = now + 20;
                retreat = combatStep(point, distance);
            }
            if (retreat != null) moveAndWatch(retreat, now);
            else stop();
            return;
        }
        retreat = null;
        plannedCombatMove = false;
        state = State.ENGAGE;
        boolean moving = bot.getDeltaMovement().horizontalDistanceSqr() > 0.012;
        if (reloading || now < hitPenaltyUntil || now < nextShot) {
            if (now >= nextCombatStep && bot.getNavigation().isDone()) {
                nextCombatStep = now + 18;
                Vec3 step = combatStep(point, distance);
                if (step != null) moveAndWatch(step, now);
            }
            turnToward(point);
            return;
        }
        var head = candidate.getEyePosition();
        boolean aimHead = profile.ordinal() >= BotProfile.HARD.ordinal() && shotsInBurst == 0 && distance < 18
                && canSee(bot.getEyePosition(), head) && blocksClear(bot.getEyePosition(), head);
        var aim = aimHead ? head : point;
        if (!turnToward(aim) || now < nextShot || !blocksClear(bot.getEyePosition(), aim)) return;
        if (shotsInBurst == 0 && awareness >= .85 && tryGrenade(candidate.position(), false, now)) return;
        float error = (float) setting(BotDifficulty.ERROR, tuning.error().get()) * (moving ? 1.6f : 1.0f) * (bot.onGround() ? 1.0f : 1.55f)
                * (candidate.onGround() ? 1.0f : 1.25f)
                * (candidate.getDeltaMovement().horizontalDistanceSqr() > .025 ? 1.22f : 1.0f)
                * (now < pressureUntil ? 1.65f : 1.0f)
                * (now < panicUntil ? 1.35f : 1.0f)
                * (float) Mth.clamp(distance / 22, 0.6, 1.9)
                + (now < panicUntil ? hitOffset : 0.0f);
        boolean close = distance < 12;
        int interval = close ? Math.max(2, (int) setting(BotDifficulty.INTERVAL, tuning.shotInterval().get()) / 3)
                : distance < 24 ? Math.max(3, (int) setting(BotDifficulty.INTERVAL, tuning.shotInterval().get()) / 2) : (int) setting(BotDifficulty.INTERVAL, tuning.shotInterval().get());
        if (!bot.shootAt(bot.getXRot() + scatter(error), bot.getYRot() + scatter(error), now)) {
            nextShot = now + 2;
            return;
        }
        if (burstSize == 0) {
            trace(now, "burst", aimHead ? "visible_head" : "visible_body", aim);
            int confidenceBonus = awareness >= .85 && error <= 2.5f ? 1 : 0;
            burstSize = close ? 5 + profile.ordinal() + confidenceBonus + bot.getRandom().nextInt(3)
                    : distance < 24 ? 3 + confidenceBonus + bot.getRandom().nextInt(3) : 2 + bot.getRandom().nextInt(2);
            burstSize = Math.max(1, (int) Math.round(burstSize * setting(BotDifficulty.BURST, tuning.burstScale().get())));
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
        if (grenadeUsed && !bot.configuredUtilities() || setting(BotDifficulty.GRENADE, tuning.grenades().get()) <= 0 || now < nextGrenadeAttempt || now < hitPenaltyUntil) return false;
        if (setting(BotDifficulty.GRENADE, tuning.grenades().get()) < bot.getRandom().nextDouble()) {
            nextGrenadeAttempt = now + 20;
            return false;
        }
        var grenade = BotGrenades.choose(bot, contact, behindCover);
        var aim = grenade == null ? null : BotGrenades.aim(bot, contact, grenade, GRENADE_WINDUP_TICKS);
        if (aim == null) {
            nextGrenadeAttempt = now + 15;
            return false;
        }
        grenadeWindup = new GrenadeWindup(grenade, aim, behindCover ? null : candidate, contact, now);
        stop();
        aim.apply(bot);
        trace(now, "grenade_prepare", grenade.kind(), contact);
        return true;
    }

    private boolean advanceGrenade(int now) {
        var windup = grenadeWindup;
        if (windup == null) return false;
        var target = windup.target();
        if (target != null ? !Cs2Ai.validTarget(bot, target, level) || visiblePoint(target) == null
                : lastSeen == null || now - contactAt > 65) {
            cancelGrenade(now);
            return false;
        }
        stop();
        int heldTicks = now - windup.startTick();
        if (heldTicks < GRENADE_WINDUP_TICKS) {
            windup.aim().apply(bot);
            return true;
        }
        Vec3 contact = target == null ? windup.contact() : target.position();
        var aim = BotGrenades.aim(bot, contact, windup.grenade(), heldTicks);
        if (aim == null) {
            cancelGrenade(now);
            return false;
        }
        aim.apply(bot);
        if (!BotGrenades.release(bot, windup.grenade(), heldTicks)) {
            cancelGrenade(now);
            return false;
        }
        grenadeWindup = null;
        grenadeUsed = true;
        nextGrenadeAttempt = now + 35 + bot.getRandom().nextInt(20);
        nextShot = now + tuning.recovery().get();
        bot.swing(net.minecraft.world.InteractionHand.MAIN_HAND, true);
        Cs2Ai.audit(level, bot.getId(), "grenade " + windup.grenade().kind());
        return true;
    }

    private void cancelGrenade(int now) {
        if (grenadeWindup == null) return;
        trace(now, "grenade_cancel", grenadeWindup.grenade().kind(), grenadeWindup.contact());
        grenadeWindup = null;
        nextGrenadeAttempt = now + 15;
    }

    private Vec3 combatStep(Vec3 enemy, double distance) {
        if (distance > 18) {
            Vec3 point = bot.position().lerp(enemy, Math.min(.4, 4 / distance));
            point = new Vec3(point.x, bot.getY(), point.z);
            if (walkable(point)) return point;
        }
        return reposition(enemy, distance);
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
        return candidate != null ? candidate : reachableNearby(bot.position(), 2, 4);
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
        var allies = bot.getTeam() == null ? List.<TrainingBot>of()
                : level.getEntitiesOfClass(TrainingBot.class, bot.getBoundingBox().inflate(20),
                        ally -> ally != bot && ally.isAlive() && bot.isAlliedTo(ally));
        return candidates.stream().filter(point -> bot.distanceToSqr(point) <= 24 * 24
                        && !blocksClear(enemy, point.add(0, 1.3, 0)))
                .sorted(Comparator.comparingDouble(point -> coverCost(point, allies)))
                .filter(this::walkable).findFirst().orElse(null);
    }

    private double coverCost(Vec3 point, List<TrainingBot> allies) {
        boolean occupied = allies.stream().anyMatch(ally -> ally.distanceToSqr(point) < 4
                || ally.brain.retreat != null && ally.brain.retreat.distanceToSqr(point) < 4);
        return bot.distanceToSqr(point) + (occupied ? 400 : 0);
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
        return bot.getLookAngle().dot(direction) >= Math.cos(Math.toRadians(setting(BotDifficulty.FOV, profile.fov) / 2.0));
    }

    private Vec3 visiblePoint(LivingEntity player) {
        if (bot.hasEffect(MobEffects.BLINDNESS)) return null;
        long started = work.measure();
        Vec3 visible = rayVisiblePoint(player);
        work.sight(started);
        return visible;
    }

    private Vec3 rayVisiblePoint(LivingEntity player) {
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
            if (state == State.PATROL) advancePatrol();
            else if (state == State.ROUTE) {
                nextRouteStep = now + 10;
                skipRoutePoint(now);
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
                && (destination == null || destination.distanceToSqr(point) > 1 || bot.getNavigation().isDone())
                && work.path()) {
            long started = work.measure();
            bot.getNavigation().moveTo(point.x, point.y, point.z, setting(BotDifficulty.SPEED, .95));
            work.path(started);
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

    String overlay(int now) {
        return String.format(Locale.ROOT, "%s · %s/%s · 视野 %.0fm/%.0f° 朝向 %.0f°/%.0f° · 警戒 %.0f%% / 确认 %.0f%% · %s · 上次 %s",
                bot.getName().getString(), profile, state, sightRange(), (double) profile.fov, bot.getYRot(), bot.getXRot(),
                100 * Math.max(alertAt(now), Math.max(0, quietAlert - (now - quietTick) * .01)), 100 * awareness,
                candidate == null ? "无目标" : candidate.getName().getString(), format(lastSeen));
    }

    void recordSetup(int now) {
        if (!debug.recording()) return;
        var stack = bot.getMainHandItem();
        var gun = com.tacz.guns.api.item.IGun.getIGunOrNull(stack);
        trace(now, "bot_setup", gun == null ? "" : gun.getGunId(stack).toString(), anchor);
    }

    private static String format(Vec3 point) {
        return point == null ? "-" : String.format(Locale.ROOT, "%.0f %.0f %.0f", point.x, point.y, point.z);
    }

    private void trace(int now, String event, String reason, Vec3 point) {
        if (debug.recording()) debug.event(bot, profile, now, event, reason, point,
                candidate == null ? "" : candidate.getName().getString());
    }

    private record VisualMemory(double progress, int lostAt, int confirmAt) {}
}
