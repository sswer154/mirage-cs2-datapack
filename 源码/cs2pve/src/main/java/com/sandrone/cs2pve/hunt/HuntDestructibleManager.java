package com.sandrone.cs2pve.hunt;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.BossEvent;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Server runtime manager for Hunt barricades, spawn nests, boss pillars, and hazard barrels. */
public final class HuntDestructibleManager {
    public static final String ENTITY_TAG = "cs2_hunt_destructible";

    public static final class ActiveObjective {
        public final HuntMapDef.DestructibleDef def;
        public final HuntDestructible.DamageState state;
        public final BlockPos worldPos;
        public final Map<BlockPos, BlockState> blockSnapshot = new LinkedHashMap<>();
        public final HuntBossActor anchor;
        public ServerBossEvent bossBar;
        public int nextSpawnTick;

        ActiveObjective(HuntMapDef.DestructibleDef def, HuntDestructible.DamageState state,
                        BlockPos worldPos, HuntBossActor anchor) {
            this.def = def;
            this.state = state;
            this.worldPos = worldPos;
            this.anchor = anchor;
        }
    }

    private final Map<String, ActiveObjective> byId = new LinkedHashMap<>();
    private final Map<UUID, ActiveObjective> byEntity = new HashMap<>();

    public ActiveObjective spawn(ServerLevel level, HuntMapDef.DestructibleDef def,
                                 HuntMapDef.Vec3i origin, HuntMapDef.Vec3i anchor,
                                 float hpScale, boolean vulnerable) {
        remove(def.id());
        HuntMapDef.Vec3i rel = def.pos().resolve(origin, anchor);
        BlockPos pos = new BlockPos(rel.x(), rel.y(), rel.z());
        float scaledHp = def.maxHp() * hpScale;
        HuntDestructible.DamageState state = new HuntDestructible.DamageState(
                def.id(), def.kind(), scaledHp, vulnerable);

        HuntBossPose.Kind kind = switch (def.kind()) {
            case BARRICADE -> HuntBossPose.Kind.BARRICADE;
            case BOSS_PILLAR -> HuntBossPose.Kind.PILLAR;
            case NEST -> HuntBossPose.Kind.NEST;
            case EXPLOSIVE_BARREL -> HuntBossPose.Kind.BARREL;
            case CRYO_CANISTER -> HuntBossPose.Kind.CRYO;
        };
        Vec3 feet = Vec3.atBottomCenterOf(pos);
        float yaw = 0f, width = kind.width, height = kind.height;
        if (kind == HuntBossPose.Kind.BARRICADE) {
            var plane = HuntDestructible.Panel.at(def.boxMin().resolve(origin, anchor),
                    def.boxMax().resolve(origin, anchor), rel, anchor);
            feet = new Vec3(plane.x(), plane.y(), plane.z());
            yaw = plane.yaw();
            width = plane.width();
            height = plane.height();
        }
        HuntBossActor stand = new HuntBossActor(level, kind, null, feet, yaw, width, height,
                vulnerable ? HuntBossPose.EXPOSED : 0);
        stand.addTag(ENTITY_TAG);
        stand.addTag("cs2_hunt_obj_" + def.id());
        if (!level.addFreshEntity(stand)) throw new IllegalStateException("Failed to spawn Hunt objective " + def.id());

        ActiveObjective obj = new ActiveObjective(def, state, pos, stand);
        byId.put(def.id(), obj);
        byEntity.put(stand.getUUID(), obj);
        if (def.kind() == HuntDestructible.Kind.BARRICADE) {
            HuntMapDef.Vec3i minR = def.boxMin().resolve(origin, anchor);
            HuntMapDef.Vec3i maxR = def.boxMax().resolve(origin, anchor);
            int x0 = Math.min(minR.x(), maxR.x()), x1 = Math.max(minR.x(), maxR.x());
            int y0 = Math.min(minR.y(), maxR.y()), y1 = Math.max(minR.y(), maxR.y());
            int z0 = Math.min(minR.z(), maxR.z()), z1 = Math.max(minR.z(), maxR.z());
            for (BlockPos bp : BlockPos.betweenClosed(x0, y0, z0, x1, y1, z1)) {
                BlockPos imm = bp.immutable();
                BlockState old = level.getBlockState(imm);
                if (old.isAir() && level.setBlock(imm, Blocks.NETHERRACK.defaultBlockState(), Block.UPDATE_CLIENTS)) {
                    obj.blockSnapshot.put(imm, old);
                }
            }
            obj.bossBar = new ServerBossEvent(Component.literal("§c路障 · " + def.name()),
                    BossEvent.BossBarColor.RED, BossEvent.BossBarOverlay.PROGRESS);
        } else if (def.kind() == HuntDestructible.Kind.BOSS_PILLAR) {
            obj.bossBar = new ServerBossEvent(Component.literal("§d能量柱 · " + def.name()),
                    BossEvent.BossBarColor.PURPLE, BossEvent.BossBarOverlay.PROGRESS);
        }
        obj.nextSpawnTick = level.getServer().getTickCount() + def.spawnIntervalTicks();
        return obj;
    }

