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
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.decoration.ArmorStand;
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
        public final ArmorStand anchor;
        public ServerBossEvent bossBar;
        public int nextSpawnTick;

        ActiveObjective(HuntMapDef.DestructibleDef def, HuntDestructible.DamageState state,
                        BlockPos worldPos, ArmorStand anchor) {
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

        ArmorStand stand = new ArmorStand(EntityType.ARMOR_STAND, level);
        stand.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 0f, 0f);
        stand.setNoGravity(true);
        stand.setSilent(true);
        stand.setCustomNameVisible(true);
        stand.setCustomName(label(def, state));
        stand.addTag(ENTITY_TAG);
        stand.addTag("cs2_hunt_obj_" + def.id());
        level.addFreshEntity(stand);

        ActiveObjective obj = new ActiveObjective(def, state, pos, stand);
        if (def.kind() == HuntDestructible.Kind.BARRICADE) {
            HuntMapDef.Vec3i minR = def.boxMin().resolve(origin, anchor);
            HuntMapDef.Vec3i maxR = def.boxMax().resolve(origin, anchor);
            int x0 = Math.min(minR.x(), maxR.x()), x1 = Math.max(minR.x(), maxR.x());
            int y0 = Math.min(minR.y(), maxR.y()), y1 = Math.max(minR.y(), maxR.y());
            int z0 = Math.min(minR.z(), maxR.z()), z1 = Math.max(minR.z(), maxR.z());
            for (BlockPos bp : BlockPos.betweenClosed(x0, y0, z0, x1, y1, z1)) {
                BlockPos imm = bp.immutable();
                BlockState old = level.getBlockState(imm);
                obj.blockSnapshot.put(imm, old);
                if (old.isAir()) {
                    level.setBlock(imm, Blocks.NETHERRACK.defaultBlockState(), Block.UPDATE_CLIENTS);
                }
            }
            obj.bossBar = new ServerBossEvent(Component.literal("§c路障 · " + def.name()),
                    BossEvent.BossBarColor.RED, BossEvent.BossBarOverlay.PROGRESS);
        } else if (def.kind() == HuntDestructible.Kind.BOSS_PILLAR) {
            obj.bossBar = new ServerBossEvent(Component.literal("§d能量柱 · " + def.name()),
                    BossEvent.BossBarColor.PURPLE, BossEvent.BossBarOverlay.PROGRESS);
        }
        obj.nextSpawnTick = level.getServer().getTickCount() + def.spawnIntervalTicks();
        byId.put(def.id(), obj);
        byEntity.put(stand.getUUID(), obj);
        return obj;
    }

    public ActiveObjective get(String id) { return byId.get(id); }
    public ActiveObjective byEntity(Entity e) { return e == null ? null : byEntity.get(e.getUUID()); }
    public List<ActiveObjective> all() { return List.copyOf(byId.values()); }

    public void syncBarViewers(List<ServerPlayer> players) {
        for (ActiveObjective obj : byId.values()) {
            if (obj.bossBar == null) continue;
            obj.bossBar.setProgress(obj.state.ratio());
            obj.bossBar.setVisible(!obj.state.isDestroyed() && obj.state.isVulnerable());
            for (ServerPlayer p : players) {
                if (!obj.bossBar.getPlayers().contains(p)) obj.bossBar.addPlayer(p);
            }
        }
    }

    public void setPillarVulnerable(String id, boolean vulnerable) {
        ActiveObjective obj = byId.get(id);
        if (obj == null || obj.state.isDestroyed()) return;
        obj.state.setVulnerable(vulnerable);
        if (obj.anchor.isAlive()) obj.anchor.setCustomName(label(obj.def, obj.state));
        if (obj.bossBar != null) obj.bossBar.setVisible(vulnerable);
    }

    public HuntDestructible.HitResult handleDamage(ServerLevel level, ActiveObjective obj,
                                                   DamageSource source, float rawAmount,
                                                   HuntSession session) {
        Object projectileKey = source.getDirectEntity() instanceof Projectile proj ? proj : null;
        String channel = source.typeHolder().getRegisteredName();
        HuntConfig.WeaponCategory cat = HuntConfig.WeaponCategory.OTHER;
        ServerPlayer shooter = null;
        if (source.getEntity() instanceof ServerPlayer sp) {
            shooter = sp;
            cat = HuntTaCZBridge.classifyHeld(sp);
        }
        boolean explosive = source.is(net.minecraft.tags.DamageTypeTags.IS_EXPLOSION);
        HuntDestructible.HitResult res = obj.state.applyDamage(projectileKey, channel, rawAmount, cat, explosive);
        if (!res.accepted()) return res;
        if (shooter != null) {
            session.stats.recordDamage(shooter.getUUID(), shooter.getScoreboardName(),
                    res.appliedDamage(), obj.def.kind() == HuntDestructible.Kind.BOSS_PILLAR, true);
            session.frenzy.addDamageCharge(session.stateOf(shooter.getUUID()), res.appliedDamage(), obj.state.maxHp);
        }
        if (obj.anchor.isAlive()) obj.anchor.setCustomName(label(obj.def, obj.state));
        if (obj.bossBar != null) obj.bossBar.setProgress(obj.state.ratio());
        if (res.destroyed()) {
            onDestroyed(level, obj, session);
        }
        return res;
    }

    private void onDestroyed(ServerLevel level, ActiveObjective obj, HuntSession session) {
        Vec3 c = Vec3.atCenterOf(obj.worldPos);
        level.sendParticles(ParticleTypes.EXPLOSION, c.x, c.y + 0.5, c.z, 6, 0.8, 0.6, 0.8, 0.05);
        level.playSound(null, obj.worldPos, SoundEvents.GENERIC_EXPLODE.value(), SoundSource.BLOCKS, 1.4f, 0.9f);
        if (obj.bossBar != null) obj.bossBar.removeAllPlayers();
        if (obj.anchor.isAlive()) obj.anchor.discard();
        byEntity.remove(obj.anchor.getUUID());

        switch (obj.def.kind()) {
            case BARRICADE -> {
                for (var bp : obj.blockSnapshot.keySet()) {
                    level.setBlock(bp, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                }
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
                for (Mob mob : level.getEntitiesOfClass(Mob.class, area, HuntHordeDirector::isHuntMob)) {
                    mob.hurt(level.damageSources().magic(), obj.def.aoeDamage());
                }
                session.broadcast("§6[猎场] 油桶引爆，重创周围敌人（无友伤）");
            }
            case CRYO_CANISTER -> {
                double r = obj.def.aoeRadius();
                AABB area = new AABB(c.x - r, c.y - 2, c.z - r, c.x + r, c.y + 3, c.z + r);
                for (Mob mob : level.getEntitiesOfClass(Mob.class, area, HuntHordeDirector::isHuntMob)) {
                    mob.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 120, 3));
                    mob.setTicksFrozen(140);
                }
                level.sendParticles(ParticleTypes.SNOWFLAKE, c.x, c.y + 0.8, c.z, 30, 1.5, 0.8, 1.5, 0.05);
                session.broadcast("§b[猎场] 液氮罐破裂，冻结周围敌人");
            }
        }
    }

    public void remove(String id) {
        ActiveObjective old = byId.remove(id);
        if (old == null) return;
        if (old.bossBar != null) old.bossBar.removeAllPlayers();
        if (old.anchor.isAlive()) old.anchor.discard();
        byEntity.remove(old.anchor.getUUID());
    }

    public void clearAllAndRestoreBlocks(ServerLevel level) {
        for (ActiveObjective obj : byId.values()) {
            if (obj.bossBar != null) obj.bossBar.removeAllPlayers();
            if (obj.anchor.isAlive()) obj.anchor.discard();
            for (var e : obj.blockSnapshot.entrySet()) {
                if (level.isLoaded(e.getKey())) {
                    level.setBlock(e.getKey(), e.getValue(), Block.UPDATE_CLIENTS);
                }
            }
        }
        byId.clear();
        byEntity.clear();
    }

    private static Component label(HuntMapDef.DestructibleDef def, HuntDestructible.DamageState state) {
        if (!state.isVulnerable()) return Component.literal("§7[无敌] " + def.name());
        return Component.literal("§c" + def.name() + " §f" + Math.ceil(state.hp()) + "/" + Math.ceil(state.maxHp));
    }
}
