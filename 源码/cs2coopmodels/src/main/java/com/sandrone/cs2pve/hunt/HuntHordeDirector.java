package com.sandrone.cs2pve.hunt;

import com.sandrone.cs2coopmodels.CoopEnemyTracker;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Husk;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.phys.Vec3;

/**
 * Pseudo-horde director enforcing the 24/28/32/36 active cap, reserve refill queue,
 * and >8s stuck / >40-block straggler recycling so waves never stall.
 */
public final class HuntHordeDirector {
    public static final String MOB_TAG = "cs2_hunt_mob";
    public static final String ARCHETYPE_TAG_PREFIX = "cs2_hunt_type:";
    private static final double RECYCLE_DIST_SQ = 40.0 * 40.0;
    private static final int STUCK_TICKS_LIMIT = 160; // 8 seconds

    private static final class TrackedMob {
        final Mob entity;
        final String archetypeId;
        Vec3 lastPos;
        int stuckTicks;

        TrackedMob(Mob entity, String archetypeId) {
            this.entity = entity;
            this.archetypeId = archetypeId;
            this.lastPos = entity.position();
        }
    }

    private final Deque<String> reserve = new ArrayDeque<>();
    private final Map<UUID, TrackedMob> active = new HashMap<>();
    private final Random random = new Random();
    private int nextSpawnTick;

    public static boolean isHuntMob(Entity e) {
        return e instanceof Mob && e.getTags().contains(MOB_TAG);
    }

    public static String archetypeOf(Entity e) {
        if (e == null) return "walker";
        for (String tag : e.getTags()) {
            if (tag.startsWith(ARCHETYPE_TAG_PREFIX)) {
                return tag.substring(ARCHETYPE_TAG_PREFIX.length());
            }
        }
        return "walker";
    }

    public void loadStage(HuntMapDef.StageDef stage, HuntDifficulty diff, int playerCount, int nowTick) {
        reserve.clear();
        int total = Math.round(stage.waveBudget() * diff.spawnRateScale(playerCount));
        for (int i = 0; i < total; i++) {
            HuntMapDef.PortalDef p = pickPortal(stage.portals(), null);
            String enemyId = pickEnemy(p);
            reserve.add(enemyId);
        }
        nextSpawnTick = nowTick + 20;
    }

    public void enqueue(String enemyId, int count) {
        for (int i = 0; i < count; i++) reserve.add(enemyId);
    }

    public int activeCount() { return active.size(); }
    public int reserveCount() { return reserve.size(); }
    public int remainingTotal() { return active.size() + reserve.size(); }

    public void tick(ServerLevel level, HuntMapDef.StageDef stage, HuntDifficulty diff,
                     List<ServerPlayer> livingPlayers, HuntMapDef.Vec3i origin, HuntMapDef.Vec3i anchor,
                     int nowTick, int playerCount) {
        Vec3 centroid = centroid(livingPlayers);
        // Clean dead & recycle stuck/straggler mobs back to reserve queue
        var it = active.entrySet().iterator();
        while (it.hasNext()) {
            TrackedMob tm = it.next().getValue();
            if (!tm.entity.isAlive() || tm.entity.isRemoved()) {
                it.remove();
                continue;
            }
            if (nowTick % 20 == 0) {
                if (tm.entity.position().distanceToSqr(tm.lastPos) < 0.35 * 0.35) {
                    tm.stuckTicks += 20;
                } else {
                    tm.stuckTicks = 0;
                    tm.lastPos = tm.entity.position();
                }
                boolean far = centroid != null && tm.entity.position().distanceToSqr(centroid) > RECYCLE_DIST_SQ;
                if (tm.stuckTicks >= STUCK_TICKS_LIMIT || far) {
                    reserve.addFirst(tm.archetypeId);
                    tm.entity.discard();
                    it.remove();
                }
            }
        }

        if (stage == null || stage.portals().isEmpty() || reserve.isEmpty()) return;
        int cap = diff.activeMobCap(playerCount);
        if (active.size() >= cap || nowTick < nextSpawnTick) return;

        int burst = Math.min(3, Math.min(cap - active.size(), reserve.size()));
        for (int i = 0; i < burst; i++) {
            String archetypeId = reserve.pollFirst();
            if (archetypeId == null) break;
            HuntMapDef.PortalDef portal = pickPortal(stage.portals(), centroid == null ? null : new Vec3(
                    centroid.x + origin.x() - anchor.x(), centroid.y, centroid.z + origin.z() - anchor.z()));
            HuntMapDef.Vec3i rp = portal.pos().resolve(origin, anchor);
            Mob spawned = spawnOne(level, archetypeId, rp, diff, playerCount, livingPlayers);
            if (spawned != null) {
                active.put(spawned.getUUID(), new TrackedMob(spawned, archetypeId));
            }
        }
        int interval = Math.max(10, Math.round(stage.spawnIntervalTicks() / diff.spawnRateScale(playerCount)));
        nextSpawnTick = nowTick + interval;
    }