    public ActiveObjective get(String id) { return byId.get(id); }
    public ActiveObjective byEntity(Entity e) { return e == null ? null : byEntity.get(e.getUUID()); }
    public List<ActiveObjective> all() { return List.copyOf(byId.values()); }

    public void syncBarViewers(List<ServerPlayer> players) {
        for (ActiveObjective obj : byId.values()) {
            if (obj.bossBar == null || obj.state.isDestroyed()) continue;
            obj.bossBar.setProgress(obj.state.ratio());
            obj.bossBar.setVisible(obj.state.isVulnerable());
            for (ServerPlayer previous : List.copyOf(obj.bossBar.getPlayers())) {
                if (previous.level() != obj.anchor.level() || players.stream().noneMatch(p -> p == previous)) {
                    obj.bossBar.removePlayer(previous);
                }
            }
            for (ServerPlayer p : players) {
                if (HuntBossWire.connected(p) && p.level() == obj.anchor.level()
                        && !obj.bossBar.getPlayers().contains(p)) obj.bossBar.addPlayer(p);
            }
        }
    }

    public boolean availablePillar(String id) {
        ActiveObjective obj = byId.get(id);
        return obj != null && obj.def.kind() == HuntDestructible.Kind.BOSS_PILLAR
                && !obj.state.isDestroyed() && obj.anchor.isAlive() && !obj.anchor.isRemoved();
    }

    public void setPillarVulnerable(String id, boolean vulnerable) {
        if (!availablePillar(id)) return;
        ActiveObjective obj = byId.get(id);
        obj.state.setVulnerable(vulnerable);
        obj.anchor.setFlags(vulnerable ? HuntBossPose.EXPOSED : 0);
        if (obj.bossBar != null) obj.bossBar.setVisible(vulnerable);
    }

    public HuntDestructible.HitResult handleDamage(ServerLevel level, ActiveObjective obj,
                                                   DamageSource source, float rawAmount,
                                                   HuntSession session) {
        ServerPlayer shooter = HuntBossActor.shooter(source, session);
        if (shooter == null || obj == null || !obj.anchor.isAlive() || obj.anchor.level() != level
                || byId.get(obj.def.id()) != obj) return HuntDestructible.HitResult.IGNORED;
        Object projectileKey = source.getDirectEntity() instanceof Projectile proj ? proj : null;
        String channel = source.typeHolder().getRegisteredName();
        HuntConfig.WeaponCategory cat = HuntTaCZBridge.classifyHeld(shooter);
        boolean explosive = source.is(net.minecraft.tags.DamageTypeTags.IS_EXPLOSION);
        HuntDestructible.HitResult res = obj.state.applyDamage(projectileKey, channel, rawAmount, cat, explosive);
        if (!res.accepted()) return res;
        session.stats.recordDamage(shooter.getUUID(), shooter.getScoreboardName(),
                res.appliedDamage(), obj.def.kind() == HuntDestructible.Kind.BOSS_PILLAR, true);
        session.frenzy.addDamageCharge(session.stateOf(shooter.getUUID()), res.appliedDamage(), obj.state.maxHp);
        if (obj.bossBar != null) obj.bossBar.setProgress(obj.state.ratio());
        if (res.destroyed()) {
            onDestroyed(level, obj, session, shooter);
        }
        return res;
    }

