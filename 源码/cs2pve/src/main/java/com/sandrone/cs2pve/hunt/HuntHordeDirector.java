package com.sandrone.cs2pve.hunt;

import com.sandrone.cs2coopmodels.CoopEnemyTracker;
import com.sandrone.cs2coopmodels.CoopProfile;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Stage-local waves, with a separate bounded queue for optional nests and boss summons. */
public final class HuntHordeDirector {
    public static final String MOB_TAG = "cs2_hunt_mob";
    public static final String ARCHETYPE_TAG_PREFIX = "cs2_hunt_type:";
    private static final double RANGE_SQ = 40.0 * 40.0;
    private static final int STUCK_TICKS = 160;
    private static final HuntConfig.EnemyDef WALKER = HuntConfig.EnemyDef.defaults().get("walker");

    private static final class TrackedMob {
        final HuntMob mob;
        final HuntWaves.Spawn spawn;
        Vec3 lastPos;
        int stuck;

        TrackedMob(HuntMob mob, HuntWaves.Spawn spawn) {
            this.mob = mob;
            this.spawn = spawn;
            lastPos = mob.position();
        }
    }

    private record Candidate(BlockPos pos, HuntConfig.EnemyDef def, int weight) {}

    private final HuntWaves waves = new HuntWaves();
    private final Map<UUID, TrackedMob> active = new HashMap<>();
    private final Random random = new Random();
    private int nextSpawnTick;
    private int blockedSince;

    public static boolean isHuntMob(Entity e) {
        return e instanceof HuntMob || e != null && e.getTags().contains(MOB_TAG);
    }

    public static String archetypeOf(Entity e) {
        if (e == null) return "walker";
        for (String tag : e.getTags()) {
            if (tag.startsWith(ARCHETYPE_TAG_PREFIX)) return tag.substring(ARCHETYPE_TAG_PREFIX.length());
        }
        return "walker";
    }

    public void loadStage(HuntMapDef.StageDef stage, HuntDifficulty diff, int playerCount, int nowTick) {
        clearAll();
        waves.load(Math.round(stage.waveBudget() * diff.spawnRateScale(playerCount)));
        nextSpawnTick = nowTick + 20;
    }

    public void enqueue(String enemyId, int count) { waves.enqueue(enemyId, "", count); }

    void reinforce(HuntMapDef.DestructibleDef nest) {
        for (int i = 0; i < 2; i++) {
            waves.enqueue(pick(nest.spawnPool()), nest.id(), 1);
        }
    }

    void stopNest(String nest) { waves.stop(nest); }
    public boolean owns(Entity e) { return e != null && owns(e.getUUID()); }
    public boolean owns(UUID id) { return active.containsKey(id); }
    boolean paysBounty(UUID id) {
        var tracked = active.get(id);
        return tracked != null && tracked.spawn.regular();
    }

    public int activeCount() { return active.size(); }
    public int reserveCount() { return waves.size(); }
    public int remainingTotal() { return active.size() + waves.size(); }
    public int remainingWave() {
        int n = waves.regularCount();
        for (var tracked : active.values()) if (tracked.spawn.regular()) n++;
        return n;
    }

    void collectWarnings(List<HuntTelegraph> output, HuntDifficulty difficulty) {
        for (var tracked : active.values()) {
            var warning = tracked.mob.warning();
            if (warning != null && warning.visibleOn(difficulty)) output.add(warning);
        }
    }

    public void tick(ServerLevel level, HuntMapDef.StageDef stage, HuntDifficulty diff,
                     List<ServerPlayer> living, HuntMapDef.Vec3i origin, HuntMapDef.Vec3i anchor,
                     int now, int playerCount) {
        if (living.isEmpty()) return;
        for (var tm : List.copyOf(active.values())) {
            HuntMob mob = tm.mob;
            if (!mob.isAlive() || mob.isRemoved()) {
                if (mob.getRemovalReason() == Entity.RemovalReason.UNLOADED_TO_CHUNK) waves.defer(tm.spawn);
                active.remove(mob.getUUID());
                continue;
            }
            if (now % 20 == 0 || !living.contains(mob.getTarget())) {
                var closest = nearest(living, mob.position());
                if (closest != mob.getTarget()) mob.setTarget(closest);
                if (now % 20 == 0) {
                    boolean attacking = mob.distanceToSqr(closest) < 3 * 3 && mob.hasLineOfSight(closest);
                    tm.stuck = !attacking && mob.position().distanceToSqr(tm.lastPos) < 0.35 * 0.35
                            ? tm.stuck + 20 : 0;
                    tm.lastPos = mob.position();
                    if (tm.stuck >= STUCK_TICKS || mob.distanceToSqr(closest) > RANGE_SQ) {
                        waves.defer(tm.spawn);
                        active.remove(mob.getUUID());
                        mob.discard();
                        continue;
                    }
                }
            }
            mob.special(now, living);
        }
        int room = diff.activeMobCap(playerCount) - active.size();
        if (room <= 0 || now < nextSpawnTick || waves.size() == 0 || stage.portals().isEmpty()) return;
        int burst = Math.min(3, Math.min(room, waves.size()));
        int added = 0;
        for (int i = 0; i < burst; i++) {
            var spawn = waves.poll(i == 1);
            if (spawn == null) break;
            var candidate = choose(level, stage, spawn, living, origin, anchor);
            if (candidate != null && spawn(level, candidate, spawn, living, diff, playerCount, now)) {
                added++;
            } else {
                waves.defer(spawn);
            }
        }
        if (added == 0) {
            if (blockedSince == 0) blockedSince = now;
            if (now - blockedSince >= 200 && waves.regularCount() > 0) {
                for (var p : living) p.displayClientMessage(Component.literal("§e请进入当前战区，移开刷口附近的障碍。"), true);
                blockedSince = now;
            }
            nextSpawnTick = now + 10;
        } else {
            blockedSince = 0;
            nextSpawnTick = now + Math.max(10, Math.round(stage.spawnIntervalTicks() / diff.spawnRateScale(playerCount)));
        }
    }

