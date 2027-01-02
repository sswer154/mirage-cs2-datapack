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
    enum SquadOrder { HOLD, RETREAT, RESUME }
    enum SquadRole { ASSAULT, SUPPORT, LEADER, SNIPER }
    record Contact(LivingEntity target, Vec3 position, int observedAt) {}
    private Contact teamClue;
    private Vec3 teamApproach;
    private int nextTeamPath;
    private final InquiryRetry reportRetry = new InquiryRetry();
    private final InquiryRetry soundRetry = new InquiryRetry();

    private enum State { IDLE, PATROL, ROUTE, SPAWN_SEARCH, INVESTIGATE, AIM, ENGAGE, SEARCH, COVER, EVADE, FIRE_ESCAPE, RESUPPLY }

    private final TrainingBot bot;
    private final ServerLevel level;
    private final BotProfile profile;
    private final BotConfig.Tuning tuning;
    private Vec3 anchor;
    private final double weaponSight;
    private final java.util.function.BiConsumer<TrainingBot, Contact> reportContact;
    private final BotWork work;
    BotWork work() { return work; }
    private final BotDebug debug;
    private static final int VISUAL_MEMORY_TICKS = 130;
    private static final int ACQUISITION_CANDIDATES = 4;
    private final Map<UUID, VisualMemory> visualMemory = new HashMap<>();
    private int candidateCursor;
    private final BotIntel intel = new BotIntel();
    final BotCoordination danger = new BotCoordination();
    boolean assigned = true;
    private final BotActions actions = new BotActions();
    final AimState aimState = new AimState();
    private BotCoordination.Duty duty = BotCoordination.Duty.ENTRY;
    private int roleUntil;
    private final BotTask tasks = new BotTask();
    private final DangerZone zones = new DangerZone();
    private BotVision.Visibility visibilityState = BotVision.Visibility.UNKNOWN;

    private double routeCost(Vec3 from, Vec3 to, int now) {
        return danger.cost(from, to, now) + zones.cost(from, to, now);
    }
    private int activeUntil;
    private int lastSwitch = -100;

    void completedInquiry(BotBrain investigator, int now) {
        if (soundPoint == null || investigator.soundPoint == null || soundAt > investigator.soundAt
                || investigator.soundKind != soundKind || soundSource != investigator.soundSource
                || soundPoint.distanceToSqr(investigator.soundPoint) > 36) return;
        if (soundSource != null) intel.entry(soundSource).investigated = now;
        if (state == State.INVESTIGATE && soundApproach != null) stop();
        clearSound();
    }

    Vec3 inquiry(int now) {
        return soundPoint != null && now < expiresSound && candidate == null && bot.isAlive()
                && squadOrder == SquadOrder.RESUME && !dormant && !bot.committedTreatment()
                && now >= holdUntil && followsSound(now) && !bot.hasEffect(MobEffects.BLINDNESS)
                && inArea(soundPoint) ? soundPoint : null;
    }
    private int retargetCursor;
    private java.util.Random trialSteps;
    private BotSteps previewSteps;

    int stepJitter() {
        return (trialSteps == null ? java.util.concurrent.ThreadLocalRandom.current() : trialSteps).nextInt(4);
    }
    private static final int SEARCH_TICKS = 500;
    private final List<Vec3> patrol = new ArrayList<>();
    private final List<Vec3> route = new ArrayList<>();
    private final List<Vec3> cover = new ArrayList<>();
    private final List<Vec3> matchSpawns = new ArrayList<>();
    private final List<Vec3> enemySpawns = new ArrayList<>();
    private final Map<Vec3, Integer> blockedSpawns = new HashMap<>();
    private static final double SEARCHED_AREA_RADIUS_SQR = 10 * 10;
    private static final int SEARCHED_AREA_TTL = 320;
    private final Map<Vec3, Integer> searchedSpawns = new HashMap<>();
    private List<TrainingBot> teamPeers = List.of();
    private Vec3 laneWaypoint;
    private int laneUntil;
    private Vec3 flankWaypoint;
    private int flankUntil;
    private Vec3 flankOrigin;
    private boolean pendingFlank;
    private enum SpawnGoal { HOTSPOT, LEAVE_SPAWN, NEARBY_DEATH, OWN_DEATH, LAST_KILLER, MAP_SPAWN }
    private static final double SPAWN_RADIUS_SQUARED = 48 * 48;
    private DeathmatchTactics.WeaponStyle weaponStyle = DeathmatchTactics.WeaponStyle.RIFLE;
    private DeathmatchTactics.Tier dmTier = DeathmatchTactics.tier(BotProfile.NORMAL);
    private final java.util.ArrayDeque<Vec3> dmRecentOwnDeaths = new java.util.ArrayDeque<>(4);
    private final java.util.Random dmRng = new java.util.Random();
    private int dmGrenadesUsed;
    private int dmNextGrenadeAt;
    private int dmStopUntil;
    private int dmNextStopCheck;
    private Vec3 dmCornerAim;
    private Vec3 lastDeathPoint;
    private Vec3 nearbyDeathPoint;
    private int deathExpires;
    boolean deathAssigned;
    private Vec3 handledDeath;
    private int handledUntil;
    private Vec3 lastKillerPoint;
    private boolean leftSpawn;
    private int nextSpawnExit;
    private SpawnGoal spawnGoalKind;
    private Vec3 spawnGoal;
    private Vec3 spawnStep;
    private Vec3 detourDirection;
    private int nextSpawnIndex = -1;
    private int nextEnemySpawnIndex = -1;
    private final BotProgress pursuitProgress = new BotProgress();
    private final BotProgress spawnProgress = new BotProgress();
    private final BotProgress patrolProgress = new BotProgress();
    private final BotProgress routeProgress = new BotProgress();
    private final Map<Vec3, Integer> blockedWaypoints = new HashMap<>();
    private int nextSpawnStep;
    private Vec3 fireExit;
    private int nextFireSearch;
    private boolean configuredRoute;
    private static final int CLOSE_CONTACT = 12;
    private static final int SOUND_REDIRECT_TICKS = 40;
    private static final double SOUND_REDIRECT_CONFIDENCE = .65;
    private static final int SUPPRESSION_TICKS = 120;
    private static final int MAX_SUPPRESSION_SHOTS = 6;
    private net.minecraft.world.phys.AABB expeditionBounds;
    private RaidCrewStairs crewRoute;
    private List<net.minecraft.world.phys.AABB> roamExcluded = List.of();
    private boolean avoidRoamExcluded;
    private net.minecraft.world.phys.AABB raidApproachLimit;
    private boolean reachedRoute;
    private State state = State.IDLE;
    private LivingEntity candidate;
    private LivingEntity rememberedTarget;
    private Vec3 lastSeen;
    private Vec3 observedVelocity = Vec3.ZERO;
    private final List<Vec3> visitedSearchPoints = new ArrayList<>();
    private Vec3 searchPoint;
    private int nextSearchPoint;
    private boolean reachedLastSeen;
    private int nextReport;
    private int burstSize;
    private boolean plannedCombatMove;
    private Vec3 soundPoint;
    private LivingEntity soundSource;
    private Vec3 soundApproach;
    private int nextSoundApproach;
    private Vec3 destination;
    private final RaidRoute raidRoute = new RaidRoute();
    private double soundConfidence;
    private double soundAlert;
    private Vec3 lastGunshot;
    private LivingEntity gunshotSource;
    private int alertTick;
    private Cs2Ai.NoiseKind soundKind;
    private double quietAlert;
    private int quietTick;
    private Vec3 lastQuietSound;
    private LivingEntity quietSource;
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
    private boolean strafeLeft;
    private int zigUntil;
    private final BotSupply supplies;
    private net.minecraft.util.RandomSource trialRandom;
    private Long trialSeed;
    private String lastHoldReason = "";
    private int nextHoldTrace;
    private net.minecraft.nbt.CompoundTag customDifficulty = new net.minecraft.nbt.CompoundTag();

    void customDifficulty(net.minecraft.nbt.CompoundTag values) {
        customDifficulty = values.copy();
    }

    private double setting(BotDifficulty field, double standard) {
        return field.get(customDifficulty, standard);
    }
    private int nextShot;
    private int lastHostileShot;
    private int nextInactiveLog;
    private int recoveryEnds;
    private int patrolIndex;
    private int patrolDirection = 1;
    private boolean patrolReturns;
    private Vec3 patrolStep;
    private int nextPatrolStep;
    private boolean grenadeUsed;
    private double awareness;
    private int pressureUntil;
    private int allyContactUntil;
    private record PendingReport(Contact contact, int due, boolean advance, boolean flank, Vec3 frontOrigin, BotCoordination.Duty duty) {}
    private final List<PendingReport> reports = new ArrayList<>();
    private SquadRole squadRole = SquadRole.ASSAULT;
    private SquadOrder squadOrder = SquadOrder.RESUME;
    private Vec3 orderDestination;
    private int supportUntil;
    private int nextTeamAdvance;
    private int retreatReady;
    private Vec3 peek;
    private int peekRetry;
    private int nextBlindShot;
    private int lastMoveRequest = -100;
    private LivingEntity lastVisualTarget;
    private int lastVisualTick = -20;
    private Vec3 lastVisibleAim;
    private int shotsAtTarget;
    private boolean hardAim;
    private boolean trackingAim;
    private float aimYaw;
    private float aimPitch;
    private int suppressedContact = Integer.MIN_VALUE;
    private int suppressionEnds;
    private int suppressShots;
    private int suppressIndex;
    private List<Vec3> suppressPoints = List.of();
    private int reloadCoverAt;
    private int emptyMagazineSince = -1;
    private int holdUntil;
    private int shotsInBurst;
    private Vec3 pathProgress;
    private Vec3 stallAnchor;
    private int stallAnchorAt;
    private int wallSlideTicks;
    private Vec3 escapeStep;
    private int escapeUntil;
    private int nextEscape;
    private Vec3 retreat;
    private int progressAt;
    private Vec3 activePathRequest;
    private Vec3 rejectedGoal;
    private int retryGoalAt;
    private int firstStall;
    private int pathFailures;
    private CoverPosition heldCover;
    private int coverCheckedAt;
    private int coverReservedUntil;
    private final Map<BlockPos, Integer> exposedCover = new HashMap<>();
    private int hitPenaltyUntil;
    private float hitOffset;
    private int panicUntil;
    private Vec3 wander;
    private int nextWander;
    private int lastRecordedSound;
    private Cs2Ai.NoiseKind recordedSoundKind;

    BotBrain(TrainingBot bot, BotProfile profile, double weaponSight,
             java.util.function.BiConsumer<TrainingBot, Contact> reportContact, BotWork work, BotDebug debug) {
        this.bot = bot;
        level = (ServerLevel) bot.level();
        this.profile = profile;
        tuning = BotConfig.tuning(profile);
        anchor = bot.position();
        this.reportContact = reportContact;
        this.weaponSight = weaponSight;
        this.work = work;
        supplies = new BotSupply(this, bot, level);
        this.debug = debug;
        dmTier = DeathmatchTactics.tier(profile);
        dmRng.setSeed(bot.getId() * 31L ^ level.random.nextLong());
    }

    void reanchor(Vec3 spawn, int now) {
        anchor = spawn;
        trace(now, "spawn_adjusted", "standable_nearby", spawn);
    }

    void setTrialSeed(long seed, int now) {
        trialSeed = seed;
        previewSteps = new BotSteps(bot);
        trialSteps = new java.util.Random(seed ^ 0x6a09e667f3bcc909L);
        trialRandom = net.minecraft.util.RandomSource.create(seed);
        bot.getRandom().setSeed(seed);
        trace(now, "trial_seed", Long.toString(seed), bot.position());
    }

    private net.minecraft.util.RandomSource random() {
        return trialRandom != null ? trialRandom : bot.getRandom();
    }

    void setPatrolReturns(boolean value) {
        patrolReturns = value;
    }

    private void advancePatrol() {
        patrolStep = null;
        if (patrol.size() <= 1) return;
        if (patrolReturns) {
            if (patrolIndex == patrol.size() - 1) patrolDirection = -1;
            else if (patrolIndex == 0) patrolDirection = 1;
            patrolIndex += patrolDirection;
        } else {
            patrolIndex = (patrolIndex + 1) % patrol.size();
            if (patrol.size() > 2 && bot.mode == TrainingBot.Mode.EXPEDITION) {
                int now = level.getServer().getTickCount();
                int alternate = (patrolIndex + 1) % patrol.size();
                if (routeCost(bot.position(), patrol.get(patrolIndex), now)
                        > routeCost(bot.position(), patrol.get(alternate), now) + 2
                        && work.canPath() && walkable(patrol.get(alternate))) patrolIndex = alternate;
            }
        }
    }

    List<Vec3> raidCover() { return cover; }

    boolean addPoint(Vec3 point, boolean isCover) {
        List<Vec3> points = isCover ? cover : patrol;
        BlockPos floor = BlockPos.containing(point).below();
        if (points.size() >= 12 || points.contains(point) || !inArea(point) || !level.hasChunkAt(floor)
                || !BotNavigation.hasFooting(level, point)
                || !level.noCollision(bot, bot.getBoundingBox().move(point.subtract(bot.position())))) return false;
        points.add(point);
        return true;
    }

    void setExpeditionBounds(net.minecraft.world.phys.AABB bounds) {
        expeditionBounds = bounds;
    }

    net.minecraft.world.phys.AABB expeditionBounds() { return expeditionBounds; }

    boolean withinExpeditionBounds(Vec3 point) {
        return expeditionBounds == null || expeditionBounds.contains(point);
    }

    void setWeaponStyle(DeathmatchTactics.WeaponStyle style) {
        if (style != null) this.weaponStyle = style;
    }

    private boolean isProtectedTarget(LivingEntity entity) {
        return entity != null && entity.getTags().contains(DeathmatchTactics.PROTECTED_TAG);
    }

    boolean allowsSidearmSwap() {
        return !pvpActive() || dmTier.sidearmSwapEnabled();
    }

    void setRaidApproachLimit(net.minecraft.world.phys.AABB area) {
        raidApproachLimit = area;
    }

    // Movement only. The player detection boundary and the right to return fire stay unchanged.
    private TerminalRoutes.Post terminalPost;

    void terminalPost(TerminalRoutes.Post post) { terminalPost = post; }
    TerminalRoutes.Post terminalPost() { return terminalPost; }

    boolean blocksRaidApproach(Vec3 point) {
        return point != null && (raidApproachLimit != null && raidApproachLimit.contains(point)
                || terminalPost != null && terminalPost.blocks(point.x, point.y, point.z));
    }

    void setRoamExcluded(List<net.minecraft.world.phys.AABB> areas) {
        roamExcluded = areas == null ? List.of() : List.copyOf(areas);
    }

    boolean inRoamExcluded(Vec3 point) {
        return point != null && containsAny(roamExcluded, point.x, point.y, point.z);
    }

    boolean inRoamExcluded(int x, int y, int z) {
        return containsAny(roamExcluded, x + .5, y, z + .5);
    }

    private static boolean containsAny(List<net.minecraft.world.phys.AABB> areas, double x, double y, double z) {
        for (var area : areas) if (area.contains(x, y, z)) return true;
        return false;
    }

    private boolean strictRoamExclusion() {
        return avoidRoamExcluded && !roamExcluded.isEmpty() && !inRoamExcluded(bot.position());
    }

    boolean roamBlocksDoor(BlockPos pos) {
        return blocksRaidApproach(pos.getBottomCenter())
                || strictRoamExclusion() && inRoamExcluded(pos.getX(), pos.getY(), pos.getZ());
    }

    void clearRoamAvoidance() {
        if (avoidRoamExcluded) {
            avoidRoamExcluded = false;
            raidRoute.reset();
        }
    }

    void crewRoute(RaidCrewStairs route) {
        if (crewRoute == route) return;
        // Discard any cached path into the lower deck when a lead expires or roles change.
        if (crewRoute != null && !bot.getNavigation().isDone()) stop();
        crewRoute = route;
        raidRoute.reset();
    }

    boolean insideRaidNode(int x, int y, int z) {
        if (terminalPost != null && terminalPost.blocks(x + .5, y, z + .5)) return false;
        if (expeditionBounds != null && !expeditionBounds.contains(x + .5, y, z + .5)
                && (crewRoute == null || !crewRoute.contains(x + .5, y, z + .5))) return false;
        // A pushed unit must be able to path back out. Destinations inside are always forbidden.
        if (raidApproachLimit != null && raidApproachLimit.contains(x + .5, y, z + .5)
                && !raidApproachLimit.contains(bot.position())) return false;
        return !(strictRoamExclusion() && inRoamExcluded(x, y, z));
    }

    boolean inArea(Vec3 point) {
        if (blocksRaidApproach(point)) return false;
        if (state == State.FIRE_ESCAPE && point.distanceToSqr(bot.position()) <= 12 * 12) return true;
        if (expeditionBounds != null) return expeditionBounds.contains(point)
                || crewRoute != null && crewRoute.contains(point);
        if (bot.mode == TrainingBot.Mode.DEATHMATCH
                && (state == State.SPAWN_SEARCH && spawnGoal != null && point.distanceToSqr(spawnGoal) <= 8 * 8
                || point.distanceToSqr(bot.position()) <= 26 * 26)) return true;
        if (point.distanceToSqr(anchor) <= SPAWN_RADIUS_SQUARED) return true;
        if (bot.mode == TrainingBot.Mode.DEATHMATCH && lastSeen != null
                && point.distanceToSqr(anchor) <= 160 * 160
                && (point.distanceToSqr(lastSeen) <= 20 * 20 || point.distanceToSqr(bot.position()) <= 26 * 26)) return true;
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
        if (kind.equals("spawn") || kind.equals("enemy_spawn") || kind.equals("last_killer") || kind.equals("last_death")) {
            if (bot.mode != TrainingBot.Mode.DEATHMATCH
                    || !level.getWorldBorder().isWithinBounds(BlockPos.containing(point))) return false;
            if (kind.equals("last_death")) {
                lastDeathPoint = point;
                if (dmRecentOwnDeaths.size() >= 4) dmRecentOwnDeaths.removeFirst();
                dmRecentOwnDeaths.addLast(point);
                return true;
            }
            if (kind.equals("last_killer")) {
                lastKillerPoint = point;
                return true;
            }
            var points = kind.equals("enemy_spawn") ? enemySpawns : matchSpawns;
            return !points.contains(point) && points.add(point);
        }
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

    void hearBotDeath(Vec3 point, int now) {
        if (handledDeath != null && now < handledUntil && handledDeath.distanceToSqr(point) <= 16) return;
        if (nearbyDeathPoint != null && now < deathExpires
                && (deathAssigned || nearbyDeathPoint.distanceToSqr(point) <= 16)) return;
        clearSearchedNear(point);
        nearbyDeathPoint = point;
        deathExpires = now + 160;
        deathAssigned = false;
    }

    Vec3 deathInquiry(int now) {
        if (now >= deathExpires) nearbyDeathPoint = null;
        return nearbyDeathPoint != null && lastDeathPoint == null && candidate == null && lastSeen == null
                && squadOrder == SquadOrder.RESUME && !dormant && bot.isAlive() && !bot.isNoAi()
                && !bot.committedTreatment() && !bot.hasEffect(MobEffects.BLINDNESS)
                ? nearbyDeathPoint : null;
    }

    private void retireDeath(Vec3 point, int now) {
        if (nearbyDeathPoint == null || nearbyDeathPoint.distanceToSqr(point) > 16) return;
        handledDeath = nearbyDeathPoint;
        handledUntil = now + 60;
        nearbyDeathPoint = null;
        deathAssigned = false;
    }

    private boolean pvpActive() {
        return bot.mode == TrainingBot.Mode.DEATHMATCH;
    }

    private boolean teamDeathmatch() {
        return bot.mode == TrainingBot.Mode.DEATHMATCH && bot.getTeam() != null;
    }

    void setTeamPeers(List<TrainingBot> peers) {
        teamPeers = peers == null ? List.of() : peers;
    }

    Vec3 activeLaneWaypoint(int now) {
        return laneWaypoint != null && now < laneUntil ? laneWaypoint : null;
    }

    Vec3 activeFlankWaypoint(int now) {
        return flankWaypoint != null && now < flankUntil ? flankWaypoint : null;
    }

    Vec3 doorTarget(int now) {
        if (dormant || squadOrder != SquadOrder.RESUME || now < holdUntil || now < supportUntil
                || bot.committedTreatment() || bot.hasEffect(MobEffects.BLINDNESS)) return null;
        if (state != State.SEARCH && state != State.AIM && state != State.ENGAGE) return null;
        if (lastSeen != null && now < pursuitUntil) return reachedLastSeen ? searchPoint : lastSeen;
        if (teamClue == null || now - teamClue.observedAt() >= 120 || unavailable(teamClue.target())) return null;
        Vec3 flank = activeFlankWaypoint(now);
        return flank != null ? flank : teamClue.position();
    }

    boolean isFlanking(int now) {
        return (flankWaypoint != null || pendingFlank) && now < flankUntil && teamClue != null;
    }

    private boolean recentlySearched(Vec3 point, int now) {
        for (var entry : searchedSpawns.entrySet()) {
            if (now < entry.getValue() && entry.getKey().distanceToSqr(point) <= SEARCHED_AREA_RADIUS_SQR) return true;
        }
        return false;
    }

    private void markSearchedArea(Vec3 point, int now) {
        if (point == null) return;
        searchedSpawns.entrySet().removeIf(entry -> now >= entry.getValue() || entry.getKey().distanceToSqr(point) <= 16);
        searchedSpawns.put(point, now + SEARCHED_AREA_TTL);
    }

    private void clearSearchedNear(Vec3 point) {
        if (point == null || searchedSpawns.isEmpty()) return;
        searchedSpawns.keySet().removeIf(area -> area.distanceToSqr(point) <= 14 * 14);
    }

    private void clearFlank() {
        flankWaypoint = null;
        flankOrigin = null;
        pendingFlank = false;
        flankUntil = 0;
    }

    private double alertAt(int now) {
        return Math.max(0, soundAlert - (now - alertTick) * .007);
    }

    int hearingDelay(int priority) {
        int delay = switch (state) {
            case AIM, ENGAGE, COVER -> 2;
            case SEARCH, INVESTIGATE, EVADE, FIRE_ESCAPE -> 3;
            default -> 4;
        };
        return Math.max(1, delay - priority);
    }

    private int soundAt = Integer.MIN_VALUE;

    void hear(Vec3 origin, double range, Cs2Ai.NoiseKind kind, LivingEntity source, int now,
              int emitted, Vec3 eye, double distance) {
        hear(origin, range, kind, source, now, emitted, eye, distance, BotHearing.facing(bot.getLookAngle(), origin.subtract(eye)));
    }

    void hear(Vec3 origin, double range, Cs2Ai.NoiseKind kind, LivingEntity source, int now,
              int emitted, Vec3 eye, double distance, double facing) {
        if (bot.raid != null) {
            bot.raid.heard(source, origin, kind, now, emitted);
            return;
        }
        if (alreadySeen(source, emitted)) return;
        boolean gunshot = kind == Cs2Ai.NoiseKind.SHOT || kind == Cs2Ai.NoiseKind.QUIET_SHOT;
        boolean quiet = kind == Cs2Ai.NoiseKind.DOOR || kind == Cs2Ai.NoiseKind.RELOAD;
        boolean blast = kind == Cs2Ai.NoiseKind.EXPLOSION || kind == Cs2Ai.NoiseKind.VANILLA_EXPLOSION;
        boolean blocked = !blast && (!knownChunks(eye, origin) || !blocksClear(eye, origin));
        double confidence = 1 - distance / range;
        if (kind.footstep())
            confidence *= facing;
        if (blocked) confidence *= quiet ? .45 : .65;
        if (!blast && Math.abs(origin.y - eye.y) > 3) confidence *= quiet ? .55 : .75;
        double error = .8 + distance * (blocked ? .16 : .09);
        double angle = random().nextDouble() * Math.TAU;
        Vec3 estimate = origin.add(Math.cos(angle) * error, kind.footstep() ? -.12 : 0, Math.sin(angle) * error);
        if (gunshot && (lastGunshot == null || emitted >= lastHostileShot)) {
            lastHostileShot = emitted;
            soundAlert = alertAt(now);
            if (lastGunshot != null && lastGunshot.distanceToSqr(origin) > 100) soundAlert *= .35;
            soundAlert = Math.min(1, soundAlert + confidence * (blocked ? .44 : .62) * (range < 30 ? .66 : 1));
            lastGunshot = estimate;
            gunshotSource = source;
            alertTick = now;
        }
        if (quiet && (lastQuietSound == null || emitted >= quietTick)) {
            quietAlert = lastQuietSound != null && lastQuietSound.distanceToSqr(origin) < 16
                    ? Math.max(0, quietAlert - (emitted - quietTick) * .01) : 0;
            quietAlert = Math.min(1, quietAlert + confidence * (kind == Cs2Ai.NoiseKind.RELOAD ? .54 : .46));
            lastQuietSound = estimate;
            quietSource = source;
            quietTick = emitted;
        }
        double priority = quiet ? confidence * .65 : confidence + (gunshot ? .25 : 0);
        if (now < wakeAt) nextSense = now;
        activeUntil = Math.max(activeUntil, now + 30);
        intel.note(source, BotIntel.Kind.SOUND, estimate, priority, emitted, gunshot ? 220 : kind.footstep() ? 120 : 45);
        if (soundPoint != null && emitted < soundAt) return;
        if (now < expiresSound && priority + .12 < soundConfidence * (expiresSound - now) / (expiresSound - soundAt)) return;
        if (soundSource != source || soundKind != kind || soundPoint == null || now >= expiresSound) {
            soundRetry.reset();
        }
        soundPoint = estimate;
        clearSearchedNear(estimate);
        soundAt = emitted;
        soundSource = source;
        soundApproach = null;
        nextSoundApproach = now;
        expiresSound = emitted + (gunshot ? 220 : kind.footstep() ? 120 : 45);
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
        activeUntil = now + 40;
        intel.note(attacker, BotIntel.Kind.HIT, bot.position(), 1, now, 80);
        recentAttacker = attacker;
        attackerUntil = now + 45;
        nextRetarget = now;
        cancelGrenade(now);
        if (candidate == null) {
            remember(direction, attacker, now);
        }
        alertTeam(direction, attacker, now);
        boolean closeThreat = attacker != null && closeContact(attacker);
        int suppression = closeThreat ? Math.max(2, 10 - profile.ordinal() * 3) : 15;
        recoveryEnds = now + suppression;
        if (heldCover != null && bot.distanceToSqr(heldCover.hide()) < 2.5) {
            exposedCover.put(BlockPos.containing(heldCover.hide()), now + 90);
            heldCover = null;
        }
        retreat = null;
        plannedCombatMove = false;
        pressureUntil = now + tuning.recovery().get() + 30;
        // 仍保留受击后的散布，但近距离还击不叠加整段远距离压制。
        hitPenaltyUntil = now + suppression;
        hitOffset = 4.0f + random().nextFloat() * 14.0f;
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

    void setSquadRole(SquadRole role) {
        squadRole = role;
    }

    SquadRole squadRole() {
        return squadRole;
    }

    void receiveContact(Contact contact, int now, boolean advance) {
        receiveContact(contact, now, advance, false, null);
    }

    void receiveContact(Contact contact, int now, boolean advance, boolean flank, Vec3 frontOrigin) {
        receiveContact(contact, now, advance, flank, frontOrigin,
                flank ? BotCoordination.Duty.FLANK : BotCoordination.Duty.ENTRY);
    }

    void receiveContact(Contact contact, int now, boolean advance, boolean flank, Vec3 frontOrigin, BotCoordination.Duty assignment) {
        // Coalesce only the same life. Keep the first deadline so repeated reports cannot starve delivery.
        for (int i = 0; i < reports.size(); i++) {
            var prior = reports.get(i);
            if (prior.contact().target() != contact.target()) continue;
            if (contact.observedAt() >= prior.contact().observedAt()) {
                reports.set(i, new PendingReport(contact, prior.due(), advance,
                        flank, frontOrigin != null ? frontOrigin : prior.frontOrigin(), assignment));
            }
            return;
        }
        reports.add(new PendingReport(contact, now + 8, advance, flank, frontOrigin, assignment));
    }

    void setSquadOrder(SquadOrder order, int now) {
        squadOrder = order;
        orderDestination = null;
        if (order != SquadOrder.RESUME) {
            roleUntil = supportUntil = zigUntil = 0;
            stop();
            laneWaypoint = null;
            clearFlank();
        }
        tasks.path = now;
        trace(now, "squad_order", order.name(), bot.position());
    }

    private void applyAllyContact(int now) {
        // One active investigation slot. Leave simultaneous reports queued for the next decision.
        while (!reports.isEmpty() && reports.getFirst().due() <= now) {
            var due = reports.removeFirst();
            var contact = due.contact();
            if (now - contact.observedAt() >= 120 || unavailable(contact.target())
                    || alreadySeen(contact.target(), contact.observedAt())) continue;
            if (teamDeathmatch() && now >= roleUntil && squadOrder == SquadOrder.RESUME) {
                duty = due.duty();
                roleUntil = now + 36;
                // Keep TDM teammates mobile to form dynamic crossfire angles instead of freezing in place.
                supportUntil = now;
            }
            acceptReport(contact, now, teamDeathmatch() ? duty == BotCoordination.Duty.ENTRY : due.advance(),
                    teamDeathmatch() ? duty == BotCoordination.Duty.FLANK : due.flank(), due.frontOrigin());
            return;
        }
    }

    private void acceptReport(Contact contact, int now, boolean advanceOnReport, boolean flank, Vec3 frontOrigin) {
        intel.note(contact.target(), BotIntel.Kind.REPORT, contact.position(), .7, contact.observedAt(), 120);
        Vec3 approximate = contact.position().add(random().nextDouble() - .5, 0, random().nextDouble() - .5);
        clearSearchedNear(approximate);
        if (teamClue == null || teamClue.target() != contact.target()) reportRetry.reset();
        teamClue = new Contact(contact.target(), approximate, contact.observedAt());
        teamApproach = null;
        if (flank && teamDeathmatch() && squadOrder == SquadOrder.RESUME && candidate == null) {
            int flankLimit = Math.max(1, teamPeers.size() / 2);
            if (BotCoordination.activeFlankers(bot, teamPeers, now) < flankLimit) {
                flankOrigin = frontOrigin;
                flankWaypoint = null;
                pendingFlank = true;
                flankUntil = now + 110;
            } else {
                clearFlank();
            }
        } else {
            clearFlank();
        }
        if (advanceOnReport && squadRole == SquadRole.ASSAULT) allyContactUntil = now + 45;
        else if (candidate == null && !teamDeathmatch() && (squadRole == SquadRole.SUPPORT || squadRole == SquadRole.SNIPER))
            supportUntil = now + 24;
        trace(now, "contact", "teammate", approximate);
    }

    private boolean investigateReport(int now) {
        if (teamClue == null) return false;
        Vec3 point = teamClue.position();
        if (bot.distanceToSqr(point) < 4) {
            teamClue = null;
            teamApproach = null;
            clearFlank();
            return false;
        }
        double confidence = .85 * (1 - (now - teamClue.observedAt()) / 120.0);
        if (soundPoint != null && now < expiresSound && soundAt > teamClue.observedAt()
                && soundConfidence > confidence && followsSound(now)) return false;
        if (teamDeathmatch() && now < roleUntil && duty == BotCoordination.Duty.SUPPORT) {
            Vec3 behind = bot.position().subtract(point).multiply(1, 0, 1).normalize();
            if (bot.distanceToSqr(point) > 36) point = point.add(behind.scale(4));
        }
        if (now < supportUntil) {
            stop();
        } else {
            if (pendingFlank && flankWaypoint == null && now < flankUntil && work.canPath()) {
                pendingFlank = false;
                flankWaypoint = pickFlankWaypoint(point, flankOrigin, now);
                if (flankWaypoint != null) {
                    teamApproach = null;
                    nextTeamPath = now;
                    trace(now, "flank_selected", "side_approach", flankWaypoint);
                }
            }
            if (flankWaypoint != null && (now >= flankUntil || reached(flankWaypoint, 9.0)
                    || wasRejected(flankWaypoint, now) || bot.distanceToSqr(point) <= 36)) {
                clearFlank();
                teamApproach = null;
                nextTeamPath = now;
            }
            Vec3 goal = flankWaypoint != null ? flankWaypoint : point;
            if (now >= nextTeamPath && work.canPath()) {
                nextTeamPath = now + 12;
                teamApproach = approachMemory(goal, now, pvpActive());
                if (teamApproach == null && flankWaypoint != null && work.canPath()) {
                    clearFlank();
                    teamApproach = approachMemory(point, now, pvpActive());
                }
                if (teamApproach != null) reportRetry.reset();
                else if (pvpActive() && reportRetry.failed(teamClue.position(), !work.canPath())) {
                    trace(now, "abandoned", "report_unreachable", teamClue.position());
                    teamClue = null;
                    clearFlank();
                    return false;
                }
            }
            if (pvpActive() && (teamApproach == null || wasRejected(teamApproach, now)
                    || reached(teamApproach, 1.35))) return false;
        }
        actions.change(BotActions.Layer.SEARCH, flankWaypoint != null ? "侧翼包抄" : "队友通报", now);
        state = State.SEARCH;
        if (now >= supportUntil && teamApproach != null) moveAndWatch(teamApproach, now);
        turnToward((flankWaypoint != null && bot.distanceToSqr(point) > 144 ? flankWaypoint : point).add(0, 1.2, 0));
        return true;
    }

    private void alertTeam(Vec3 point, LivingEntity target, int now) {
        if (now - nextReport < 0) return;
        nextReport = now + (squadRole == SquadRole.LEADER ? 24 : 40);
        reportContact.accept(bot, new Contact(target, point, now));
    }

    private void remember(Vec3 point, LivingEntity target, int now) {
        rememberedTarget = target;
        observedVelocity = Vec3.ZERO;
        rememberContact(point, now);
    }

    private boolean alreadySeen(LivingEntity source, int emitted) {
        if (source == null) return false;
        if (source == lastVisualTarget && emitted <= lastVisualTick) return true;
        var memory = visualMemory.get(source.getUUID());
        return memory != null && memory.target() == source && emitted <= memory.observedAt();
    }

    private void rememberVisual(LivingEntity target, int now) {
        intel.note(target, BotIntel.Kind.VISUAL, target.position(), exposure, now, SEARCH_TICKS);
        clearSearchedNear(target.position());
        lastVisualTarget = target;
        lastVisualTick = now;
        if (soundSource == target) clearSound();
        if (teamClue != null && teamClue.target() == target) {
            teamClue = null;
            teamApproach = null;
            clearFlank();
        }
        rememberedTarget = target;
        Vec3 movement = target.getKnownMovement();
        observedVelocity = new Vec3(movement.x, 0, movement.z);
        rememberContact(target.position(), now);
    }

    private void saveVisualMemory(LivingEntity target, int now) {
        if (target == rememberedTarget && lastSeen != null && now < pursuitUntil) {
            if (visualMemory.size() >= 24 && !visualMemory.containsKey(target.getUUID())) {
                visualMemory.values().stream().min(Comparator.comparingInt(VisualMemory::observedAt))
                        .ifPresent(old -> visualMemory.remove(old.target().getUUID()));
            }
            visualMemory.put(target.getUUID(), new VisualMemory(target, lastSeen, observedVelocity, contactAt,
                    awareness));
        }
    }

    private void rememberContact(Vec3 point, int now) {
        var offset = point.subtract(anchor);
        if (expeditionBounds != null) lastSeen = inArea(point) ? point : anchor;
        else if (bot.mode == TrainingBot.Mode.DEATHMATCH && offset.lengthSqr() <= 160 * 160
                || !route.isEmpty() || inArea(point)) lastSeen = point;
        else lastSeen = anchor.add(offset.normalize().scale(47));
        contactAt = now;
        pursuitUntil = now + SEARCH_TICKS;
        searchUntil = 0;
        pursuitStep = null;
        searchPoint = null;
        reachedLastSeen = false;
        visitedSearchPoints.clear();
        pursuitProgress.clear();
        nextSearchPoint = now;
    }

    void flash(Vec3 origin, double range, double holdSeconds) {
        Vec3 eye = bot.getEyePosition();
        double distance = eye.distanceTo(origin);
        if (distance >= range || !canSee(eye, origin)) return;
        if (bot.raid != null) {
            bot.raid.interrupt();
            if (bot.raidMatch != null) bot.raid.tactics.flashed(origin, level.getServer().getTickCount());
        }
        double angle = Math.max(0, bot.getLookAngle().dot(origin.subtract(eye).normalize()));
        double power = (1 - distance / range) * Math.max(0.03, angle * angle);
        bot.addEffect(new MobEffectInstance(MobEffects.BLINDNESS,
                Math.max(4, (int) Math.round(holdSeconds * 20 * power)), 0));
        int now = level.getServer().getTickCount();
        cancelGrenade(now);
        if (candidate != null) {
            saveVisualMemory(candidate, now);
            trace(now, "lost", "flash", lastSeen);
        }
        resetTracking();
        nextSense = now;
    }

    private void resetTracking() {
        candidate = null;
        trackingAim = false;
        lastVisibleAim = null;
        sampledTarget = null;
        peek = null;
        confirmAt = 0;
        awareness = 0;
        shotsAtTarget = shotsInBurst = burstSize = 0;
    }

    private void blindFire(int now) {
        state = State.COVER;
        resetTracking();
        bot.cancelMedical(now);
        bot.cancelBackpackUse();
        if (bot.reloadIfNeeded(now, bot.emptyMagazine()) && bot.isReloading()) {
            stop();
            return;
        }

        Vec3 direction = lastGunshot != null && lastHostileShot > lastVisualTick && now - lastHostileShot <= 40
                ? lastGunshot : lastSeen != null && now - lastVisualTick <= 40 ? lastSeen.add(0, 1.2, 0) : null;
        if (direction == null || now < nextBlindShot || now < nextShot || now < hitPenaltyUntil) return;
        if (!turnToward(direction)) return;
        nextBlindShot = now + 7 + random().nextInt(5);
        Vec3 origin = bot.getEyePosition();
        double distance = origin.distanceTo(direction);
        if (distance < 1 || !blocksClear(origin, direction)) return;

        float pitch = bot.getXRot() + scatter(13);
        float yaw = bot.getYRot() + scatter(13);
        Vec3 end = origin.add(Vec3.directionFromRotation(pitch, yaw).scale(distance));
        if (blocksClear(origin, end) && !allyInFiringLine(pitch, yaw, Math.max(distance + 1, 48))
                && bot.shootAt(pitch, yaw, now)) {
            trace(now, "blind_fire", "last_known_contact", direction);
        }
    }

    private boolean dormant;

    void release() {
        intel.clear();
        danger.clear();
        zones.clear();
        tasks.reset();
        aimState.track(null, 0);
        roleUntil = 0;
        stop();
        resetTracking();
        reports.clear();
        visualMemory.clear();
        clearSound();
        rememberedTarget = lastVisualTarget = recentAttacker = gunshotSource = quietSource = null;
        previewSteps = null;
        teamClue = null;
        clearFlank();
        laneWaypoint = null;
        laneUntil = 0;
        searchedSpawns.clear();
        teamPeers = List.of();
        supplies.cancel();
        grenadeWindup = null;
        grenadeThreat = null;
        dmCornerAim = null;
        dmStopUntil = 0;
        dmGrenadesUsed = 0;
        dmRecentOwnDeaths.clear();
        bot.setDmCrouchUntil(0);
        patrol.clear();
        cover.clear();
    }

    void sampleTrialSteps(int now) {
        if (previewSteps != null) previewSteps.sample(now, action -> trace(now, "trial_step", action.name(), bot.position()));
    }

    void simulatePatrol(int now) {
        sampleTrialSteps(now);
        if (!policyTask(now) && !patrol.isEmpty()) followPatrol(now);
    }

    void reportInactiveChunk(int now) {
        if (!dormant) {
            dormant = true;
            zones.clear();
            tasks.reset();
            aimState.track(null, now);
            roleUntil = supportUntil = zigUntil = 0;
            grenadeThreat = null;
            escape = null;
            stop();
            resetTracking();
            cancelGrenade(now);
            bot.cancelMedical(now);
            bot.cancelBackpackUse();
            reports.clear();
            clearSound();
            pursuitProgress.clear();
            spawnProgress.clear();
            routeProgress.clear();
            patrolProgress.clear();
            laneWaypoint = null;
            clearFlank();
        }
        if (now < nextInactiveLog || !debug.recording()) return;
        nextInactiveLog = now + 100;
        trace(now, "inactive_chunk", "outside_entity_tick_range", bot.position());
    }

    void tick(int now) {
        if (dormant) {
            dormant = false;
            nextSense = tasks.path = now;
            pruneMemory(now);
            patrolProgress.clear();
        }
        if (Math.floorMod(now + bot.getId(), 16) == 0) pruneMemory(now);
        sampledTarget = null;
        visibilityState = BotVision.Visibility.UNKNOWN;
        if (teamClue != null && (now - teamClue.observedAt() >= 120 || unavailable(teamClue.target()))) {
            teamClue = null;
            teamApproach = null;
            clearFlank();
        }
        if (soundPoint != null && now >= expiresSound) clearSound();
        // Keep sensing, entity movement and emergency checks independent of spectator movement.
        zones.observe(level, bot.position(), now);
        State previous = state;
        decide(now);
        aimState.track(candidate, now);
        if (candidate == null || lastVisualTick != now) actions.leaveClose();
        bot.updatePosture(now);
        boolean moving = !bot.getNavigation().isDone();
        boolean combat = candidate != null && lastVisualTick == now && (state == State.AIM || state == State.ENGAGE);
        boolean evade = state == State.FIRE_ESCAPE || state == State.EVADE;
        dmCornerAim = null;
        if (pvpActive() && candidate == null && moving && dmTier.preAimEnabled()) {
            var activePath = bot.getNavigation().getPath();
            if (activePath != null && !activePath.isDone()) {
                int start = activePath.getNextNodeIndex();
                int end = Math.min(activePath.getNodeCount(), start + 6);
                if (end - start >= 3) {
                    var nodes = new ArrayList<Vec3>(end - start);
                    for (int idx = start; idx < end; idx++) {
                        nodes.add(BotNavigation.landing(level, activePath.getNodePos(idx)));
                    }
                    dmCornerAim = DeathmatchTactics.detectCornerPreAim(nodes, bot.position(), bot.getEyeHeight());
                    if (dmCornerAim != null) turnToward(dmCornerAim);
                }
            }
        }
        bot.sprint(moving && dmCornerAim == null && (evade || candidate == null
                && (state == State.SPAWN_SEARCH || state == State.ROUTE || state == State.PATROL
                || state == State.IDLE)), now);
        bot.aimWeapon(combat && !bot.isReloading(), now);
        if (moving) {
            // TaCZ owns weapon weight and ADS. The route multiplier only controls locomotion.
            double pace = evade ? 1.25 : combat ? 1.0 : setting(BotDifficulty.SPEED, .95);
            bot.getNavigation().setSpeedModifier(pace * bot.postureMovement(now));
        }
        if (debug.recording() && previous != state) {
            String reason = switch (state) {
                case AIM -> "visible_unconfirmed";
                case ENGAGE -> "visual_contact";
                case SEARCH -> lastSeen == null ? "search_expired" : "last_known_contact";
                case INVESTIGATE -> soundKind == null ? "team" : "noise_" + soundKind.name().toLowerCase(Locale.ROOT);
                case EVADE -> "grenade";
                case FIRE_ESCAPE -> "fire_zone";
                case COVER -> retreat == null ? "recovery" : "selected_cover_or_flank";
                case PATROL -> "map_patrol";
                case ROUTE -> "route_waypoint";
                case SPAWN_SEARCH -> spawnGoalKind == null ? "deathmatch_spawn" : spawnGoalKind.name().toLowerCase(Locale.ROOT);
                case IDLE -> "no_contact";
                case RESUPPLY -> "needed_item";
            };
            trace(now, state.name().toLowerCase(Locale.ROOT), reason,
                    state == State.INVESTIGATE ? soundPoint : state == State.COVER ? retreat
                            : state == State.SPAWN_SEARCH ? spawnGoal : lastSeen);
        }
    }

    private void decide(int now) {
        clearDeadTargets(now);
        applyAllyContact(now);
        bot.updateMagazine(now);
        if (emergency(now)) return;
        if (command(now)) return;
        if (now < tasks.decision && bot.getNavigation().isDone() && grenadeWindup == null && !pvpActive() && state == State.IDLE && candidate == null
                && lastSeen == null && teamClue == null && soundPoint == null && reports.isEmpty()
                && now < nextSense && now >= activeUntil && squadOrder == SquadOrder.RESUME
                && !bot.committedTreatment() && !bot.hasEffect(MobEffects.BLINDNESS)) return;
        tasks.decision = now + 1;
        if (combatOrUse(now)) return;
        idleOrSearch(now);
    }

    private boolean emergency(int now) {
        if (escapeFire(now)) {
            actions.change(BotActions.Layer.EMERGENCY, "避火", now);
            cancelGrenade(now);
            bot.cancelMedical(now);
            bot.cancelBackpackUse();
            return true;
        }
        if (evadeGrenade(now)) {
            actions.change(BotActions.Layer.EMERGENCY, "避险", now);
            bot.cancelMedical(now);
            bot.cancelBackpackUse();
            return true;
        }
        return false;
    }

    private boolean command(int now) {
        if (squadOrder != SquadOrder.RETREAT) return false;
        supplies.cancel();
        actions.change(BotActions.Layer.ORDER, "撤回", now);
        cancelGrenade(now);
        bot.cancelMedical(now);
        bot.cancelBackpackUse();
        state = State.COVER;
        if (orderDestination == null) orderDestination = lastSeen == null ? anchor : selectCover(lastSeen);
        if (orderDestination == null) orderDestination = anchor;
        moveAndWatch(orderDestination, now);
        if (lastSeen != null) turnToward(lastSeen.add(0, 1.2, 0));
        return true;
    }

    private boolean combatOrUse(int now) {
        if (bot.hasEffect(MobEffects.BLINDNESS)) {
            actions.change(BotActions.Layer.EMERGENCY, "致盲", now);
            blindFire(now);
            return true;
        }
        if (advanceGrenade(now)) {
            actions.change(BotActions.Layer.COMBAT, "投掷动作", now);
            bot.cancelBackpackUse();
            return true;
        }
        if (candidate == null && now < wakeAt && now < nextSense && now >= activeUntil
                && level.players().stream().anyMatch(p -> p.isAlive() && !p.isSpectator() && bot.distanceToSqr(p) <= 144))
            wakeNear(now);
        if (candidate == null && tasks.senseDue(now, nextSense)) sense(now);
        else if (candidate != null && now >= nextRetarget) retarget(now);
        if (candidate != null && state == State.RESUPPLY) {
            supplies.cancel();
            stop();
        }
        boolean safeToUseItem = candidate == null && now >= pressureUntil && now >= hitPenaltyUntil;
        // A treatment already charged must finish exactly once. Uncommitted actions can yield.
        if (safeToUseItem && !bot.committedTreatment() && interruptSearch(now)) {
            bot.cancelMedical(now);
            bot.cancelBackpackUse();
            supplies.cancel();
            return true;
        }
        if (bot.tryMedical(now, safeToUseItem)) {
            actions.change(BotActions.Layer.SUPPLY, "治疗", now);
            bot.cancelBackpackUse();
            stop();
            return true;
        }
        if (bot.tryBackpackConsumable(now, safeToUseItem)) {
            actions.change(BotActions.Layer.SUPPLY, "使用物品", now);
            stop();
            return true;
        }
        if (candidate != null) {
            boolean valid = Cs2Ai.validTarget(bot, candidate, level);
            boolean inSightRange = valid && bot.distanceToSqr(candidate) <= sightRangeSquared();
            Vec3 point = inSightRange ? visiblePoint(candidate) : null;
            if (point != null) {
                if (lastVisibleAim != null && now - lastVisualTick > 1) {
                    double retained = retainedProgress(awareness, now - lastVisualTick);
                    confirmAt = Math.max(confirmAt, now + reactionDelay(confirmationTicks(candidate, now), retained));
                    awareness = retained;
                }
                actions.change(BotActions.Layer.COMBAT, "目击", now);
                supportUntil = 0;
                aimState.track(candidate, now);
                aimState.observed = point;
                lastVisibleAim = point;
                rememberVisual(candidate, now);
                awareness = Math.min(1, awareness + visibility(candidate) * (closeContact(candidate) ? .60 : .35));
                if (now < confirmAt || awareness < 0.7) {
                    state = State.AIM;
                    maintainCombatMovement(point, now);
                    turnAimToward(point);
                } else {
                    if (state == State.AIM) trace(now, "confirmed", "visual_threshold", point);
                    alertTeam(lastSeen, candidate, now);
                    engage(point, now);
                }
                return true;
            }
            if (valid && lastSeen != null && lastVisibleAim != null && now - lastVisualTick < VISUAL_MEMORY_TICKS) {
                awareness = Math.max(0, awareness - .006);
                if (state == State.COVER && holdOrPeek(now)) return true;
                if (interruptSearch(now)) return true;
                if (!bot.reloadIfNeeded(now, now - lastVisualTick >= 10) && now - lastVisualTick >= 4) {
                    suppress(now);
                }
                actions.change(BotActions.Layer.SEARCH, "失去视野", now);
                state = State.SEARCH;
                search(now);
                return true;
            }
            trace(now, "lost", bot.hasEffect(MobEffects.BLINDNESS) ? "blindness"
                    : !Cs2Ai.validTarget(bot, candidate, level) ? "invalid_target"
                    : bot.distanceToSqr(candidate) > sightRangeSquared() ? "out_of_range" : "occluded", lastSeen);
            if (valid) saveVisualMemory(candidate, now);
            if (lastSeen != null && !configuredRoute && random().nextDouble() < tuning.holdPosition().get()) {
                holdUntil = now + 35;
            }
            candidate = null;
            trackingAim = false;
            lastVisibleAim = null;
            peek = null;
            nextSense = now;
            awareness = 0;
            shotsInBurst = 0;
            burstSize = 0;
        }

        return false;
    }

    private void idleOrSearch(int now) {
        boolean safeToUseItem = now >= pressureUntil && now >= hitPenaltyUntil;
        if (pvpActive() && candidate == null && DeathmatchTactics.shouldSwitchBackToPrimary(
                bot.usingSidearm(), safeToUseItem, bot.emptyMagazine(), bot.ticksOnSidearm(now))) {
            bot.switchBackToPrimary(now);
        }
        bot.reloadIfNeeded(now, now - lastVisualTick >= 10 && now >= pressureUntil);
        if (squadOrder == SquadOrder.HOLD) {
            actions.change(BotActions.Layer.ORDER, "驻守", now);
            state = State.COVER;
            stop();
            if (lastSeen != null) turnToward(lastSeen.add(0, 1.2, 0));
            return;
        }
        if (lastSeen == null && safeToUseItem && (!BotPolicy.forBot(bot).enabled(bot.expeditionPhase) || BotPolicy.forBot(bot).collect()) && supplies.seek(now)) {
            state = State.RESUPPLY;
            actions.change(BotActions.Layer.SUPPLY, "搜集", now);
            return;
        }
        if (lastSeen != null && (reachedLastSeen ? now >= searchUntil : now >= pursuitUntil)) {
            trace(now, "abandoned", reachedLastSeen ? "search_timeout" : "pursuit_timeout", lastSeen);
            lastSeen = null;
        }
        if (lastSeen == null && (lastDeathPoint != null || deathAssigned || lastKillerPoint != null)
                && followSpawnGoal(now)) return;
        if (lastSeen != null) {
            if (interruptSearch(now)) return;
            actions.change(BotActions.Layer.SEARCH, "记忆搜索", now);
            state = State.SEARCH;
            if (now < holdUntil) {
                stop();
                turnToward(lastSeen.add(0, 1.3, 0));
            } else search(now);
        } else if (investigateReport(now) || investigateSound(now)) {
            return;
        } else {
            routine(now);
        }
    }

    private int wakeAt;

    void wakeNear(int now) {
        if (now < wakeAt) nextSense = now;
        wakeAt = now;
        activeUntil = Math.max(activeUntil, now + 10);
    }

    private boolean policyTask(int now) {
        var policy = BotPolicy.forBot(bot);
        if (policy == BotPolicy.DEFAULT || !policy.enabled(bot.expeditionPhase)) return false;
        var escort = bot.escort;
        if (escort != null && escort.isAlive() && escort.level() == level && inArea(escort.position())) {
            if (bot.distanceToSqr(escort) > policy.leash() * policy.leash()) moveAndWatch(escort.position(), now);
            else stop();
            state = State.PATROL;
            return true;
        }
        if (policy.task().equals("hold") || !policy.patrol() && !policy.task().equals("patrol")) {
            state = State.IDLE;
            if (bot.distanceToSqr(anchor) > 4) moveAndWatch(anchor, now);
            else stop();
            return true;
        }
        return false;
    }

    private void routine(int now) {
        if (!pvpActive() && now < wakeAt && now >= activeUntil && reports.isEmpty() && now < nextSense
                && state == State.IDLE && bot.getNavigation().isDone()) {
            tasks.decision = Math.min(wakeAt, nextSense);
            return;
        }
        if (followSpawnGoal(now)) {
            actions.change(BotActions.Layer.PATROL, "出生区推进", now);
            return;
        } else if (policyTask(now)) {
            actions.change(BotActions.Layer.PATROL, "副本任务", now);
            return;
        } else if (!patrol.isEmpty() && (!configuredRoute || reachedRoute || now < routeRetryAt)) {
            actions.change(BotActions.Layer.PATROL, "巡逻", now);
            state = State.PATROL;
            followPatrol(now);
        } else if (!route.isEmpty() && now >= routeRetryAt) {
            actions.change(BotActions.Layer.PATROL, "路线", now);
            state = State.ROUTE;
            followRoute(now);
        } else {
            actions.change(BotActions.Layer.IDLE, "待机", now);
            state = State.IDLE;
            if (now >= nextWander || wander != null && bot.distanceToSqr(wander) < 2.25) {
                boolean deathmatch = bot.mode == TrainingBot.Mode.DEATHMATCH;
                if (deathmatch && wander != null && bot.distanceToSqr(wander) < 2.25) {
                    markSearchedArea(wander, now);
                }
                wander = deathmatch ? findOutwardSearch(now) : reachableNearby(anchor, 3, 8);
                nextWander = now + (wander == null ? 20 : deathmatch ? 50 : 120 + random().nextInt(100));
            }
            if (wander != null) moveAndWatch(wander, now);
        }
    }

    private boolean followsSound(int now) {
        return switch (soundKind) {
            case DOOR, RELOAD -> quietAlert - (now - quietTick) * .01 >= .62;
            case SHOT, QUIET_SHOT, STEP, STEP_ACTION, EXPLOSION, VANILLA_EXPLOSION, GRENADE_IMPACT -> true;
        };
    }

    private boolean unavailable(LivingEntity target) {
        return target != null && (!target.isAlive() || target.isRemoved() || target.level() != level);
    }

    private void clearDeadTargets(int now) {
        if (unavailable(candidate)) forgetTarget(candidate, now);
        if (unavailable(rememberedTarget)) forgetTarget(rememberedTarget, now);
        if (unavailable(soundSource)) forgetTarget(soundSource, now);
    }

    void forgetTarget(LivingEntity target, int now) {
        intel.forget(target);
        // UUIDs may be reused on respawn. Drop only records that identify this entity instance.
        var memory = visualMemory.get(target.getUUID());
        if (memory != null && memory.target() == target) visualMemory.remove(target.getUUID());
        if (teamClue != null && teamClue.target() == target) {
            teamClue = null;
            teamApproach = null;
            clearFlank();
        }
        reports.removeIf(report -> report.contact().target() == target);
        if (lastVisualTarget == target) lastVisualTarget = null;
        if (soundSource == target) {
            clearSound();
            if (state == State.INVESTIGATE) stop();
        }
        if (gunshotSource == target) {
            gunshotSource = null;
            lastGunshot = null;
            lastHostileShot = now - 40;
            soundAlert = 0;
        }
        if (quietSource == target) {
            quietSource = null;
            lastQuietSound = null;
            quietAlert = 0;
        }
        if (recentAttacker == target) {
            recentAttacker = null;
            attackerUntil = pressureUntil = hitPenaltyUntil = recoveryEnds = panicUntil = 0;
        }
        boolean acquired = candidate == target;
        boolean remembered = rememberedTarget == target;
        if (grenadeWindup != null && (grenadeWindup.target() == target
                || remembered && grenadeWindup.target() == null)) cancelGrenade(now);
        if (acquired) {
            candidate = null;
            trackingAim = false;
            lastVisibleAim = null;
            lastVisualTick = now - VISUAL_MEMORY_TICKS;
            suppressPoints = List.of();
            awareness = shotsInBurst = burstSize = 0;
            nextSense = now;
            peek = null;
            bot.aimWeapon(false, now);
            stop();
        }
        if (!remembered) return;
        rememberedTarget = null;
        lastSeen = pursuitStep = searchPoint = null;
        holdUntil = 0;
        stop();
        visualMemory.values().stream()
                .filter(other -> now - other.observedAt() < SEARCH_TICKS
                        && Cs2Ai.validTarget(bot, other.target(), level))
                .max(Comparator.comparingInt(VisualMemory::observedAt))
                .ifPresent(other -> {
                    rememberedTarget = other.target();
                    observedVelocity = other.movement();
                    rememberContact(other.position(), other.observedAt());
                });
    }

    private void clearSound() {
        soundPoint = soundApproach = null;
        soundSource = null;
        expiresSound = 0;
    }

    // A fresh, reliable sound can redirect a search without discarding the last visual contact.
    private boolean interruptSearch(int now) {
        if (squadOrder != SquadOrder.RESUME || now < holdUntil || soundPoint == null
                || soundAt <= contactAt || now - soundAt > SOUND_REDIRECT_TICKS
                || soundConfidence < SOUND_REDIRECT_CONFIDENCE
                || !followsSound(now)) return false;
        return investigateSound(now);
    }

    private boolean investigateSound(int now) {
        if (soundPoint == null) return false;
        if (now >= expiresSound || bot.distanceToSqr(soundPoint) < 4) {
            if (now < expiresSound && soundSource != null) intel.entry(soundSource).investigated = now;
            clearSound();
            return false;
        }
        if (!followsSound(now) && soundApproach == null && bot.mode == TrainingBot.Mode.DEATHMATCH) return false;
        if (!assigned) {
            if (state == State.INVESTIGATE && soundApproach != null) {
                soundApproach = null;
                stop();
            }
            return false;
        }
        if (soundApproach == null || nearOnFloor(soundApproach, 2.5) || wasRejected(soundApproach, now)) {
            soundApproach = null;
            if (now >= nextSoundApproach && work.canPath() && followsSound(now)) {
                nextSoundApproach = now + 8;
                soundApproach = approachMemory(soundPoint, now, pvpActive());
                if (soundApproach != null) soundRetry.reset();
                else if (pvpActive() && soundRetry.failed(soundPoint, !work.canPath())) {
                    trace(now, "abandoned", "sound_unreachable", soundPoint);
                    clearSound();
                    return false;
                }
            }
        }
        // Yield to the existing route between retries, including when another Bot spent the budget.
        if (pvpActive() && soundApproach == null) return false;
        actions.change(BotActions.Layer.SEARCH, "调查", now);
        state = State.INVESTIGATE;
        if (soundApproach != null) moveAndWatch(soundApproach, now);
        else turnToward(soundPoint.add(0, 1.2, 0));
        return true;
    }

    private boolean escapeFire(int now) {
        if (!BotNavigation.fireDanger(level, bot.position())) {
            if (state == State.FIRE_ESCAPE) stop();
            fireExit = null;
            return false;
        }
        if (state != State.FIRE_ESCAPE) {
            stop();
            nextFireSearch = now;
            tasks.path = now;
        }
        zones.burning(bot.position(), now);
        state = State.FIRE_ESCAPE;
        if (now >= nextFireSearch && (fireExit == null || BotNavigation.fireDanger(level, fireExit)
                || bot.getNavigation().isDone() || wasRejected(fireExit, now))) {
            var nextExit = nearestFireExit(now);
            if (nextExit == null && !work.canPath()) {
                nextFireSearch = now + 1;
                if (fireExit != null && !BotNavigation.fireDanger(level, fireExit)) moveAndWatch(fireExit, now);
                return true;
            }
            nextFireSearch = now + 3;
            if (nextExit != null && !nextExit.equals(fireExit)) tasks.path = now;
            fireExit = nextExit;
        }
        if (fireExit == null) stop();
        else moveAndWatch(fireExit, now);
        return true;
    }

    private Vec3 nearestFireExit(int now) {
        // Prefer a clear route beyond the immediately adjacent cells: Molotov fire spreads.
        for (int distance : new int[]{9, 6, 3}) {
            for (int i = 0; i < 8 && work.canPath(); i++) {
                double angle = ((i + now / 3) & 7) * Math.PI / 4;
                var point = bot.position().add(Math.cos(angle) * distance, 0, Math.sin(angle) * distance);
                if (!wasRejected(point, now) && !BotNavigation.fireDanger(level, point) && walkable(point)) return point;
            }
        }
        return null;
    }

    private boolean followSpawnGoal(int now) {
        if (bot.mode != TrainingBot.Mode.DEATHMATCH) return false;
        if (!leftSpawn && bot.distanceToSqr(anchor) > SPAWN_RADIUS_SQUARED) {
            leftSpawn = true;
            if (spawnGoalKind == SpawnGoal.LEAVE_SPAWN) clearSpawnGoal();
        }
        if (spawnGoalKind == SpawnGoal.NEARBY_DEATH
                && (!deathAssigned || !spawnGoal.equals(nearbyDeathPoint))) clearSpawnGoal();
        boolean selfProtected = isProtectedTarget(bot);
        SpawnGoal priority;
        if (selfProtected && !leftSpawn) {
            priority = SpawnGoal.LEAVE_SPAWN;
        } else if (deathAssigned) {
            priority = SpawnGoal.NEARBY_DEATH;
        } else {
            priority = null;
        }
        if (priority != null && spawnGoalKind != null && priority.ordinal() < spawnGoalKind.ordinal()
                && spawnGoalKind != SpawnGoal.HOTSPOT) {
            clearSpawnGoal();
        }
        if (spawnGoal == null) {
            Vec3 hotspot = !(selfProtected && !leftSpawn)
                    ? DeathmatchHotspots.pickTarget(level, bot.position(), dmRecentOwnDeaths, now, dmRng)
                    : null;
            if (hotspot != null) {
                selectSpawnGoal(SpawnGoal.HOTSPOT, hotspot, now);
            } else if (priority == SpawnGoal.NEARBY_DEATH && nearbyDeathPoint != null) {
                selectSpawnGoal(SpawnGoal.NEARBY_DEATH, nearbyDeathPoint, now);
            } else {
                if (!leftSpawn && now >= nextSpawnExit) {
                    // A freshly spawned mob cannot build a ground path until its first landing.
                    if ((!bot.onGround() && !bot.isInWater()) || !work.canPath()) return true;
                    var outward = findSpawnExit(now);
                    nextSpawnExit = now + 15;
                    if (outward != null) selectSpawnGoal(SpawnGoal.LEAVE_SPAWN, outward, now);
                }
                if (spawnGoal == null) {
                    var mapGoal = nextSpawnGoal(now, enemySpawns);
                    if (mapGoal == null) mapGoal = nextSpawnGoal(now, matchSpawns);
                    if (mapGoal == null && lastDeathPoint != null) {
                        selectSpawnGoal(SpawnGoal.OWN_DEATH, lastDeathPoint, now);
                    } else if (mapGoal == null && lastKillerPoint != null) {
                        selectSpawnGoal(SpawnGoal.LAST_KILLER, lastKillerPoint, now);
                    } else if (mapGoal != null) {
                        selectSpawnGoal(SpawnGoal.MAP_SPAWN, mapGoal, now);
                    } else {
                        return false;
                    }
                }
            }
        }
        if (state != State.SPAWN_SEARCH) {
            // Only time spent advancing counts toward the no-progress timeout.
            spawnStep = null;
            tasks.path = now;
        }
        state = State.SPAWN_SEARCH;
        double distance = bot.distanceToSqr(spawnGoal);
        String failure = waitingForPath(now) ? null : spawnProgress.advance(spawnGoal, bot.position(), now);
        boolean arrived = distance <= 6.25;
        boolean blockedNearby = distance < 14 * 14 && wasRejected(spawnGoal, now);
        if (!arrived && !blockedNearby && failure == null) {
            boolean spawnStepEnded = spawnStep != null && spawnStep.equals(activePathRequest) && bot.getNavigation().isDone() && destination != null
                    && reached(destination, 1.5) && now >= tasks.path;
            // Crowding can push a Bot beyond the range of its previously reachable step.
            if (spawnStep != null && bot.distanceToSqr(spawnStep) > 22 * 22) {
                stop();
                spawnStep = null;
                nextSpawnStep = tasks.path = now;
            }
            if (spawnStep != null && (reached(spawnStep, 2.25) || wasRejected(spawnStep, now) || spawnStepEnded)) {
                Vec3 previous = spawnStep;
                spawnStep = null;
                if (spawnStepEnded && previous.equals(spawnGoal)) {
                    rejectedGoal = spawnGoal;
                    retryGoalAt = now + 35;
                }
            }
            if (spawnStep == null && now >= nextSpawnStep && work.canPath()) {
                nextSpawnStep = now + 4;
                if (laneWaypoint != null && (now >= laneUntil || reached(laneWaypoint, 12.25)
                        || wasRejected(laneWaypoint, now) || distance <= 10 * 10)) {
                    boolean rejectedLane = wasRejected(laneWaypoint, now);
                    laneWaypoint = null;
                    laneUntil = rejectedLane ? now + 30 : 0;
                }
                if (laneWaypoint == null && spawnGoalKind == SpawnGoal.MAP_SPAWN && teamDeathmatch()
                        && distance > 16 * 16 && now >= laneUntil) {
                    laneWaypoint = pickLaneWaypoint(spawnGoal, now);
                    laneUntil = now + (laneWaypoint != null ? 120 : 40);
                }
                Vec3 activeGoal = laneWaypoint != null ? laneWaypoint : spawnGoal;
                double activeDistance = bot.distanceToSqr(activeGoal);
                if (detourDirection == null && activeDistance <= 18 * 18 && !wasRejected(activeGoal, now)
                        && level.hasChunkAt(BlockPos.containing(activeGoal))) spawnStep = activeGoal;
                else {
                    spawnStep = pathSegment(activeGoal, now, detourDirection != null);
                    if (spawnStep == null && laneWaypoint != null && work.canPath()) {
                        laneWaypoint = null;
                        laneUntil = now + 30;
                        spawnStep = pathSegment(spawnGoal, now, detourDirection != null);
                    }
                    if (spawnStep != null) detourDirection = null;
                    else if (work.canPath()) spawnStep = detourStep(spawnGoal, now);
                    for (int attempt = 0; spawnStep == null && attempt < 3 && work.canPath(); attempt++) {
                        double angle = attempt < 2 ? Math.PI / 2 : Math.PI * 0.75;
                        var waypoint = DefaultRandomPos.getPosTowards(bot, 16, 6, spawnGoal, angle);
                        if (waypoint != null && !wasRejected(waypoint, now) && walkable(waypoint)) spawnStep = waypoint;
                    }
                }
            }
            if (spawnStep != null) moveAndWatch(spawnStep, now);
            else turnToward(spawnGoal.add(0, 1, 0));
            return true;
        }
        switch (spawnGoalKind) {
            case OWN_DEATH -> lastDeathPoint = null;
            case NEARBY_DEATH -> {
                // Only completion releases teammates' copies. On failure they can take over next tick.
                retireDeath(spawnGoal, now);
                if (arrived) for (var peer : teamPeers) {
                    if (peer != bot && BotCoordination.allies(bot, peer)) peer.brain.retireDeath(spawnGoal, now);
                }
            }
            case LAST_KILLER -> lastKillerPoint = null;
            default -> {}
        }
        if (!arrived) {
            blockedSpawns.put(spawnGoal, now + 160);
            trace(now, "spawn_goal_skipped", failure == null ? "no_reachable_approach" : failure, spawnGoal);
        } else if (candidate == null && lastSeen == null) {
            markSearchedArea(spawnGoal, now);
            trace(now, "spawn_area_cleared", spawnGoalKind == null ? "empty" : spawnGoalKind.name().toLowerCase(Locale.ROOT), spawnGoal);
        }
        clearSpawnGoal();
        state = State.IDLE;
        return false;
    }

    private void selectSpawnGoal(SpawnGoal kind, Vec3 point, int now) {
        spawnGoalKind = kind;
        spawnGoal = point;
        detourDirection = null;
        laneWaypoint = null;
        laneUntil = 0;
        spawnProgress.clear();
        nextSpawnStep = now;
    }

    private void clearSpawnGoal() {
        spawnGoalKind = null;
        spawnGoal = spawnStep = detourDirection = null;
        laneWaypoint = null;
        stop();
    }

    private Vec3 findSpawnExit(int now) {
        Vec3 position = bot.position();
        Vec3 offset = position.subtract(anchor);
        // Fan out toward a distant spawn instead of sending the whole group to the same first node.
        var spawns = enemySpawns.isEmpty() ? matchSpawns : enemySpawns;
        Vec3 heading = offset;
        if (!spawns.isEmpty()) {
            heading = spawns.stream().filter(point -> point.distanceToSqr(anchor) > SPAWN_RADIUS_SQUARED)
                    .filter(point -> now >= blockedSpawns.getOrDefault(point, 0))
                    .map(point -> point.subtract(position))
                    .max(Comparator.comparingDouble(Vec3::horizontalDistanceSqr)).orElse(offset);
        }
        double angle = heading.horizontalDistanceSqr() < .01 ? bot.getId() * (Math.PI * (3 - Math.sqrt(5)))
                : Math.atan2(heading.z, heading.x);
        var nearby = level.getEntitiesOfClass(TrainingBot.class, bot.getBoundingBox().inflate(7, 3, 7),
                other -> other != bot && other.isAlive() && other.mode == bot.mode);
        if (offset.horizontalDistanceSqr() < 4 && !nearby.isEmpty()) {
            angle += (Math.floorMod(bot.getId(), 3) - 1) * Math.PI / 6;
        }
        double distance = Math.clamp(52 - offset.horizontalDistance(), 8, 14);
        // Rank before pathfinding. Congestion is a soft cost so the only exit still works.
        record Exit(Vec3 point, double cost) {}
        var exits = new ArrayList<Exit>(8);
        for (int attempt = 0; attempt < 8; attempt++) {
            int turns = (attempt + 1) / 2;
            double direction = angle + turns * (attempt % 2 == 0 ? -1 : 1) * Math.PI / 4;
            Vec3 axis = new Vec3(Math.cos(direction), 0, Math.sin(direction));
            Vec3 guess = position.add(axis.scale(distance));
            double cost = turns * 1.5 + routeCost(position, guess, now);
            for (var peer : nearby) {
                cost += BotCoordination.exitCrowding(axis, peer.position().subtract(position));
                // Solo players cannot read another Bot's intended route.
                if (BotCoordination.allies(bot, peer) && peer.brain.state == State.SPAWN_SEARCH
                        && peer.brain.spawnGoalKind == SpawnGoal.LEAVE_SPAWN) {
                    cost += BotCoordination.exitCrowding(axis, peer.brain.spawnGoal.subtract(position));
                }
            }
            exits.add(new Exit(guess, cost));
        }
        exits.sort(Comparator.comparingDouble(Exit::cost));
        for (var exit : exits) {
            if (!work.canPath()) break;
            Vec3 guess = exit.point();
            Vec3 point = BotNavigation.nearby(guess, candidate -> !wasRejected(candidate, now)
                    && now >= blockedSpawns.getOrDefault(candidate, 0)
                    && candidate.distanceToSqr(anchor) > position.distanceToSqr(anchor) + 4
                    && BotNavigation.standable(bot, candidate));
            if (point != null && completePath(point) != null) return point;
            Vec3 step = pathSegment(guess, now);
            if (step != null && step.distanceToSqr(anchor) > position.distanceToSqr(anchor) + 4
                    && now >= blockedSpawns.getOrDefault(step, 0)) return step;
        }
        return null;
    }

    boolean wasRejected(Vec3 point, int now) {
        return rejectedGoal != null && now < retryGoalAt && rejectedGoal.distanceToSqr(point) < 1;
    }

    private Vec3 nextSpawnGoal(int now, List<Vec3> points) {
        boolean enemy = points == enemySpawns;
        if (points.isEmpty()) return null;
        int index = enemy ? nextEnemySpawnIndex : nextSpawnIndex;
        if (index < 0) index = Math.floorMod(bot.getId(), points.size());
        int best = -1;
        double lowest = Double.POSITIVE_INFINITY;
        for (int checked = 0; checked < points.size(); checked++) {
            int current = index;
            Vec3 point = points.get(current);
            index = (index + 1) % points.size();
            if (bot.distanceToSqr(point) <= 6.25 || now < blockedSpawns.getOrDefault(point, 0)
                    || recentlySearched(point, now)) continue;
            double risk = routeCost(bot.position(), point, now);
            if (risk < lowest) {
                lowest = risk;
                best = current;
                if (risk == 0) break;
            }
        }
        if (best < 0) return null;
        if (enemy) nextEnemySpawnIndex = (best + 1) % points.size();
        else nextSpawnIndex = (best + 1) % points.size();
        return points.get(best);
    }

    private boolean waitingForPath(int now) {
        return bot.postureMovement(now) == 0 || bot.getNavigation().isDone() && !work.canPath();
    }

    private boolean stalled(BotProgress progress, Vec3 goal, int now) {
        if (now < blockedWaypoints.getOrDefault(goal, 0)) return true;
        if (waitingForPath(now)) return false;
        String reason = progress.advance(goal, bot.position(), now);
        if (reason == null) return false;
        blockedWaypoints.put(goal, now + 100);
        progress.clear();
        trace(now, "waypoint_skipped", reason, goal);
        stop();
        return true;
    }

    private void followPatrol(int now) {
        var waypoint = patrol.get(patrolIndex);
        if (reached(waypoint, 2.25) || wasRejected(waypoint, now)) {
            advancePatrol();
            waypoint = patrol.get(patrolIndex);
        }
        if (reached(waypoint, 2.25)) {
            patrolProgress.clear();
            return;
        }
        if (stalled(patrolProgress, waypoint, now)) {
            advancePatrol();
            return;
        }
        if (bot.distanceToSqr(waypoint) <= 24 * 24) {
            patrolStep = null;
            moveAndWatch(waypoint, now);
            return;
        }
        boolean stepReached = patrolStep != null && reached(patrolStep, 2.5);
        boolean rejected = patrolStep != null && wasRejected(patrolStep, now);
        boolean endedShort = patrolStep != null && bot.getNavigation().isDone() && destination != null
                && reached(destination, 1.5) && now >= tasks.path;
        if ((stepReached || rejected || now >= nextPatrolStep && (patrolStep == null || endedShort)) && work.canPath()) {
            Vec3 previous = patrolStep;
            patrolStep = rejected || endedShort ? null : approachMemory(waypoint, now);
            for (int attempt = 0; patrolStep == null && attempt < 3 && work.canPath(); attempt++) {
                double angle = attempt < 2 ? Math.PI / 2 : Math.PI * 0.75;
                var step = DefaultRandomPos.getPosTowards(bot, 16, 6, waypoint, angle);
                if (step != null && (previous == null || step.distanceToSqr(previous) > 2)
                        && !wasRejected(step, now) && walkable(step)) patrolStep = step;
            }
            nextPatrolStep = now + 10;
            if (patrolStep == null && work.canPath()) advancePatrol();
        }
        if (patrolStep != null) moveAndWatch(patrolStep, now);
        else turnToward(waypoint.add(0, 1, 0));
    }

    private void followRoute(int now) {
        var goal = route.get(routeIndex);
        if (reached(goal, 5)) {
            routeProgress.clear();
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
            nextRouteStep = now;
            goal = route.get(routeIndex);
        }
        if (stalled(routeProgress, goal, now)) {
            skipRoutePoint(now);
            return;
        }
        boolean stepReached = routeStep != null && reached(routeStep, 3);
        boolean rejected = routeStep != null && wasRejected(routeStep, now);
        boolean endedShort = routeStep != null && bot.getNavigation().isDone() && destination != null
                && reached(destination, 1.5) && now >= tasks.path;
        if ((stepReached || rejected || now >= nextRouteStep && (routeStep == null || endedShort)) && work.canPath()) {
            Vec3 previous = routeStep;
            routeStep = rejected || endedShort ? null : approachMemory(goal, now);
            for (int attempt = 0; routeStep == null && attempt < 3 && work.canPath(); attempt++) {
                double angle = attempt < 2 ? Math.PI / 2 : Math.PI * 0.75;
                var step = DefaultRandomPos.getPosTowards(bot, 16, 6, goal, angle);
                if (step != null && (previous == null || step.distanceToSqr(previous) > 2)
                        && !wasRejected(step, now) && walkable(step)) routeStep = step;
            }
            nextRouteStep = now + 10;
            if (routeStep == null && work.canPath()) skipRoutePoint(now);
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
            if (nearOnFloor(lastSeen, 2.5)) {
                reachedLastSeen = true;
                searchUntil = pursuitUntil;
                nextSearchPoint = now;
            } else {
                pursueLastSeen(now);
                return;
            }
        }
        if (now >= nextSearchPoint && (searchPoint == null || nearOnFloor(searchPoint, 1.8)
                || wasRejected(searchPoint, now))) {
            if (searchPoint != null) visitedSearchPoints.add(searchPoint);
            searchPoint = nextSearchLocation(now);
            if (searchPoint == null && work.canPath() && candidate == null) {
                finishSearch(now, "area_checked");
                return;
            }
            nextSearchPoint = now + (searchPoint == null ? 1 : 18);
        }
        if (searchPoint != null) moveAndWatch(searchPoint, now);
        else {
            stop();
            turnToward(projectedContact().add(0, 1.3, 0));
        }
    }

    private void finishSearch(int now, String reason) {
        trace(now, "search_complete", reason, lastSeen);
        lastSeen = pursuitStep = searchPoint = null;
        rememberedTarget = null;
        visitedSearchPoints.clear();
        stop();
        tasks.path = nextSense = now;
    }

    private Vec3 projectedContact() {
        Vec3 delta = observedVelocity.scale(12);
        return lastSeen.add(delta.lengthSqr() > 36 ? delta.normalize().scale(6) : delta);
    }

    private Vec3 nextSearchLocation(int now) {
        Vec3 projected = projectedContact();
        var points = new ArrayList<Vec3>();
        Vec3 clue = now < expiresSound && soundPoint != null && soundPoint.distanceToSqr(lastSeen) <= 100 ? soundPoint : null;
        if (clue != null) points.add(clue);
        points.addAll(cover);
        points.addAll(route);
        points.add(projected);
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            points.add(projected.add(direction.getStepX() * 3, 0, direction.getStepZ() * 3));
        }
        var candidates = points.stream()
                .filter(point -> lastSeen.distanceToSqr(point) <= 100 && bot.distanceToSqr(point) > 2.5)
                .filter(point -> visitedSearchPoints.stream().noneMatch(visited -> visited.distanceToSqr(point) < 2))
                .sorted(Comparator.comparingDouble(point ->
                        point.distanceToSqr(projected) + bot.distanceToSqr(point) * .25 - (point.equals(clue) ? 16 : 0)))
                .toList();
        for (var point : candidates) {
            if (!work.canPath()) break;
            if (walkable(point)) return point;
            // Keep the untested tail for the next tick when another Bot used the budget.
            if (work.canPath()) visitedSearchPoints.add(point);
        }
        return null;
    }

    private void pursueLastSeen(int now) {
        if (candidate == null && !waitingForPath(now)) {
            String failure = pursuitProgress.advance(lastSeen, bot.position(), now);
            if (failure != null) {
                finishSearch(now, failure);
                return;
            }
        }
        if (now >= nextSearchPoint && work.canPath() && (pursuitStep == null
                || nearOnFloor(pursuitStep, 2.5) || wasRejected(pursuitStep, now))) {
            pursuitStep = approachMemory(lastSeen, now);
            nextSearchPoint = now + (pursuitStep == null && !work.canPath() ? 1 : 12);
        }
        if (pursuitStep != null) moveAndWatch(pursuitStep, now);
        else turnToward(lastSeen.add(0, 1, 0));
    }

    // Around a long wall the next reachable endpoint may be farther from the final goal.
    private Vec3 detourStep(Vec3 goal, int now) {
        Vec3 origin = bot.position();
        Vec3 toward = goal.subtract(origin).multiply(1, 0, 1);
        if (toward.lengthSqr() < 4) return null;
        Vec3 side = detourDirection != null ? detourDirection
                : new Vec3(-toward.z, 0, toward.x).normalize().scale((bot.getId() & 1) == 0 ? 14 : -14);
        for (int i = 0; i < 2 && work.canPath(); i++, side = side.scale(-1)) {
            Vec3 step = pathSegment(origin.add(side), now);
            if (step != null && spawnProgress.unexplored(step)) {
                detourDirection = side;
                return step;
            }
        }
        if (work.canPath()) detourDirection = null;
        return null;
    }

    private Vec3 pathSegment(Vec3 goal, int now) {
        return pathSegment(goal, now, false);
    }

    private Vec3 pathSegment(Vec3 goal, int now, boolean requireReachable) {
        Vec3 origin = bot.position();
        Vec3 direction = goal.subtract(origin);
        if (direction.lengthSqr() < 4) return null;
        Vec3 aim = origin.add(direction.scale(Math.min(1, 18 / direction.length())));
        var target = BlockPos.containing(aim);
        if (!level.hasChunkAt(target) || !level.getWorldBorder().isWithinBounds(target) || !work.path()) return null;
        long started = work.measure();
        var path = bot.getNavigation().createPath(target, 0);
        work.path(started);
        // During a detour, partial paths toward the goal often lead back to the same wall.
        if (path == null || path.getEndNode() == null || requireReachable && !path.canReach()
                || !BotNavigation.fireSafePath(level, origin, path)
                || !((BotNavigation.Ground) bot.getNavigation()).smokeSafe(path)
                || (raidApproachLimit != null || terminalPost != null)
                && !BotNavigation.roamSafePath(level, this::blocksRaidApproach, origin, path, false)
                || (avoidRoamExcluded && !roamExcluded.isEmpty()
                && !BotNavigation.roamSafePath(level, this::inRoamExcluded, origin, path, false))) return null;
        // Even an incomplete path can lead around a wall or up stairs to a useful intermediate node.
        Vec3 end = BotNavigation.landing(level, path.getEndNode().asBlockPos());
        return origin.distanceToSqr(end) > 4 && end.distanceToSqr(goal) + 1 < origin.distanceToSqr(goal)
                && inArea(end) && (!strictRoamExclusion() || !inRoamExcluded(end))
                && !wasRejected(end, now) ? end : null;
    }

    private Vec3 approachMemory(Vec3 point, int now) {
        return approachMemory(point, now, false);
    }

    private Vec3 approachMemory(Vec3 point, int now, boolean inquiry) {
        if (bot.distanceToSqr(point) <= 26 * 26 && !wasRejected(point, now)) {
            // Leave budget for segment and fallback checks even if both posture probes fail.
            var approach = approachContact(point, inquiry ? 2 : 5);
            if (approach != null && !wasRejected(approach, now) && (!inquiry || !reached(approach, 1.35))) return approach;
        }
        if (bot.mode == TrainingBot.Mode.DEATHMATCH || bot.mode == TrainingBot.Mode.EXPEDITION) {
            Vec3 segment = pathSegment(point, now);
            if (segment != null) return segment;
        }
        var step = DefaultRandomPos.getPosTowards(bot, 16, 6, point, Math.PI / 3);
        return step != null && !wasRejected(step, now) && (!inquiry || !reached(step, 1.35))
                && walkable(step) ? step : null;
    }

    private Vec3 approachContact(Vec3 point, int limit) {
        if (walkable(point)) return point;
        int[] attempts = {0};
        return BotNavigation.nearby(point, candidate -> inArea(candidate) && BotNavigation.standable(bot, candidate)
                && attempts[0]++ < limit && completePath(candidate) != null);
    }

    private Vec3 reachableNearby(Vec3 centre, double min, double max) {
        for (int attempt = 0; attempt < 6; attempt++) {
            double angle = random().nextDouble() * Math.TAU;
            double radius = Mth.lerp(random().nextDouble(), min, max);
            var point = centre.add(Math.cos(angle) * radius, 0, Math.sin(angle) * radius);
            if (walkable(point)) return point;
        }
        return null;
    }

    private Vec3 findOutwardSearch(int now) {
        Vec3 origin = bot.position();
        for (int attempt = 0; attempt < 6 && work.canPath(); attempt++) {
            double angle = (bot.getId() * 1.17 + attempt * (Math.TAU / 6.0) + random().nextDouble() * 0.45);
            double radius = Mth.lerp(random().nextDouble(), 14.0, 26.0);
            Vec3 guess = origin.add(Math.cos(angle) * radius, 0, Math.sin(angle) * radius);
            if (recentlySearched(guess, now)) continue;
            Vec3 snapped = BotNavigation.nearby(guess, candidate -> !wasRejected(candidate, now)
                    && !recentlySearched(candidate, now) && BotNavigation.standable(bot, candidate));
            if (snapped != null && completePath(snapped) != null) return snapped;
            Vec3 step = pathSegment(guess, now);
            if (step != null && !recentlySearched(step, now)) return step;
        }
        return reachableNearby(origin, 8, 20);
    }

    private Vec3 pickLaneWaypoint(Vec3 goal, int now) {
        Vec3 origin = bot.position();
        Vec3 delta = goal.subtract(origin).multiply(1, 0, 1);
        double goalDist = delta.length();
        if (goalDist < 14 || !work.canPath()) return null;
        Vec3 forward = delta.scale(1.0 / goalDist);
        Vec3 perp = new Vec3(-forward.z, 0, forward.x);
        List<Vec3> allyPoints = BotCoordination.activeAllyWaypoints(bot, teamPeers, now);
        if (allyPoints.isEmpty()) return null;

        record Candidate(Vec3 point, double score) {}
        List<Candidate> pool = new ArrayList<>();
        List<Vec3> mapHints = new ArrayList<>(route.size() + patrol.size());
        mapHints.addAll(route);
        mapHints.addAll(patrol);
        for (Vec3 hint : mapHints) {
            if (wasRejected(hint, now) || !inArea(hint)) continue;
            double dBot = origin.distanceTo(hint);
            if (dBot < 6 || dBot > 30) continue;
            Vec3 rel = hint.subtract(origin).multiply(1, 0, 1);
            double along = rel.dot(forward);
            if (along < 2 || along > goalDist - 4) continue;
            double sep = BotCoordination.minDistanceTo(hint, allyPoints);
            if (sep < 5.0) continue;
            double score = sep * 1.4 + 4.0 - Math.abs(dBot - 14.0) * 0.15 - routeCost(origin, hint, now) * 0.5;
            pool.add(new Candidate(hint, score));
        }
        double sideBias = (bot.getId() & 1) == 0 ? 1.0 : -1.0;
        double[] lateralOffsets = {9.0 * sideBias, -9.0 * sideBias, 13.0 * sideBias, -13.0 * sideBias};
        for (double lat : lateralOffsets) {
            Vec3 guess = origin.add(forward.scale(Math.min(13.0, goalDist * 0.45))).add(perp.scale(lat));
            if (wasRejected(guess, now) || !inArea(guess)) continue;
            double sep = BotCoordination.minDistanceTo(guess, allyPoints);
            if (sep < 5.0) continue;
            double score = sep * 1.2 - routeCost(origin, guess, now) * 0.5;
            pool.add(new Candidate(guess, score));
        }
        pool.sort(Comparator.comparingDouble(Candidate::score).reversed());
        int checks = 0;
        for (var item : pool) {
            if (checks >= 3 || !work.canPath()) break;
            checks++;
            Vec3 snapped = BotNavigation.nearby(item.point(), p -> !wasRejected(p, now) && inArea(p) && BotNavigation.standable(bot, p));
            if (snapped != null && BotCoordination.minDistanceTo(snapped, allyPoints) >= 5.0 && completePath(snapped) != null) {
                trace(now, "lane_selected", "branch_split", snapped);
                return snapped;
            }
            Vec3 step = pathSegment(item.point(), now);
            if (step != null && BotCoordination.minDistanceTo(step, allyPoints) >= 5.0) {
                trace(now, "lane_selected", "branch_segment", step);
                return step;
            }
        }
        return null;
    }

    private Vec3 pickFlankWaypoint(Vec3 target, Vec3 frontOrigin, int now) {
        Vec3 origin = bot.position();
        Vec3 axis = target.subtract(frontOrigin != null ? frontOrigin : origin).multiply(1, 0, 1);
        if (axis.lengthSqr() < 1.0) axis = target.subtract(origin).multiply(1, 0, 1);
        if (axis.lengthSqr() < 1.0 || !work.canPath()) return null;
        Vec3 forward = axis.normalize();
        Vec3 perp = new Vec3(-forward.z, 0, forward.x);
        List<Vec3> allyPoints = BotCoordination.activeAllyWaypoints(bot, teamPeers, now);

        record Candidate(Vec3 point, double score) {}
        List<Candidate> pool = new ArrayList<>();
        List<Vec3> mapHints = new ArrayList<>(route.size() + patrol.size());
        mapHints.addAll(route);
        mapHints.addAll(patrol);
        for (Vec3 hint : mapHints) {
            if (wasRejected(hint, now) || !inArea(hint)) continue;
            double dBot = origin.distanceTo(hint);
            double dTarget = target.distanceTo(hint);
            if (dBot < 5 || dBot > 28 || dTarget < 5 || dTarget > 24) continue;
            double lateral = Math.abs(hint.subtract(target).multiply(1, 0, 1).dot(perp));
            if (lateral < 4.5) continue;
            double sep = BotCoordination.minDistanceTo(hint, allyPoints);
            double score = lateral * 0.9 + sep * 0.8 + 4.0 - dBot * 0.25 - routeCost(origin, hint, now) * 0.6;
            pool.add(new Candidate(hint, score));
        }
        double sideBias = (bot.getId() & 1) == 0 ? 1.0 : -1.0;
        Vec3 mid = origin.lerp(target, 0.55);
        for (double side : new double[]{sideBias, -sideBias}) {
            Vec3 guessA = target.add(perp.scale(10.0 * side)).subtract(forward.scale(2.5));
            Vec3 guessB = mid.add(perp.scale(9.0 * side));
            for (Vec3 guess : List.of(guessA, guessB)) {
                if (wasRejected(guess, now) || !inArea(guess)) continue;
                double sep = BotCoordination.minDistanceTo(guess, allyPoints);
                double score = sep * 0.9 + 6.0 - origin.distanceTo(guess) * 0.2 - routeCost(origin, guess, now) * 0.6;
                pool.add(new Candidate(guess, score));
            }
        }
        pool.sort(Comparator.comparingDouble(Candidate::score).reversed());
        int checks = 0;
        for (var item : pool) {
            if (checks >= 3 || !work.canPath()) break;
            checks++;
            Vec3 snapped = BotNavigation.nearby(item.point(), p -> !wasRejected(p, now) && inArea(p) && BotNavigation.standable(bot, p));
            if (snapped != null && completePath(snapped) != null) return snapped;
            Vec3 step = pathSegment(item.point(), now);
            if (step != null) return step;
        }
        return null;
    }

    boolean walkable(Vec3 point) {
        return inArea(point) && BotNavigation.standable(bot, point) && completePath(point) != null;
    }

    private net.minecraft.world.level.pathfinder.Path completePath(Vec3 point) {
        if (BotNavigation.smoky(bot, point)) return null;
        var path = findPath(point, false);
        return path != null ? path : findPath(point, true);
    }

    private net.minecraft.world.level.pathfinder.Path findPath(Vec3 point, boolean compact) {
        if (!work.path()) { actions.path("预算耗尽"); return null; }
        long started = work.measure();
        var nav = (BotNavigation.Ground) bot.getNavigation();
        var target = BlockPos.containing(point);
        var path = compact ? nav.compactPath(target) : nav.createPath(target, 0);
        work.path(started);
        if (path == null || !path.canReach()) { actions.path("不可达"); return null; }
        if (!nav.smokeSafe(path)) { actions.path("烟区"); return null; }
        if (!BotNavigation.fireSafePath(level, bot.position(), path)) { actions.path("火区"); return null; }
        if ((raidApproachLimit != null || terminalPost != null)
                && !BotNavigation.roamSafePath(level, this::blocksRaidApproach, bot.position(), path, true)
                || avoidRoamExcluded && !roamExcluded.isEmpty()
                && !BotNavigation.roamSafePath(level, this::inRoamExcluded, bot.position(), path, true)) {
            actions.path("禁区");
            return null;
        }
        actions.path("可达");
        return path;
    }

    private void sense(int now) {
        nextSense = now + (state == State.SEARCH ? 2 : 3) + Math.floorMod(bot.getId(), 3);
        if (bot.hasEffect(MobEffects.BLINDNESS)) return;
        double limit = sightRangeSquared();
        var nearby = nearbyTargets()
                .filter(target -> bot.distanceToSqr(target) <= limit && Cs2Ai.validTarget(bot, target, level))
                .filter(target -> bot.distanceToSqr(target) <= 4 || insideCone(target) || awareOf(target, now))
                .sorted(Comparator.<LivingEntity>comparingDouble(target -> threatScore(target, now))
                        .thenComparingInt(LivingEntity::getId))
                .toList();
        int size = nearby.size();
        if (size == 0) {
            if (!pvpActive() && now >= activeUntil && lastSeen == null && soundPoint == null && reports.isEmpty()) {
                int gap = state == State.IDLE ? 10 : 5;
                nextSense = now + gap + Math.floorMod(bot.getId(), 3);
                wakeAt = now + gap;
            }
            candidateCursor = 0;
            return;
        }
        activeUntil = now + 20;
        var first = nearby.getFirst();
        boolean urgent = closeContact(first) || first == recentAttacker && now < attackerUntil;
        int interval = urgent ? 2 : state == State.SEARCH || bot.distanceToSqr(first) < 32 * 32 ? 4 : 7;
        nextSense = now + interval + Math.floorMod(bot.getId(), urgent ? 2 : 3);
        for (int checked = 0; checked < Math.min(size, ACQUISITION_CANDIDATES); checked++) {
            if (!work.acquire()) {
                nextSense = now + 1;
                return;
            }
            LivingEntity player = nearby.get(Math.floorMod(candidateCursor++, size));
            if (visiblePoint(player) == null) continue;
            candidate = player;
            retargetCursor = 0;
            trackingAim = true;
            aimYaw = bot.getYRot();
            aimPitch = bot.getXRot();
            shotsAtTarget = 0;
            hardAim = chooseHardAim();
            var memory = memoryOf(player, now);
            visualMemory.remove(player.getUUID());
            double retained = memory == null ? 0 : retainedProgress(memory.progress(), now - memory.observedAt());
            awareness = Math.min(1, retained + visibility(player));
            boolean close = closeContact(player);
            int reaction = confirmationTicks(player, now);
            if (close) awareness = Math.max(awareness, exposure * (player == recentAttacker ? .78 : .48));
            confirmAt = now + reactionDelay(reaction, retained);
            if (bot.distanceToSqr(player) < 9) pressureUntil = now + 18;
            trace(now, "acquired", memory == null ? "visible" : "visual_memory", player.position());
            return;
        }
    }

    private boolean chooseHardAim() {
        if (pvpActive()) return DeathmatchTactics.preferHead(random().nextFloat());
        return profile == BotProfile.BOSS || profile == BotProfile.HARD && random().nextFloat() < .70f;
    }

    private int confirmationTicks(LivingEntity target, int now) {
        double distance = bot.distanceTo(target);
        var offset = target.getEyePosition().subtract(bot.getEyePosition()).normalize();
        double turning = 1 - Math.max(0, aimDirection().dot(offset));
        double base = setting(BotDifficulty.REACTION, tuning.reactionTicks().get());
        double range = setting(BotDifficulty.CONFIRM, Math.max(0, distance - CLOSE_CONTACT) * .13);
        double motion = bot.getDeltaMovement().horizontalDistanceSqr() > .012 ? 1.20 : 1;
        double panic = now < panicUntil ? 1.4 : 1;
        double coverBonus = heldCover != null && bot.distanceToSqr(heldCover.hide()) < 2.5 ? .85 : 1;
        double urgency = target == recentAttacker && now < attackerUntil ? .55 : closeContact(target) ? .70 : 1;
        return Math.clamp((int) Math.round((base + turning * 4 + range) * motion * panic * coverBonus * urgency), 1, 30);
    }

    private java.util.stream.Stream<? extends LivingEntity> nearbyTargets() {
        return java.util.stream.Stream.concat(level.players().stream(),
                level.getEntitiesOfClass(TrainingBot.class, bot.getBoundingBox().inflate(sightRange())).stream());
    }

    private boolean closeContact(LivingEntity target) {
        return bot.distanceToSqr(target) <= CLOSE_CONTACT * CLOSE_CONTACT;
    }

    static double retainedProgress(double progress, int age) {
        return progress * Math.max(0, 1 - age / (double) VISUAL_MEMORY_TICKS);
    }

    static int reactionDelay(int reaction, double retained) {
        return Math.max(1, (int) Math.ceil(reaction * (1 - retained)));
    }

    private VisualMemory memoryOf(LivingEntity target, int now) {
        var memory = visualMemory.get(target.getUUID());
        if (memory == null) return null;
        if (memory.target() == target && !unavailable(target) && now - memory.observedAt() < SEARCH_TICKS) return memory;
        visualMemory.remove(target.getUUID());
        return null;
    }

    private void pruneMemory(int now) {
        intel.prune(now);
        visualMemory.values().removeIf(m -> now - m.observedAt() >= SEARCH_TICKS || unavailable(m.target()));
        blockedSpawns.values().removeIf(until -> now >= until);
        blockedWaypoints.values().removeIf(until -> now >= until);
        searchedSpawns.values().removeIf(until -> now >= until);
    }

    private boolean awareOf(LivingEntity target, int now) {
        return target == recentAttacker && now < attackerUntil || memoryOf(target, now) != null;
    }

    private void scheduleRetarget(int now) {
        nextRetarget = now + (recentAttacker != null && now < attackerUntil ? 4
                : closeContact(candidate) ? 8 : 14) + Math.floorMod(bot.getId(), 4);
    }

    private int nextRetargetIndex(int count) {
        return Math.floorMod(retargetCursor++, count);
    }

    private void retarget(int now) {
        scheduleRetarget(now);
        if (now - lastSwitch < 10 && now >= pressureUntil) return;
        double oldScore = threatScore(candidate, now) + (now - lastVisualTick > 6 ? 12 : 0);
        var alternatives = nearbyTargets()
                .filter(target -> target != candidate && bot.distanceToSqr(target) < sightRangeSquared()
                        && Cs2Ai.validTarget(bot, target, level) && (insideCone(target) || awareOf(target, now)))
                .filter(target -> threatScore(target, now) + 3 < oldScore)
                .sorted(Comparator.comparingDouble(target -> threatScore(target, now)))
                .toList();
        int count = alternatives.size();
        for (int checked = 0; checked < Math.min(count, ACQUISITION_CANDIDATES); checked++) {
            if (!work.acquire()) return;
            var target = alternatives.get(nextRetargetIndex(count));
            if (visiblePoint(target) == null) continue;
            saveVisualMemory(candidate, now);
            candidate = target;
            lastSwitch = now;
            retargetCursor = 0;
            shotsAtTarget = 0;
            hardAim = chooseHardAim();
            lastVisibleAim = null;
            awareness = visibility(target);
            confirmAt = now + confirmationTicks(target, now);
            scheduleRetarget(now);
            shotsInBurst = 0;
            burstSize = 0;
            trace(now, "retarget", target == recentAttacker ? "attacker" : "threat", target.position());
            return;
        }
    }

    private double threatScore(LivingEntity target, int now) {
        double injury = 1 - target.getHealth() / Math.max(1, target.getMaxHealth());
        boolean armed = com.tacz.guns.api.item.IGun.getIGunOrNull(target.getMainHandItem()) != null;
        Vec3 towardBot = bot.getEyePosition().subtract(target.getEyePosition()).normalize();
        double aimThreat = armed ? Math.max(0, (target.getLookAngle().dot(towardBot) - .8) * 25) : 0;
        double pressure = target == recentAttacker && now < attackerUntil
                ? (now < pressureUntil ? 12 : 7) + (pvpActive() ? dmTier.retargetBonus() : 0) : 0;
        double protectionPenalty = pvpActive()
                ? DeathmatchTactics.targetProtectionPriorityPenalty(isProtectedTarget(target)) : 0;
        return bot.distanceTo(target) - intel.score(target, now, bot.getEyePosition()) - injury * 4 - aimThreat - pressure - (armed ? 2 : 0) + protectionPenalty;
    }

    private boolean evadeGrenade(int now) {
        if (now >= nextGrenadeCheck) {
            nextGrenadeCheck = now + 2 + Math.floorMod(bot.getId(), 2);
            var threat = GrenadeManager.nearbyBotThreat(level, bot.position());
            boolean same = threat != null && grenadeThreat != null && grenadeThreat.id().equals(threat.id());
            if (threat == null || !same && !threat.audible()
                    && !canSee(bot.getEyePosition(), threat.projectile())) {
                grenadeThreat = null;
                escape = null;
            } else {
                boolean reachedInsideBlast = escape != null && bot.distanceToSqr(escape) < 1.35
                        && bot.distanceToSqr(threat.position()) <= threat.radius() * threat.radius();
                if (!same || escape == null || reachedInsideBlast
                        || grenadeThreat.position().distanceToSqr(threat.position()) > 4) {
                    cancelGrenade(now);
                    escape = grenadeEscape(threat);
                    if (!same) trace(now, "grenade_evade", escape == null ? "brace" : "move", threat.position());
                }
                grenadeThreat = threat;
                zones.threat(threat, now);
            }
        }
        if (grenadeThreat == null) {
            return false;
        }
        if (state != State.EVADE) {
            stop();
            tasks.path = now;
        }
        state = State.EVADE;
        boolean moving = escape != null && bot.distanceToSqr(escape) > 1.35;
        if (moving) moveAndWatch(escape, now);
        else stop();
        if (grenadeThreat.flash()) turnToward(bot.getEyePosition().scale(2).subtract(grenadeThreat.position()));
        return true;
    }

    private Vec3 grenadeEscape(GrenadeManager.BotThreat threat) {
        if (threat.ticks() < 5) return null;
        Vec3 origin = bot.position();
        Vec3 away = origin.subtract(threat.position()).multiply(1, 0, 1).normalize();
        if (away.lengthSqr() < .01) away = bot.getLookAngle().multiply(-1, 0, -1).normalize();
        Vec3 side = new Vec3(-away.z, 0, away.x);
        double step = Math.clamp(threat.ticks() * .20, 1.5, 6);
        for (var direction : List.of(away, away.add(side).normalize(), away.subtract(side).normalize())) {
            Vec3 point = origin.add(direction.scale(step));
            if (point.distanceToSqr(threat.position()) > origin.distanceToSqr(threat.position())
                    && walkable(point)) return point;
        }
        return selectCover(threat.position());
    }

    private void engage(Vec3 point, int now) {
        double distance = bot.distanceTo(candidate);
        if (pvpActive() && DeathmatchTactics.shouldHoldFireOnProtected(isProtectedTarget(candidate))) {
            // Keep tracking and spacing on spawn-protected enemies without wasting ammo.
            state = State.AIM;
            maintainCombatMovement(point, now);
            turnAimToward(point);
            holdFire(now, "target_spawn_protected", point);
            return;
        }
        if (pvpActive() && bot.usingSidearm() && bot.emptyMagazine()) {
            bot.switchBackToPrimary(now);
        } else if (pvpActive() && DeathmatchTactics.shouldSwapToSidearmForSniper(
                dmTier, weaponStyle, bot.isManualActionSniper(), bot.usingSidearm(), bot.hasLoadedSpare(), distance)
                && (bot.coolingDown() || distance <= dmTier.closeSniperSwapDist() * 0.7)) {
            if (bot.switchToSidearm(now)) {
                state = State.ENGAGE;
                turnAimToward(point);
                nextShot = now + 2;
                return;
            }
        }
        if (actions.spacing(candidate, distance, now, squadOrder == SquadOrder.HOLD)
                && now >= nextCombatStep && bot.getNavigation().isDone()) {
            nextCombatStep = now + 16;
            Vec3 spacing = BotActions.space(bot, candidate, this::walkable);
            if (spacing != null) {
                navigate(spacing, now);
                trace(now, "maneuver", "close_contact_spacing", spacing);
            }
        }
        boolean reloading = bot.reloadIfNeeded(now, false);
        if (!reloading && bot.emptyMagazine() && candidate instanceof TrainingBot enemy
                && enemy.emptyMagazine() && !enemy.isReloading()
                && now - lastHostileShot >= 24 && now >= pressureUntil && now >= hitPenaltyUntil) {
            reloading = bot.reloadIfNeeded(now, true);
        }
        if (bot.emptyMagazine()) {
            if (emptyMagazineSince < 0) emptyMagazineSince = now;
            if (!reloading && now - emptyMagazineSince >= 18) reloading = bot.reloadIfNeeded(now, true);
        } else emptyMagazineSince = -1;
        if (!reloading && bot.emptyMagazine()) {
            if (now >= reloadCoverAt) {
                reloadCoverAt = now + 16;
                retreat = selectCover(point);
                if (retreat == null && squadOrder != SquadOrder.HOLD) retreat = reposition(point, distance);
                peek = null;
            }
            state = State.COVER;
            if (retreat == null) stop();
            else moveAndWatch(retreat, now);
            turnAimToward(point);
            holdFire(now, "seeking_reload_cover", point);
            return;
        }
        if (bot.getHealth() < bot.getMaxHealth() * .35f && now >= retreatReady) {
            retreatReady = now + 90;
            Vec3 coverPoint = selectCover(point);
            if (coverPoint != null) {
                retreat = coverPoint;
                peek = null;
                plannedCombatMove = true;
                recoveryEnds = Math.max(recoveryEnds, now + 35);
                trace(now, "retreat", "low_health", retreat);
            }
        }
        if (!reloading && now < allyContactUntil && now >= supportUntil && now >= nextTeamAdvance
                && now >= recoveryEnds && squadOrder != SquadOrder.HOLD) {
            nextTeamAdvance = now + 45;
            var step = reposition(point, distance);
            if (step != null) {
                retreat = step;
                peek = null;
                plannedCombatMove = true;
                recoveryEnds = now + 12;
                trace(now, "maneuver", "ally_covering", step);
            }
        }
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
                if (now < allyContactUntil && now >= supportUntil
                        && random().nextDouble() < tuning.flankOnTeamContact().get()) {
                    retreat = reposition(point, distance);
                } else if (now < pressureUntil && random().nextDouble() < setting(BotDifficulty.COVER, tuning.coverUnderPressure().get())) {
                    retreat = selectCover(point);
                }
                plannedCombatMove = true;
            }
            if (retreat == null && now >= nextCombatStep && now >= supportUntil && squadOrder != SquadOrder.HOLD) {
                nextCombatStep = now + 20;
                retreat = combatStep(point, distance);
            }
            if (retreat != null) moveAndWatch(retreat, now);
            else maintainCombatMovement(point, now);
            return;
        }
        retreat = null;
        peek = null;
        plannedCombatMove = false;
        state = State.ENGAGE;
        if (reloading) {
            maintainCombatMovement(point, now);
            turnAimToward(point);
            return;
        }
        if (pvpActive() && now >= dmNextStopCheck && distance >= 4.0 && distance <= weaponStyle.maxRange + 4.0) {
            dmNextStopCheck = now + dmTier.stopWindowTicks() + 10 + random().nextInt(10);
            if (random().nextDouble() < dmTier.counterStrafeChance()) {
                dmStopUntil = now + dmTier.stopWindowTicks();
                stop();
            }
        }
        if (pvpActive() && now < dmStopUntil) {
            stop();
        } else {
            maintainCombatMovement(point, now);
        }
        if (now < hitPenaltyUntil || now < nextShot) {
            turnAimToward(point);
            return;
        }
        boolean moving = bot.getDeltaMovement().horizontalDistanceSqr() > 0.012;
        var head = candidate.getEyePosition();
        boolean aimHead = hardAim && shotsInBurst == 0 && distance >= 3 && distance < 22
                && canSee(bot.getEyePosition(), head) && blocksClear(bot.getEyePosition(), head);
        Vec3 aim = aimHead ? head : point;
        if (distance >= 12 && observedVelocity.horizontalDistanceSqr() > .0064) {
            Vec3 velocity = observedVelocity.lengthSqr() > .16 ? observedVelocity.normalize().scale(.4) : observedVelocity;
            Vec3 lead = aim.add(velocity.scale(bot.bulletTravelTicks(distance) * .8));
            if (blocksClear(bot.getEyePosition(), lead)) aim = lead;
        }
        aimState.planned = aim;
        if (!turnAimToward(aim) || now < nextShot || !blocksClear(bot.getEyePosition(), aim)) return;
        if (shotsAtTarget > 0 && shotsInBurst == 0 && distance >= 8 && awareness >= .85
                && tryGrenade(candidate.position(), false, now)) return;
        float movementError = moving ? (profile == BotProfile.BOSS ? 1.35f : 1.5f) : 1.0f;
        float error = (float) setting(BotDifficulty.ERROR, tuning.error().get()) * movementError * (bot.onGround() ? 1.0f : 1.55f)
                * (candidate.onGround() ? 1.0f : 1.25f)
                * (candidate.getDeltaMovement().horizontalDistanceSqr() > .025 ? 1.22f : 1.0f)
                * (now < pressureUntil ? 1.65f : 1.0f)
                * (now < panicUntil ? 1.35f : 1.0f)
                * (bot.getHealth() < bot.getMaxHealth() * .35f ? 1.25f : 1.0f);
        error = aimState.feedback(aimError(error, distance, now));
        boolean bossPressure = profile == BotProfile.BOSS && distance < 18;
        boolean automaticBurst = bot.automaticWeapon() && distance <= bot.shortBurstRange();
        if (pvpActive() && automaticBurst && shotsInBurst == 0 && distance >= 6.0 && distance <= 28.0
                && !moving && random().nextDouble() < dmTier.crouchSprayChance()) {
            bot.setDmCrouchUntil(now + dmTier.crouchSprayTicks());
        }
        if (pvpActive()) {
            error = DeathmatchTactics.firingError(error, distance, weaponStyle, moving,
                    bot.isDmCrouching(now), shotsInBurst, dmTier);
        }
        int interval = Math.max(3, (int) setting(BotDifficulty.INTERVAL, tuning.shotInterval().get())
                / (distance < 24 ? 2 : 1));
        Vec3 aimOffset = aim.subtract(bot.getEyePosition());
        float pitch = pitchTo(aimOffset) + scatter(error);
        float yaw = yawTo(aimOffset) + scatter(error);
        if (allyInFiringLine(pitch, yaw, distance + 1)) {
            holdFire(now, "ally_in_line", aim);
            nextShot = now + 4;
            return;
        }
        if (!bot.shootAt(pitch, yaw, now)) {
            holdFire(now, bot.weaponStatus(), aim);
            nextShot = now + (automaticBurst && bot.coolingDown() ? 1 : 2);
            return;
        }
        lastHoldReason = "";
        aimState.fired(now, bot.bulletTravelTicks(distance));
        shotsAtTarget++;
        if (!automaticBurst) {
            shotsInBurst = 0;
            burstSize = 0;
            nextShot = now + interval + random().nextInt(3);
            return;
        }
        if (burstSize == 0) {
            trace(now, "burst", aimHead ? "visible_head" : "visible_body", aim);
            int confidenceBonus = awareness >= .85 && error <= 2.5f ? 1 : 0;
            int base = (distance < 12 ? 5 + profile.ordinal() : distance < 24 ? 4 : 3)
                    + confidenceBonus + random().nextInt(2);
            if (bossPressure) base += 5;
            double control = Mth.clamp(1.3 - error * .055, .55, 1);
            double dmBurst = pvpActive() ? weaponStyle.burstScale : 1.0;
            int length = (int) Math.round(base * control * dmBurst * setting(BotDifficulty.BURST, tuning.burstScale().get()));
            burstSize = distance >= 18 ? Math.clamp(length, 3, 5) : Math.max(2, length);
        }
        // TaCZ owns the weapon's minimum interval. Poll each server tick during a burst.
        nextShot = now + 1;
        if (++shotsInBurst >= burstSize) {
            shotsInBurst = 0;
            burstSize = 0;
            int recovery = tuning.recovery().get() - (bossPressure ? 4 : 0);
            recoveryEnds = now + Math.clamp(recovery, bossPressure ? 4 : 10, 24);
            nextShot = recoveryEnds + random().nextInt(bossPressure ? 3 : 5);
        }
    }

    private float aimError(float base, double distance, int now) {
        if (distance < 3 && !pvpActive()) return 0;
        double physicalSpread = bot.aimSpreadScale() * (.11 + Math.pow(distance, 1.25) * .0037);
        double burstExpansion = 1 + Math.min(shotsInBurst, 6) * .12;
        double correction = 1 - Math.min(shotsAtTarget, 8) * .025;
        double difficulty = 1 + (BotProfile.BOSS.ordinal() - profile.ordinal()) * .28;
        float limit = (float) Math.toDegrees(Math.atan2(physicalSpread * burstExpansion * correction * difficulty, distance));
        float panic = now < panicUntil ? Math.min(hitOffset * .03f, limit * .30f) : 0;
        float firstShot = pvpActive() ? 1f : hardAim ? .62f : .78f;
        return Math.min(base, limit) * (shotsInBurst == 0 ? firstShot : 1f) + panic;
    }

    private void suppress(int now) {
        if (!bot.automaticWeapon() || bot.emptyMagazine() || now < hitPenaltyUntil || squadOrder == SquadOrder.RETREAT
                || (profile != BotProfile.BOSS && squadRole != SquadRole.SUPPORT && now >= pressureUntil)) return;
        if (suppressedContact != lastVisualTick) {
            suppressedContact = lastVisualTick;
            suppressionEnds = now + SUPPRESSION_TICKS;
            suppressShots = 0;
            suppressIndex = 0;
            Vec3 forward = lastVisibleAim.subtract(bot.position()).multiply(1, 0, 1).normalize();
            Vec3 side = new Vec3(-forward.z, 0, forward.x).scale(1.1);
            suppressPoints = List.of(lastVisibleAim, lastVisibleAim.add(side), lastVisibleAim.subtract(side));
        }
        if (now >= suppressionEnds || suppressShots >= MAX_SUPPRESSION_SHOTS || now < nextShot
                || bot.getEyePosition().distanceToSqr(lastVisibleAim) > 35 * 35) return;
        Vec3 aim = suppressPoints.get(suppressIndex);
        for (int i = 0; i < suppressPoints.size() && !blocksClear(bot.getEyePosition(), aim); i++) {
            suppressIndex = (suppressIndex + 1) % suppressPoints.size();
            aim = suppressPoints.get(suppressIndex);
        }
        if (!blocksClear(bot.getEyePosition(), aim) || !turnAimToward(aim)) return;
        Vec3 offset = aim.subtract(bot.getEyePosition());
        float pitch = pitchTo(offset);
        float yaw = yawTo(offset);
        if (allyInFiringLine(pitch, yaw, offset.length() + 1)) return;
        if (bot.shootAt(pitch, yaw, now)) {
            suppressShots++;
            suppressIndex = (suppressIndex + 1) % suppressPoints.size();
            trace(now, "suppress", "last_visible_lane", aim);
        }
        nextShot = now + (bot.coolingDown() ? 1 : 3);
    }

    private static float pitchTo(Vec3 offset) {
        return (float) -Math.toDegrees(Math.atan2(offset.y, offset.horizontalDistance()));
    }

    private static float yawTo(Vec3 offset) {
        return (float) Math.toDegrees(Math.atan2(-offset.x, offset.z));
    }

    private boolean holdOrPeek(int now) {
        if (retreat == null) return false;
        Vec3 threat = lastSeen.add(0, 1.2, 0);
        boolean usingCover = heldCover != null && retreat.equals(heldCover.hide());
        if (usingCover) coverReservedUntil = now + 60;
        if (usingCover && (now >= coverCheckedAt || now % 10 == Math.floorMod(bot.getId(), 10)
                && (!BotNavigation.clears(bot, net.minecraft.world.entity.Pose.STANDING, heldCover.exit())
                || BotNavigation.fireDanger(level, heldCover.hide())))) {
            if (!work.canPath()) { coverCheckedAt = now + 1; return false; }
            boolean reachable = walkable(heldCover.peek()) && walkable(heldCover.exit());
            if (!reachable && !work.canPath()) { coverCheckedAt = now + 1; return false; }
            coverCheckedAt = now + 60;
            if (!reachable || !validCover(retreat, threat, now, nearbyAllies())
                    || !blocksClear(heldCover.peek().add(0, bot.getEyeHeight(), 0), threat)
                    || !BotNavigation.standable(bot, heldCover.exit())) {
                exposedCover.put(BlockPos.containing(retreat), now + 90);
                trace(now, "cover_abandoned", "exposed_or_blocked", retreat);
                heldCover = null;
                peek = null;
                retreat = selectCover(threat);
                if (retreat == null) { stop(); return false; }
                moveAndWatch(retreat, now);
                return true;
            }
        }
        if (nearOnFloor(retreat, 2.5)
                && !blocksClear(lastSeen.add(0, 1.2, 0), bot.getEyePosition())) {
            boolean waitingForSafety = bot.emptyMagazine()
                    && (now - lastVisualTick < 4 || now < hitPenaltyUntil);
            if (waitingForSafety || bot.reloadIfNeeded(now, true) && bot.isReloading()) {
                stop();
                return true;
            }
        }
        if (now < recoveryEnds) {
            if (!nearOnFloor(retreat, 1.35)) moveAndWatch(retreat, now);
            else {
                stop();
                turnToward(lastSeen.add(0, 1.2, 0));
            }
            return true;
        }
        if (peek == null && now < peekRetry) return false;
        if (peek == null) {
            peekRetry = now + 25;
            Vec3 enemy = lastSeen.add(0, 1.2, 0);
            peek = heldCover != null && retreat.equals(heldCover.hide()) ? heldCover.peek() : coverExit(retreat, enemy);
            if (peek != null) trace(now, "peek", "cover_edge", peek);
        }
        if (peek == null || nearOnFloor(peek, 1.35) || now >= peekRetry) {
            peek = null;
            return false;
        }
        moveAndWatch(peek, now);
        turnToward(lastSeen.add(0, 1.2, 0));
        return true;
    }

    private void holdFire(int now, String reason, Vec3 aim) {
        if (!debug.recording() || reason.equals(lastHoldReason) && now < nextHoldTrace) return;
        trace(now, "hold_fire", reason, aim);
        lastHoldReason = reason;
        nextHoldTrace = now + 40;
    }

    private boolean allyInFiringLine(float pitch, float yaw, double distance) {
        if (bot.getTeam() == null) return false;
        Vec3 origin = bot.getEyePosition();
        Vec3 end = origin.add(Vec3.directionFromRotation(pitch, yaw).scale(distance));
        var area = new net.minecraft.world.phys.AABB(origin, end).inflate(.3);
        return !level.getEntitiesOfClass(LivingEntity.class, area, ally -> ally != bot && ally.isAlive()
                && bot.isAlliedTo(ally) && intersectsShot(ally, origin, end)).isEmpty();
    }

    private static boolean intersectsShot(LivingEntity ally, Vec3 origin, Vec3 end) {
        var hitbox = ally.getBoundingBox().inflate(.12);
        return hitbox.contains(origin) || hitbox.clip(origin, end).isPresent();
    }

    private boolean tryGrenade(Vec3 contact, boolean behindCover, int now) {
        if (pvpActive() && !DeathmatchTactics.allowGrenade(dmTier, dmGrenadesUsed, now, dmNextGrenadeAt)) return false;
        if (grenadeUsed && !bot.configuredUtilities() || setting(BotDifficulty.GRENADE, tuning.grenades().get()) <= 0 || now < nextGrenadeAttempt || now < hitPenaltyUntil) return false;
        if (setting(BotDifficulty.GRENADE, tuning.grenades().get()) < random().nextDouble()) {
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
        if (pvpActive()) {
            dmGrenadesUsed++;
            dmNextGrenadeAt = now + dmTier.grenadeCooldownTicks();
        }
        nextGrenadeAttempt = now + 35 + random().nextInt(20);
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

    private void maintainCombatMovement(Vec3 aim, int now) {
        if (squadOrder == SquadOrder.HOLD || now < supportUntil || actions.inCloseRange(candidate)) return;
        if (now < zigUntil && !bot.getNavigation().isDone() && destination != null && !bot.horizontalCollision) {
            navigate(destination, now);
            return;
        }
        if (!bot.getNavigation().isDone() && destination != null && now < nextCombatStep) {
            navigate(destination, now);
            return;
        }
        if (now < nextCombatStep) return;
        zigUntil = 0;
        double distance = bot.distanceTo(candidate);
        Vec3 step = combatStep(candidate.position(), distance);
        nextCombatStep = now + (step == null ? 6 : profile == BotProfile.BOSS ? 10 : 18);
        if (step != null && blocksClear(step.add(0, bot.getEyeHeight(), 0), aim)) navigate(step, now);
        else if (step != null && (distance >= 18 || state == State.ENGAGE)) navigate(step, now);
    }

    private Vec3 combatStep(Vec3 enemy, double distance) {
        if (pvpActive() && weaponStyle == DeathmatchTactics.WeaponStyle.SNIPER) {
            int spacing = DeathmatchTactics.desiredSpacing(weaponStyle, distance);
            if (spacing == 0) return null;
            if (spacing < 0) {
                var cover = selectCover(enemy);
                if (cover != null) return cover;
                Vec3 away = bot.position().subtract(enemy).multiply(1, 0, 1).normalize().scale(4);
                Vec3 fallback = bot.position().add(away);
                return walkable(fallback) ? fallback : null;
            }
        }
        if (squadRole == SquadRole.SNIPER) {
            if (distance >= 18) return null;
            var cover = selectCover(enemy);
            if (cover != null) return cover;
            Vec3 away = bot.position().subtract(enemy).multiply(1, 0, 1).normalize().scale(4);
            Vec3 fallback = bot.position().add(away);
            return walkable(fallback) ? fallback : null;
        }
        Vec3 toward = enemy.subtract(bot.position()).multiply(1, 0, 1).normalize();
        Vec3 side = new Vec3(-toward.z, 0, toward.x).scale(strafeLeft ? 2.4 : -2.4);
        boolean zigzag = distance >= 12 && !bot.isProne() && !bot.horizontalCollision;
        Vec3 advance;
        if (pvpActive()) {
            int spacing = DeathmatchTactics.desiredSpacing(weaponStyle, distance);
            double weight = dmTier.rangeControlWeight();
            advance = spacing > 0 ? toward.scale(3.1 * weight)
                    : spacing < 0 ? toward.scale(-2.6 * weight)
                    : zigzag ? toward.scale(0.8) : Vec3.ZERO;
        } else {
            advance = distance > 18 ? toward.scale(3.1) : zigzag ? toward.scale(1.2) : Vec3.ZERO;
        }
        for (Vec3 offset : List.of(advance.add(side), advance.subtract(side))) {
            Vec3 point = bot.position().add(offset);
            if (zones.cost(bot.position(), point, level.getServer().getTickCount()) < 1 && walkable(point)) {
                if (offset.dot(side) > 0) strafeLeft = !strafeLeft;
                if (zigzag) zigUntil = level.getServer().getTickCount() + 20;
                return point;
            }
        }
        if (distance > 18) {
            Vec3 point = bot.position().add(advance);
            if (walkable(point)) return point;
        }
        return reposition(enemy, distance);
    }

    private Vec3 reposition(Vec3 enemy, double distance) {
        if (distance < 14) {
            Vec3 toward = enemy.subtract(bot.position());
            Vec3 side = new Vec3(-toward.z, 0, toward.x).normalize().scale(random().nextBoolean() ? 2.5 : -2.5);
            for (var offset : List.of(side, side.scale(-1), new Vec3(-toward.x, 0, -toward.z).normalize().scale(2))) {
                var point = bot.position().add(offset);
                if (walkable(point)) return point;
            }
        }
        var candidate = selectCover(enemy);
        return candidate != null ? candidate : reachableNearby(bot.position(), 2, 4);
    }

    private record CoverPosition(Vec3 hide, Vec3 peek, Vec3 exit) {}

    private Vec3 selectCover(Vec3 enemy) {
        int now = level.getServer().getTickCount();
        exposedCover.values().removeIf(until -> until <= now);
        var allies = nearbyAllies();
        if (heldCover != null && now < coverReservedUntil && validCover(heldCover.hide(), enemy, now, allies)) {
            coverReservedUntil = now + 60;
            return heldCover.hide();
        }
        heldCover = null;
        var candidates = new ArrayList<>(cover);
        var centre = bot.position();
        if (candidates.isEmpty()) {
            for (Direction direction : Direction.Plane.HORIZONTAL) {
                var offset = new Vec3(direction.getStepX(), 0, direction.getStepZ());
                candidates.add(centre.add(offset.scale(3)));
                candidates.add(centre.add(offset.scale(5)));
            }
        }
        double preferredRange = squadRole == SquadRole.SNIPER ? 26 : squadRole == SquadRole.SUPPORT ? 18 : 12;
        var ranked = candidates.stream().filter(point -> bot.distanceToSqr(point) <= 24 * 24
                        && validCover(point, enemy, now, allies))
                .sorted(Comparator.comparingDouble(point -> {
                    double enemyDistance = point.distanceTo(enemy);
                    double exposure = blocksClear(enemy, point.add(0, .7, 0)) ? 12 : 0;
                    return bot.distanceToSqr(point) + routeCost(bot.position(), point, now) * 4 + exposure + Math.abs(enemyDistance - preferredRange) * 1.5;
                })).limit(6).toList();
        for (Vec3 point : ranked) {
            if (!walkable(point)) continue;
            var edge = coverExit(point, enemy);
            if (edge == null) continue;
            Vec3 away = point.subtract(enemy).multiply(1, 0, 1).normalize();
            Vec3 escape = point.add(away.scale(2.5));
            if (!blocksClear(point.add(0, 1.1, 0), escape.add(0, 1.1, 0)) || !walkable(escape)) {
                escape = point.subtract(edge.subtract(point));
                if (!blocksClear(point.add(0, 1.1, 0), escape.add(0, 1.1, 0)) || !walkable(escape)) continue;
            }
            heldCover = new CoverPosition(point, edge, escape);
            coverCheckedAt = now + 60;
            coverReservedUntil = now + 60;
            trace(now, "cover_selected", "hidden_with_peek_and_exit", point);
            return point;
        }
        return null;
    }

    private List<TrainingBot> nearbyAllies() {
        return bot.getTeam() == null ? List.of() : level.getEntitiesOfClass(TrainingBot.class,
                bot.getBoundingBox().inflate(24), ally -> ally != bot && ally.isAlive() && bot.isAlliedTo(ally));
    }

    private boolean validCover(Vec3 point, Vec3 enemy, int now, List<TrainingBot> allies) {
        return exposedCover.getOrDefault(BlockPos.containing(point), 0) <= now && inArea(point)
                && BotNavigation.standable(bot, point) && !blocksClear(enemy, point.add(0, 1.35, 0))
                && allies.stream().noneMatch(ally -> ally.distanceToSqr(point) < 4 || ally.brain.heldCover != null && now < ally.brain.coverReservedUntil
                        && ally.brain.heldCover.hide().distanceToSqr(point) < 4);
    }

    private Vec3 coverExit(Vec3 coverPoint, Vec3 enemy) {
        Vec3 direction = enemy.subtract(coverPoint).multiply(1, 0, 1).normalize();
        Vec3 offset = new Vec3(-direction.z, 0, direction.x).scale(1.8);
        for (var position : List.of(coverPoint.add(offset), coverPoint.subtract(offset))) {
            Vec3 eye = position.add(0, bot.getEyeHeight(), 0);
            Vec3 coveredEye = coverPoint.add(0, bot.getEyeHeight(), 0);
            if (blocksClear(coveredEye, eye) && canSee(eye, enemy) && blocksClear(eye, enemy)
                    && walkable(position)) return position;
        }
        return null;
    }

    private float scatter(float range) {
        return (random().nextFloat() + random().nextFloat() - 1) * range;
    }

    private double visibility(LivingEntity player) {
        Vec3 offset = player.getEyePosition().subtract(bot.getEyePosition());
        double distance = offset.length() / sightRange();
        double distanceFactor = 1.18 - Math.min(1, distance * distance) * 0.70;
        double angle = Math.max(0.18, aimDirection().dot(offset.normalize()));
        int light = level.getMaxLocalRawBrightness(player.blockPosition());
        double lightFactor = 0.42 + 0.58 * light / 15;
        double posture = player.isVisuallyCrawling() ? .46
                : player.isCrouching() ? .62 : player.isSprinting() ? 1.14 : 1.0;
        double vegetation = level.getBlockState(player.blockPosition()).is(BlockTags.LEAVES)
                || level.getBlockState(BlockPos.containing(player.getEyePosition())).is(BlockTags.LEAVES) ? .45 : 1;
        double weather = level.isThundering() ? .70 : level.isRaining() ? .85 : 1.0;
        return exposure * (.8 + .2 * partConfidence) * Mth.clamp(.43 * distanceFactor * angle * lightFactor * posture * vegetation * weather, .015, .62);
    }

    private boolean insideCone(LivingEntity player) {
        Vec3 direction = player.getEyePosition().subtract(bot.getEyePosition()).normalize();
        return aimDirection().dot(direction) >= Math.cos(Math.toRadians(setting(BotDifficulty.FOV, profile.fov) / 2.0));
    }

    private Vec3 visiblePoint(LivingEntity player) {
        if (bot.hasEffect(MobEffects.BLINDNESS)) return null;
        if (player == sampledTarget) return sampledPoint;
        long started = work.measure();
        Vec3 visible = rayVisiblePoint(player);
        work.sight(started);
        sampledTarget = player;
        sampledPoint = visible;
        return visible;
    }

    // Cleared at each decision. Acquisition and engagement can ask about the same target.
    private LivingEntity sampledTarget;
    private Vec3 sampledPoint;
    private double exposure;
    private double partConfidence = 1;
    private int sampleRotation;

    private Vec3 rayVisiblePoint(LivingEntity player) {
        Vec3 origin = bot.getEyePosition();
        Vec3 feet = player.position();
        double height = player.getBbHeight();
        Vec3 chest = feet.add(0, height * .62, 0);
        Vec3 head = player.getEyePosition();
        boolean torso = visiblePart(origin, chest);
        // Once recognized, a fresh clear torso ray suffices. Never reuse a previous tick's line of sight.
        if (torso && candidate == player && awareness >= 1 && Math.floorMod(level.getServer().getTickCount() + bot.getId(), 5) != 0) {
            visibilityState = BotVision.classify(1, 1);
            exposure = .4;
            partConfidence = intel.entry(player).parts.sample(1, 1, level.getServer().getTickCount());
            return chest;
        }
        boolean face = visiblePart(origin, head);
        int seen = (torso ? 1 : 0) | (face ? 2 : 0), tested = 3;
        Vec3 chosen = torso ? chest : face ? head : null;
        double weight = (torso ? .4 : 0) + (face ? .24 : 0);
        double sampled = .64;
        Vec3 offset = feet.subtract(origin);
        Vec3 side = new Vec3(-offset.z, 0, offset.x).normalize().scale(player.getBbWidth() * .44);
        int start = Math.floorMod(sampleRotation++, 3);
        for (int i = 0; i < 3 && work.extraRay(); i++) {
            Vec3 part = switch ((start + i) % 3) {
                case 0 -> feet.add(0, height * .74, 0).add(side);
                case 1 -> feet.add(0, height * .74, 0).subtract(side);
                default -> feet.add(0, height * .23, 0);
            };
            int bit = 4 << ((start + i) % 3);
            tested |= bit;
            sampled += .12;
            if (visiblePart(origin, part)) {
                seen |= bit;
                if (chosen == null) chosen = part;
                weight += .12;
            }
        }
        double confidence = intel.entry(player).parts.sample(seen, tested, level.getServer().getTickCount());
        visibilityState = BotVision.classify(seen, tested);
        exposure = weight / sampled;
        partConfidence = confidence;
        return chosen;
    }

    private boolean visiblePart(Vec3 origin, Vec3 point) {
        work.ray();
        return canSee(origin, point) && blocksClear(origin, point);
    }

    private boolean canSee(Vec3 origin, Vec3 target) {
        return knownChunks(origin, target) && !shielded(origin, target, 0);
    }

    // Use the same cover as flash(), including cloud dissipation before the fuse ends.
    boolean shielded(Vec3 origin, Vec3 target, int fuse) {
        return com.sandrone.cs2grenade.VisibilityGeometry.solidWallBetween(bot, origin, target, false)
                || GrenadeManager.smokeOccludesAfter(level, origin, target, true, fuse);
    }

    boolean knownChunks(Vec3 origin, Vec3 target) {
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

    boolean blocksClear(Vec3 origin, Vec3 target) {
        if (!knownChunks(origin, target)) return false;
        var hit = level.clip(new ClipContext(origin, target, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, bot));
        return hit.getType() == HitResult.Type.MISS;
    }

    // Raid combat has its own tick loop and does not run the ordinary PvP danger scan.
    void observeRaidSmoke(int now) {
        zones.observe(level, bot.position(), now);
    }

    private Vec3 smokeHold;
    private int retrySmokeAt, watchingSmokeAt = -1;

    boolean watchingSmoke(int now) { return watchingSmokeAt == now; }

    void holdSmoke(Vec3 goal, int now) {
        if (smokeHold == null || smokeHold.distanceToSqr(goal) > 1 || now >= retrySmokeAt) {
            retrySmokeAt = now + 10 + Math.floorMod(bot.getId(), 5);
            smokeHold = goal;
        }
        // Deliberately holding an angle must not count towards the collision recovery timeout.
        RaidMovement.brake(bot);
        pathProgress = null;
        watchingSmokeAt = now;
        turnToward(goal.add(0, 1.2, 0));
        bot.aimWeapon(!bot.isReloading() && !bot.emptyMagazine(), now);
    }

    void replanRaid(int now) {
        smokeHold = null;
        pathProgress = null;
        RaidMovement.brake(bot);
        raidRoute.reset();
        tasks.path = now;
    }

    void moveRaid(Vec3 goal, int now) {
        moveRaid(goal, now, false);
    }

    void moveRaid(Vec3 goal, int now, boolean roaming) {
        if (crewRoute != null && !roaming) {
            var post = crewRoute.waypoint(bot.position(), goal);
            if (post != goal && !wasRejected(post, now) && !bot.raid.dangerous(post, now)) goal = post;
        }
        if (roaming != avoidRoamExcluded) {
            avoidRoamExcluded = roaming;
            raidRoute.reset();
        }
        if (blocksRaidApproach(goal) || roaming && inRoamExcluded(goal)) {
            stop();
            raidRoute.reset();
            return;
        }
        if (BotNavigation.smoky(bot, goal) || smokeHold != null && now < retrySmokeAt
                && smokeHold.distanceToSqr(goal) <= 1 && !BotNavigation.smokeStep(bot, bot.position(), goal)) {
            holdSmoke(goal, now);
            return;
        }
        if (smokeHold != null) replanRaid(now);
        java.util.function.Predicate<Vec3> inside = strictRoamExclusion()
                ? p -> inArea(p) && !inRoamExcluded(p)
                : this::inArea;
        var step = raidRoute.next(bot.position(), goal, now, bot.getId(), inside,
                point -> wasRejected(point, now) || BotNavigation.smoky(bot, point)
                        || strictRoamExclusion() && inRoamExcluded(point),
                work::canPath, point -> pathSegment(point, now));
        if (step == null) {
            if (!BotNavigation.smokeStep(bot, bot.position(), goal)) holdSmoke(goal, now);
            else if (!bot.getNavigation().isDone()) stop();
            return;
        }
        moveAndWatch(step, now);
    }

    void moveAndWatch(Vec3 point, int now) {
        navigate(point, now);
        var path = bot.getNavigation().getPath();
        if (path != null && !path.isDone()) {
            turnToward(path.getNextEntityPos(bot).add(0, 1.1, 0));
        } else if (destination != null) {
            turnToward(destination.add(0, 1.1, 0));
        }
    }

    private void navigate(Vec3 requested, int now) {
        if (escapeStep != null && (now >= escapeUntil || bot.distanceToSqr(escapeStep) < .5)) {
            escapeStep = null;
            activePathRequest = null;
            tasks.path = now;
        }
        Vec3 point = escapeStep != null ? escapeStep : inArea(requested) ? requested : anchor;
        if (BotNavigation.smoky(bot, point) || strictRoamExclusion() && inRoamExcluded(point)) {
            stop();
            return;
        }
        if (rejectedGoal != null && now < retryGoalAt && rejectedGoal.distanceToSqr(point) < 1.0) return;
        if (escapeStep == null && reached(point, 1.35)) {
            stop();
            if (state == State.SEARCH || state == State.INVESTIGATE) {
                bot.setYRot(bot.getYRot() + 4);
                bot.setYHeadRot(bot.getYRot());
            }
            return;
        }
        var runningPath = bot.getNavigation().getPath();
        boolean changed = activePathRequest == null || activePathRequest.distanceToSqr(point) > 1
                || bot.mode == TrainingBot.Mode.EXPEDITION && !RaidMovement.sameFloor(activePathRequest, point);
        // Path indices restart on every repath. Only real horizontal displacement counts.
        // Keep short interruptions, but exclude deliberate holds and posture transitions.
        boolean resumed = now - lastMoveRequest > 5;
        lastMoveRequest = now;
        if (resumed || stallAnchor == null) {
            stallAnchor = bot.position();
            stallAnchorAt = now;
            wallSlideTicks = 0;
        } else if (bot.position().subtract(stallAnchor).horizontalDistanceSqr() > 1.5625) {
            stallAnchor = bot.position();
            stallAnchorAt = now;
            wallSlideTicks = 0;
            firstStall = 0;
            pathFailures = 0;
        } else if (waitingForPath(now)) {
            stallAnchorAt++;
        } else if (bot.horizontalCollision) {
            wallSlideTicks++;
        } else if (wallSlideTicks > 0) {
            wallSlideTicks--;
        }
        boolean moved = pathProgress == null || bot.position().subtract(pathProgress).horizontalDistanceSqr() > .16;
        if (moved || resumed) {
            if (moved && wallSlideTicks == 0 && now - stallAnchorAt < 20) {
                firstStall = 0;
                pathFailures = 0;
            }
            pathProgress = bot.position();
            progressAt = now;
        } else if (waitingForPath(now)) {
            progressAt++;
        }
        boolean shortStall = !moved && !resumed && !waitingForPath(now) && now - progressAt >= 12
                && now - progressAt >= (botBlockedAhead() ? 12 : bot.horizontalCollision ? 16 : 28);
        boolean slideStall = !resumed && !waitingForPath(now)
                && (wallSlideTicks >= 16 || bot.horizontalCollision && now - stallAnchorAt >= 28);
        boolean confined = tasks.timedOut(bot.position(), now, waitingForPath(now) || !work.canPath());
        if (shortStall || slideStall || confined) {
            if (!work.canPath()) return;
            if (firstStall == 0) firstStall = now;
            wallSlideTicks = 0;
            stallAnchor = bot.position();
            stallAnchorAt = now;
            bot.getNavigation().stop();
            if (now - firstStall >= 40 && relocateFromCollision(now)) return;
            if (!confined && escapeStep == null && now >= nextEscape && now - firstStall < 40) {
                if (tryEscape(point, now)) return;
                if (!work.canPath()) {
                    nextEscape = now + 1;
                    return;
                }
            }
            // An unsuccessful detour rejects the original goal, not the temporary side step.
            if (escapeStep != null) point = inArea(requested) ? requested : anchor;
            rejectedGoal = point;
            retryGoalAt = now + 45;
            trace(now, "navigation_fallback", "stalled_goal_rejected", point);
            stop();
            progressAt = now;
            if (state == State.PATROL) advancePatrol();
            else if (state == State.ROUTE) {
                nextRouteStep = now + 10;
                skipRoutePoint(now);
            }
            else if (state == State.SEARCH) {
                pursuitStep = null;
                if (searchPoint != null) visitedSearchPoints.add(searchPoint);
                searchPoint = null;
                nextSearchPoint = now + 5;
            }
            else if (state == State.INVESTIGATE) soundApproach = null;
            else if (state == State.RESUPPLY) {
                supplies.cancel();
            }
            else if (state == State.COVER) {
                retreat = null;
                plannedCombatMove = false;
            }
            tasks.path = now + 5;
            return;
        }
        if (runningPath != null && !runningPath.isDone()
                && ((now % 5 == Math.floorMod(bot.getId(), 5)
                && (bot.distanceToSqr(runningPath.getNextEntityPos(bot)) > 4 * 4
                || !BotNavigation.fireSafePath(level, bot.position(), runningPath)))
                || (avoidRoamExcluded && !roamExcluded.isEmpty()
                && !BotNavigation.roamSafePath(level, this::inRoamExcluded, bot.position(), runningPath, false)))) {
            stop();
            tasks.path = now;
            changed = true;
        }
        if (now < tasks.path || !level.hasChunkAt(BlockPos.containing(point))
                || !changed && !bot.getNavigation().isDone() || !work.canPath()) return;
        if (!changed && destination != null && reached(destination, 1.35)) {
            if ((destination.distanceToSqr(point) > 1.35
                    || bot.mode == TrainingBot.Mode.EXPEDITION && !RaidMovement.sameFloor(destination, point))
                    && bot.getNavigation().isDone()) {
                rejectedGoal = point;
                retryGoalAt = now + 20;
                stop();
                if (state == State.PATROL) advancePatrol();
                else if (state == State.ROUTE) routeStep = null;
                else if (state == State.SPAWN_SEARCH) spawnStep = null;
                tasks.path = now + 2;
            }
            return;
        }
        var path = completePath(point);
        Vec3 actual = point;
        if (path == null) {
            if (!work.canPath()) return;
            // Both standing and compact routes failed. A smoke seal is temporary:
            // skip nearby-slot probes, jumps and the much longer rejected-goal cooldown.
            if (!BotNavigation.smokeStep(bot, bot.position(), point)) {
                holdSmoke(point, now);
                return;
            }
            trace(now, "navigation_fallback", "direct_path_incomplete", point);
            // Skip the failed target and reuse the first reachable path, including steps and slopes.
            int[] attempts = {0};
            var failedBlock = BlockPos.containing(point);
            var nearbyPath = new net.minecraft.world.level.pathfinder.Path[1];
            actual = BotNavigation.nearby(point, adjacent -> {
                if (!work.canPath() || attempts[0] >= 4 || failedBlock.equals(BlockPos.containing(adjacent))
                        || !inArea(adjacent) || (avoidRoamExcluded && inRoamExcluded(adjacent))
                        || bot.mode == TrainingBot.Mode.EXPEDITION && reached(adjacent, 1.35)
                        || !BotNavigation.standable(bot, adjacent)) return false;
                attempts[0]++;
                nearbyPath[0] = completePath(adjacent);
                return nearbyPath[0] != null;
            });
            path = nearbyPath[0];
            if (path != null) trace(now, "navigation_fallback", "goal_snapped", actual);
        }
        // The accepted fox path already goes around the actual smoke voxels. A second
        // detour based on a bounding sphere can send it back to the opposite flank.
        boolean avoidsSmoke = path != null && BotNavigation.activeSmoke(bot);
        Vec3 hazardDetour = null;
        if (path != null && changed && escapeStep == null && state != State.EVADE && state != State.FIRE_ESCAPE
                && bot.distanceToSqr(point) > 36 && zones.cost(bot.position(), point, now, avoidsSmoke) >= 1) {
            // One bounded detour; keep the original path if no alternative is reachable.
            Vec3 delta = point.subtract(bot.position()).multiply(1, 0, 1);
            Vec3 side = new Vec3(-delta.z, 0, delta.x).normalize().scale(4);
            Vec3 middle = bot.position().add(delta.normalize().scale(4));
            for (Vec3 via : List.of(middle.add(side), middle.subtract(side))) {
                if (!work.canPath() || !inArea(via) || (strictRoamExclusion() && inRoamExcluded(via))
                        || !BotNavigation.standable(bot, via)
                        || zones.cost(bot.position(), via, now, avoidsSmoke)
                        + zones.cost(via, point, now, avoidsSmoke)
                        >= zones.cost(bot.position(), point, now, avoidsSmoke)) continue;
                var alternative = completePath(via);
                if (alternative != null) {
                    path = alternative;
                    actual = via;
                    hazardDetour = via;
                    break;
                }
            }
        }
        if (path != null && bot.getNavigation().moveTo(path, state == State.EVADE || state == State.FIRE_ESCAPE
                ? 1.25 : setting(BotDifficulty.SPEED, .95))) {
            if (hazardDetour != null) {
                escapeStep = hazardDetour;
                escapeUntil = now + 40;
            }
            activePathRequest = escapeStep == null ? point : actual;
            destination = actual;
            pathFailures = 0;
            tasks.path = now + 5;
            return;
        }
        if (!work.canPath()) {
            tasks.path = now + 1;
            return;
        }
        tryJumpGap(point);
        if (++pathFailures >= 2) {
            rejectedGoal = point;
            retryGoalAt = now + 45;
            if (state == State.ROUTE) {
                routeStep = null;
                nextRouteStep = now + 5;
            }
        }
        tasks.path = now + 14;
    }

    private boolean relocateFromCollision(int now) {
        if (BotNavigation.standable(bot, bot.position())) return false;
        var landing = BotNavigation.spawnPosition(bot, bot.position());
        if (landing == null || !inArea(landing) || (strictRoamExclusion() && inRoamExcluded(landing))
                || BotNavigation.smoky(bot, landing) || !BotNavigation.smokeStep(bot, bot.position(), landing)
                || !blocksClear(bot.getEyePosition(), landing.add(0, bot.getEyeHeight(), 0))) return false;
        bot.teleportTo(landing.x, landing.y, landing.z);
        stop();
        firstStall = 0;
        pathFailures = 0;
        tasks.path = now + 1;
        trace(now, "unstuck", "relocated_from_invalid_node", landing);
        return true;
    }

    private boolean nearOnFloor(Vec3 point, double radiusSqr) {
        return bot.distanceToSqr(point) < radiusSqr
                && (bot.mode != TrainingBot.Mode.EXPEDITION || RaidMovement.sameFloor(bot.position(), point));
    }

    private boolean reached(Vec3 point, double horizontalSqr) {
        if (bot.mode == TrainingBot.Mode.EXPEDITION) {
            return (bot.onGround() || bot.isInLiquid()) && BotNavigation.arrived(bot.position(), point, horizontalSqr);
        }
        double dx = bot.getX() - point.x;
        double dz = bot.getZ() - point.z;
        return dx * dx + dz * dz <= horizontalSqr && Math.abs(bot.getY() - point.y) <= 1.5;
    }

    private boolean botBlockedAhead() {
        return !level.getEntitiesOfClass(TrainingBot.class, bot.getBoundingBox().inflate(0.9, 0.25, 0.9),
                other -> other != bot && other.isAlive()).isEmpty();
    }

    private boolean tryEscape(Vec3 blockedGoal, int now) {
        nextEscape = now + 20;
        Vec3 forward = blockedGoal.subtract(bot.position()).multiply(1, 0, 1).normalize();
        if (forward.lengthSqr() < .01) forward = bot.getLookAngle().multiply(1, 0, 1).normalize();
        if (forward.lengthSqr() < .01) forward = new Vec3(1, 0, 0);
        double bias = (bot.getId() & 1) == 0 ? 1 : -1;
        Vec3 back = forward.scale(-2);
        Vec3 side = new Vec3(-forward.z, 0, forward.x).scale(2 * bias);
        for (var offset : List.of(side, side.scale(-1), side.add(back.scale(.5)),
                side.scale(-1).add(back.scale(.5)), back)) {
            if (!work.canPath()) return false;
            Vec3 desired = bot.position().add(offset);
            Vec3 step = bot.mode == TrainingBot.Mode.EXPEDITION
                    ? BotNavigation.detourLanding(desired, this::safeDetour)
                    : safeDetour(desired) ? desired : null;
            if (step == null) continue;
            var detour = completePath(step);
            if (detour == null || !bot.getNavigation().moveTo(detour, setting(BotDifficulty.SPEED, .95))) continue;
            activePathRequest = destination = step;
            progressAt = now;
            escapeStep = step;
            escapeUntil = now + 16;
            tasks.path = now + 5;
            trace(now, "unstuck", "back_or_side", step);
            return true;
        }
        return false;
    }

    private boolean safeDetour(Vec3 step) {
        return inArea(step) && (!strictRoamExclusion() || !inRoamExcluded(step)) && !BotNavigation.smoky(bot, step)
                && !BotNavigation.fireDanger(level, step) && BotNavigation.standable(bot, step);
    }

    private void tryJumpGap(Vec3 target) {
        if (!bot.onGround() || bot.isInWater() || bot.distanceToSqr(target) > 36
                || Math.abs(target.y - bot.getY()) > .25) return;
        Vec3 origin = bot.position();
        Vec3 toward = target.subtract(origin).multiply(1, 0, 1).normalize();
        var ahead = Direction.getNearest(toward.x, 0, toward.z);
        Vec3 step = new Vec3(ahead.getStepX(), 0, ahead.getStepZ());
        if (toward.dot(step) < .9) return;
        var start = BlockPos.containing(origin);
        var gap = start.relative(ahead);
        var landing = start.relative(ahead, 2);
        if (!level.hasChunkAt(landing) || !level.hasChunkAt(gap) || !inArea(BotNavigation.landing(level, landing))
                || !level.getBlockState(gap.below()).isAir()
                || !level.getBlockState(landing.below()).isFaceSturdy(level, landing.below(), Direction.UP)) return;
        if (bot.mode == TrainingBot.Mode.EXPEDITION) {
            // Gap impulses bypass the ordinary node evaluator. Never use one across a gate or a zone boundary.
            if (!BotNavigation.smokeStep(bot, origin, origin.add(step.scale(2)))
                    || !BotNavigation.smokeStep(bot, origin.add(0, 1, 0), origin.add(step.scale(2)).add(0, 1, 0))) return;
            for (var cell : List.of(gap, landing)) {
                Vec3 feet = BotNavigation.landing(level, cell);
                if (!withinExpeditionBounds(feet) || blocksRaidApproach(feet) || (strictRoamExclusion() && inRoamExcluded(feet))
                        || BotNavigation.fireDanger(level, feet)
                        || !BotNavigation.clears(bot, bot.getPose(), feet)
                        || !BotNavigation.clears(bot, bot.getPose(), feet.add(0, 1, 0))) return;
            }
        }
        var box = bot.getBoundingBox();
        if (!level.noCollision(bot, box.move(step.add(0, 1, 0)))
                || !level.noCollision(bot, box.move(step.scale(2)))) return;
        bot.setDeltaMovement(step.scale(RaidMovement.directSpeed(bot, .30)).add(0, .42, 0));
        bot.hasImpulse = true;
    }

    void stop() {
        if (!bot.getNavigation().isDone()) bot.getNavigation().stop();
        zigUntil = 0;
        destination = null;
        activePathRequest = null;
        escapeStep = null;
        stallAnchor = null;
        wallSlideTicks = 0;
    }

    private Vec3 aimDirection() {
        return trackingAim ? Vec3.directionFromRotation(aimPitch, aimYaw) : bot.getLookAngle();
    }

    private boolean turnAimToward(Vec3 target) {
        int tick = level.getServer().getTickCount();
        if (tick < tasks.aim) return false;
        tasks.aim = tick + 1;
        if (!trackingAim) return turnToward(target);
        Vec3 offset = target.subtract(bot.getEyePosition());
        float yawChange = Mth.wrapDegrees(yawTo(offset) - aimYaw);
        float pitchChange = pitchTo(offset) - aimPitch;
        float speed = tuning.turn().get().floatValue();
        boolean close = candidate != null && closeContact(candidate);
        if (close) speed *= 1.25f;
        if (bot.isProne()) speed = Math.min(speed, 6);
        float dYaw = pvpActive() && !bot.isProne()
                ? DeathmatchTactics.smoothTurnDelta(yawChange, dmTier, close)
                : Mth.clamp(yawChange, -speed, speed);
        float dPitch = pvpActive() && !bot.isProne()
                ? DeathmatchTactics.smoothTurnDelta(pitchChange, dmTier, close)
                : Mth.clamp(pitchChange, -speed, speed);
        aimYaw += dYaw;
        aimPitch += dPitch;
        bot.setYRot(aimYaw);
        bot.setYHeadRot(aimYaw);
        bot.setXRot(aimPitch);
        return Math.abs(yawChange - dYaw) <= 2.5f && Math.abs(pitchChange - dPitch) <= 2.5f;
    }

    boolean turnToward(Vec3 target) {
        Vec3 delta = target.subtract(bot.getEyePosition());
        float yaw = (float) (Mth.atan2(delta.z, delta.x) * Mth.RAD_TO_DEG) - 90;
        float pitch = (float) (-Mth.atan2(delta.y, delta.horizontalDistance()) * Mth.RAD_TO_DEG);
        float yawChange = Mth.wrapDegrees(yaw - bot.getYRot());
        float pitchChange = pitch - bot.getXRot();
        float speed = tuning.turn().get().floatValue();
        boolean close = candidate != null && closeContact(candidate);
        if (close) speed *= 1.25f;
        if (bot.isProne()) speed = Math.min(speed, 6);
        float dYaw = pvpActive() && candidate != null && !bot.isProne()
                ? DeathmatchTactics.smoothTurnDelta(yawChange, dmTier, close)
                : Mth.clamp(yawChange, -speed, speed);
        float dPitch = pvpActive() && candidate != null && !bot.isProne()
                ? DeathmatchTactics.smoothTurnDelta(pitchChange, dmTier, close)
                : Mth.clamp(pitchChange, -speed, speed);
        bot.setYRot(bot.getYRot() + dYaw);
        bot.setYHeadRot(bot.getYRot());
        bot.setXRot(bot.getXRot() + dPitch);
        return Math.abs(yawChange - dYaw) <= 2.5f && Math.abs(pitchChange - dPitch) <= 2.5f;
    }

    String status() {
        return state + " · " + profile + " · " + bot.weaponStatus() + " · 巡逻点 " + patrol.size() + " · 掩体点 " + cover.size();
    }

    String overlay(int now) {
        return "#" + bot.getId() + " " + visibilityState + " " + (now < roleUntil ? duty : "-") + " miss=" + aimState.misses + " " + actions.describe(now, Math.max(tasks.decision, now)) + " " + work.remaining() + " " + String.format(Locale.ROOT, "%s · %s/%s · 视野 %.0fm/%.0f° 朝向 %.0f°/%.0f° · 警戒 %.0f%% / 确认 %.0f%% · %s · 上次 %s",
                bot.getName().getString(), profile, state, sightRange(), (double) profile.fov, bot.getYRot(), bot.getXRot(),
                100 * Math.max(alertAt(now), Math.max(0, quietAlert - (now - quietTick) * .01)), 100 * awareness,
                candidate == null ? "无目标" : candidate.getName().getString(), format(lastSeen))
                + " · " + squadRole + " · " + bot.weaponStatus() + " · 掩体 " + format(retreat)
                + " · 声源 " + (soundPoint == null ? "-" : soundKind + " " + format(soundPoint));
    }

    void recordSetup(int now) {
        if (!debug.recording()) return;
        var stack = bot.getMainHandItem();
        var gun = com.tacz.guns.api.item.IGun.getIGunOrNull(stack);
        trace(now, "bot_setup", gun == null ? "" : gun.getGunId(stack).toString(), anchor);
        if (trialSeed != null) trace(now, "trial_seed", trialSeed.toString(), bot.position());
    }

    private static String format(Vec3 point) {
        return point == null ? "-" : String.format(Locale.ROOT, "%.0f %.0f %.0f", point.x, point.y, point.z);
    }

    void trace(int now, String event, String reason, Vec3 point) {
        if (debug.recording()) debug.event(bot, profile, now, event, reason, point,
                candidate == null ? "" : candidate.getName().getString());
    }

    private record VisualMemory(LivingEntity target, Vec3 position, Vec3 movement, int observedAt,
                                double progress) {}
}