    private void onDestroyed(ServerLevel level, ActiveObjective obj, HuntSession session, ServerPlayer shooter) {
        Vec3 c = Vec3.atCenterOf(obj.worldPos);
        HuntEffects.particles(session, ParticleTypes.EXPLOSION, c.x, c.y + 0.5, c.z, 6, 0.8, 0.6, 0.8, 0.05);
        HuntEffects.sound(session, obj.worldPos, SoundEvents.GENERIC_EXPLODE.value(), SoundSource.BLOCKS, 1.4f, 0.9f);
        if (obj.bossBar != null) obj.bossBar.removeAllPlayers();
        if (obj.anchor.isAlive()) obj.anchor.discard();
        byEntity.remove(obj.anchor.getUUID());

        switch (obj.def.kind()) {
            case BARRICADE -> {
                restore(obj);
                session.broadcast("§a[猎场] 路障已摧毁：" + obj.def.name() + "（全队 +" + obj.def.coinReward() + " 金币）");
                session.rewardSquadCoins(obj.def.coinReward());
            }
            case NEST -> {
                session.broadcast("§a[猎场] 刷怪母巢已清除：" + obj.def.name()
                        + "（全队 +" + obj.def.coinReward() + " 金币，狂热 +" + obj.def.frenzyReward() + "%）");
                session.rewardSquadCoins(obj.def.coinReward());
                session.rewardSquadFrenzy(obj.def.frenzyReward());
            }
            case BOSS_PILLAR -> {
                session.broadcast("§e[猎场] 能量柱击破：" + obj.def.name() + "！Boss 进入硬直！");
                session.onPillarBroken(obj.def.id());
            }
            case EXPLOSIVE_BARREL -> {
                double r = obj.def.aoeRadius();
                AABB area = new AABB(c.x - r, c.y - 2, c.z - r, c.x + r, c.y + 3, c.z + r);
                for (Mob mob : level.getEntitiesOfClass(Mob.class, area, e -> session.horde.owns(e.getUUID())
                        && e.position().subtract(c).horizontalDistanceSqr() <= r * r)) {
                    mob.hurt(level.damageSources().playerAttack(shooter), obj.def.aoeDamage());
                }
                session.broadcast("§6[猎场] 油桶引爆，重创周围敌人（无友伤）");
            }
            case CRYO_CANISTER -> {
                double r = obj.def.aoeRadius();
                AABB area = new AABB(c.x - r, c.y - 2, c.z - r, c.x + r, c.y + 3, c.z + r);
                for (Mob mob : level.getEntitiesOfClass(Mob.class, area, e -> session.horde.owns(e.getUUID())
                        && e.position().subtract(c).horizontalDistanceSqr() <= r * r)) {
                    mob.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 120, 3));
                    mob.setTicksFrozen(140);
                }
                HuntEffects.particles(session, ParticleTypes.SNOWFLAKE, c.x, c.y + 0.8, c.z, 30, 1.5, 0.8, 1.5, 0.05);
                session.broadcast("§b[猎场] 液氮罐破裂，冻结周围敌人");
            }
        }
        session.onObjectiveDestroyed(obj.def.id());
    }

    private static void restore(ActiveObjective obj) {
        var level = obj.anchor.level();
        for (var entry : obj.blockSnapshot.entrySet()) {
            // Do not erase pre-existing blocks or external edits made during the encounter.
            if (level.getBlockState(entry.getKey()).is(Blocks.NETHERRACK)) {
                level.setBlock(entry.getKey(), entry.getValue(), Block.UPDATE_CLIENTS);
            }
        }
        obj.blockSnapshot.clear();
    }

    public void remove(String id) {
        ActiveObjective old = byId.remove(id);
        if (old == null) return;
        if (old.bossBar != null) old.bossBar.removeAllPlayers();
        if (!old.anchor.isRemoved()) old.anchor.discard();
        restore(old);
        byEntity.remove(old.anchor.getUUID());
    }

    public void clearAllAndRestoreBlocks(ServerLevel level) {
        for (String id : List.copyOf(byId.keySet())) remove(id);
    }
}