    private Mob spawnOne(ServerLevel level, String archetypeId, HuntMapDef.Vec3i rp,
                         HuntDifficulty diff, int playerCount, List<ServerPlayer> targets) {
        HuntConfig.EnemyDef def = HuntLoader.enemies().getOrDefault(archetypeId,
                HuntConfig.EnemyDef.defaults().get("walker"));
        Zombie mob = "minecraft:husk".equals(def.baseEntity())
                ? new Husk(EntityType.HUSK, level)
                : new Zombie(EntityType.ZOMBIE, level);
        BlockPos bp = new BlockPos(rp.x(), rp.y(), rp.z());
        double jitterX = (random.nextDouble() - 0.5) * 1.4;
        double jitterZ = (random.nextDouble() - 0.5) * 1.4;
        mob.moveTo(bp.getX() + 0.5 + jitterX, bp.getY(), bp.getZ() + 0.5 + jitterZ, random.nextFloat() * 360f, 0f);
        float hp = def.maxHp() * diff.mobHpScale(playerCount);
        var maxHpAttr = mob.getAttribute(Attributes.MAX_HEALTH);
        if (maxHpAttr != null) maxHpAttr.setBaseValue(hp);
        mob.setHealth(hp);
        var spdAttr = mob.getAttribute(Attributes.MOVEMENT_SPEED);
        if (spdAttr != null) spdAttr.setBaseValue(def.speed());
        var atkAttr = mob.getAttribute(Attributes.ATTACK_DAMAGE);
        if (atkAttr != null) atkAttr.setBaseValue(def.attackDamage() * diff.damageMultiplier);
        var followAttr = mob.getAttribute(Attributes.FOLLOW_RANGE);
        if (followAttr != null) followAttr.setBaseValue(64.0);
        mob.setCustomName(Component.literal("§e" + def.name()));
        mob.setCustomNameVisible(false);
        mob.setPersistenceRequired();
        mob.addTag(MOB_TAG);
        mob.addTag(ARCHETYPE_TAG_PREFIX + def.id());
        if (!targets.isEmpty()) {
            mob.setTarget(targets.get(random.nextInt(targets.size())));
        }
        level.addFreshEntity(mob);
        CoopEnemyTracker.registerOrRefresh(mob, def.coopVariant());
        return mob;
    }

    public void onMobDeath(UUID uuid) {
        active.remove(uuid);
    }

    public void clearAll() {
        for (TrackedMob tm : active.values()) {
            if (tm.entity.isAlive()) tm.entity.discard();
        }
        active.clear();
        reserve.clear();
    }

    private HuntMapDef.PortalDef pickPortal(List<HuntMapDef.PortalDef> portals, Vec3 nearLocal) {
        if (portals.isEmpty()) {
            return new HuntMapDef.PortalDef("default", HuntMapDef.Vec3i.ZERO, List.of("walker"), 1);
        }
        if (nearLocal != null && portals.size() > 1) {
            List<HuntMapDef.PortalDef> sorted = new ArrayList<>(portals);
            sorted.sort(Comparator.comparingDouble(p ->
                    Math.pow(p.pos().x() - nearLocal.x, 2) + Math.pow(p.pos().z() - nearLocal.z, 2)));
            int pickFrom = Math.min(2, sorted.size());
            return sorted.get(random.nextInt(pickFrom));
        }
        int totalWeight = portals.stream().mapToInt(HuntMapDef.PortalDef::weight).sum();
        int roll = random.nextInt(Math.max(1, totalWeight));
        int acc = 0;
        for (var p : portals) {
            acc += p.weight();
            if (roll < acc) return p;
        }
        return portals.get(0);
    }

    private String pickEnemy(HuntMapDef.PortalDef portal) {
        if (portal == null || portal.enemyPool().isEmpty()) return "walker";
        return portal.enemyPool().get(random.nextInt(portal.enemyPool().size()));
    }

    private static Vec3 centroid(List<ServerPlayer> players) {
        if (players.isEmpty()) return null;
        double x = 0, y = 0, z = 0;
        for (ServerPlayer p : players) {
            x += p.getX();
            y += p.getY();
            z += p.getZ();
        }
        return new Vec3(x / players.size(), y / players.size(), z / players.size());
    }
}