    private Candidate choose(ServerLevel level, HuntMapDef.StageDef stage, HuntWaves.Spawn spawn,
                             List<ServerPlayer> living, HuntMapDef.Vec3i origin, HuntMapDef.Vec3i anchor) {
        boolean dedicated = !spawn.nest().isEmpty() && stage.portals().stream()
                .anyMatch(p -> p.requiresNest().equals(spawn.nest()));
        List<Candidate> candidates = new ArrayList<>();
        int sum = 0;
        for (var portal : stage.portals()) {
            if (!spawn.accepts(portal, dedicated)) continue;
            var rel = portal.pos().resolve(origin, anchor);
            BlockPos pos = new BlockPos(rel.x(), rel.y(), rel.z());
            if (!level.isLoaded(pos)) continue; // Never generate terrain or jump to a different room.
            Vec3 center = Vec3.atBottomCenterOf(pos);
            double dist = nearest(living, center).position().distanceToSqr(center);
            if (dist < 3.5 * 3.5 || dist > RANGE_SQ) continue;
            String kind = spawn.kind().isEmpty() ? pick(portal.enemyPool()) : spawn.kind();
            var def = HuntLoader.enemies().getOrDefault(kind, WALKER);
            if (!fits(level, pos, CoopProfile.get(def.coopVariant()).scale())) continue;
            int weight = portal.weight() * (dist >= 8 * 8 && dist <= 28 * 28 ? 3 : 1);
            candidates.add(new Candidate(pos, def, weight));
            sum += weight;
        }
        if (sum == 0) return null;
        int roll = random.nextInt(sum);
        for (var candidate : candidates) if ((roll -= candidate.weight()) < 0) return candidate;
        return null;
    }

    static boolean fits(ServerLevel level, BlockPos pos, float scale) {
        if (!level.isLoaded(pos) || !level.isInWorldBounds(pos) || !level.getWorldBorder().isWithinBounds(pos)
                || !level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP)
                || !level.getFluidState(pos).isEmpty()) return false;
        double radius = 0.31 * scale;
        Vec3 feet = Vec3.atBottomCenterOf(pos);
        var body = new AABB(feet.x - radius, feet.y, feet.z - radius,
                feet.x + radius, feet.y + 2 * scale, feet.z + radius);
        return level.noCollision(body) && level.getEntitiesOfClass(LivingEntity.class, body,
                e -> e.isAlive() && !e.isSpectator()).isEmpty();
    }

    private boolean spawn(ServerLevel level, Candidate candidate, HuntWaves.Spawn request, List<ServerPlayer> targets,
                          HuntDifficulty diff, int playerCount, int now) {
        var def = candidate.def();
        var pos = candidate.pos();
        float damage = def.attackDamage() * diff.damageMultiplier;
        HuntMob mob = new HuntMob(level, def, damage, now);
        mob.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, random.nextFloat() * 360f, 0f);
        float hp = def.maxHp() * diff.mobHpScale(playerCount);
        mob.getAttribute(Attributes.MAX_HEALTH).setBaseValue(hp);
        mob.setHealth(hp);
        mob.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(def.speed());
        mob.getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(damage);
        mob.getAttribute(Attributes.FOLLOW_RANGE).setBaseValue(64.0);
        mob.getAttribute(Attributes.SPAWN_REINFORCEMENTS_CHANCE).setBaseValue(0);
        // Archetypes use tags. Custom names also make vanilla log every kill of the horde.
        mob.addTag(MOB_TAG);
        mob.addTag(ARCHETYPE_TAG_PREFIX + def.id());
        mob.getPersistentData().putString(com.sandrone.cs2coopmodels.CoopVariant.EXPLICIT_VARIANT_TAG, def.coopVariant());
        active.put(mob.getUUID(), new TrackedMob(mob, request));
        if (!level.addFreshEntity(mob)) {
            active.remove(mob.getUUID());
            return false;
        }
        CoopEnemyTracker.registerOrRefresh(mob, def.coopVariant());
        mob.setTarget(nearest(targets, mob.position()));
        return true;
    }

    public void onMobDeath(UUID uuid) { active.remove(uuid); }

    public void clearAll() {
        for (var tm : active.values()) if (!tm.mob.isRemoved()) tm.mob.discard();
        active.clear();
        waves.load(0);
        blockedSince = 0;
    }

    private String pick(List<String> pool) {
        return pool.isEmpty() ? "walker" : pool.get(random.nextInt(pool.size()));
    }

    private static ServerPlayer nearest(List<ServerPlayer> players, Vec3 pos) {
        ServerPlayer result = players.getFirst();
        for (ServerPlayer p : players) if (p.distanceToSqr(pos) < result.distanceToSqr(pos)) result = p;
        return result;
    }
}
