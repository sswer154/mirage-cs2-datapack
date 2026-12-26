package com.sandrone.cs2pve.hunt;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Interactive gold-activated traps, purge gates, jump pads, and heavy-weapon crates. */
public final class HuntTrapManager {
    private static final class ActiveTrap {
        final HuntMapDef.TrapDef def;
        final BlockPos worldPos;
        int activeTicks;
        int cooldownTicks;

        ActiveTrap(HuntMapDef.TrapDef def, BlockPos worldPos) {
            this.def = def;
            this.worldPos = worldPos;
        }
    }

    private final Map<String, ActiveTrap> traps = new LinkedHashMap<>();

    public void loadStage(HuntMapDef map, HuntMapDef.StageDef stage,
                          HuntMapDef.Vec3i origin, HuntMapDef.Vec3i anchor) {
        traps.clear();
        for (String id : stage.trapIds()) {
            HuntMapDef.TrapDef def = map.trap(id);
            if (def == null) continue;
            HuntMapDef.Vec3i r = def.pos().resolve(origin, anchor);
            traps.put(id, new ActiveTrap(def, new BlockPos(r.x(), r.y(), r.z())));
        }
    }

    public boolean activate(ServerLevel level, ServerPlayer player, HuntPlayerState ps, String trapId,
                            HuntSession session) {
        ActiveTrap t = traps.get(trapId);
        if (t == null) {
            player.sendSystemMessage(net.minecraft.network.chat.Component.literal("§c当前阶段没有该机关：" + trapId));
            return false;
        }
        if (t.cooldownTicks > 0) {
            player.sendSystemMessage(net.minecraft.network.chat.Component.literal(
                    "§e机关冷却中：" + Math.ceil(t.cooldownTicks / 20.0) + "s"));
            return false;
        }
        if (ps.coins < t.def.cost()) {
            player.sendSystemMessage(net.minecraft.network.chat.Component.literal(
                    "§c金币不足，需要 " + t.def.cost()));
            return false;
        }
        ps.coins -= t.def.cost();
        Vec3 c = Vec3.atCenterOf(t.worldPos);
        switch (t.def.type()) {
            case ELECTRIC_GRID -> {
                t.activeTicks = t.def.durationTicks();
                t.cooldownTicks = t.def.cooldownTicks();
                session.broadcast("§b[机关] " + player.getScoreboardName() + " 启动了电网：" + t.def.name());
            }
            case PURGE_GATE -> {
                t.cooldownTicks = t.def.cooldownTicks();
                double r = t.def.radius();
                AABB area = new AABB(c.x - r, c.y - 2, c.z - r, c.x + r, c.y + 4, c.z + r);
                for (Mob mob : level.getEntitiesOfClass(Mob.class, area, HuntHordeDirector::isHuntMob)) {
                    mob.hurt(level.damageSources().magic(), Math.max(80f, t.def.damagePerPulse()));
                }
                level.sendParticles(ParticleTypes.LAVA, c.x, c.y + 1, c.z, 35, r * 0.4, 0.8, r * 0.4, 0.05);
                level.playSound(null, t.worldPos, SoundEvents.GENERIC_EXPLODE.value(), SoundSource.BLOCKS, 1.2f, 1.1f);
                session.broadcast("§6[机关] " + player.getScoreboardName() + " 启动清场闸门：" + t.def.name());
            }
            case HEAVY_CRATE -> {
                t.cooldownTicks = t.def.cooldownTicks();
                HuntTaCZBridge.giveGun(player, t.def.weaponId(), 12, "minecraft:crossbow");
                session.broadcast("§6[补给] " + player.getScoreboardName() + " 领取了限时重武器：" + t.def.weaponId());
            }
            case JUMP_PAD -> {
                t.activeTicks = t.def.durationTicks();
                t.cooldownTicks = 20;
            }
        }
        return true;
    }

    public void tick(ServerLevel level, List<ServerPlayer> players) {
        for (ActiveTrap t : traps.values()) {
            if (t.cooldownTicks > 0) t.cooldownTicks--;
            if (t.def.type() == HuntMapDef.TrapType.JUMP_PAD) {
                Vec3 c = Vec3.atCenterOf(t.worldPos);
                double rSq = t.def.radius() * t.def.radius();
                for (ServerPlayer p : players) {
                    if (p.position().distanceToSqr(c) <= rSq && p.onGround()) {
                        p.setDeltaMovement(p.getDeltaMovement().x, 0.92, p.getDeltaMovement().z);
                        p.hurtMarked = true;
                        level.playSound(null, t.worldPos, SoundEvents.PISTON_EXTEND, SoundSource.BLOCKS, 0.8f, 1.4f);
                    }
                }
                continue;
            }
            if (t.activeTicks <= 0) continue;
            t.activeTicks--;
            if (t.def.type() == HuntMapDef.TrapType.ELECTRIC_GRID && t.activeTicks % 10 == 0) {
                Vec3 c = Vec3.atCenterOf(t.worldPos);
                double r = t.def.radius();
                AABB area = new AABB(c.x - r, c.y - 1.5, c.z - r, c.x + r, c.y + 3, c.z + r);
                for (Mob mob : level.getEntitiesOfClass(Mob.class, area, HuntHordeDirector::isHuntMob)) {
                    mob.hurt(level.damageSources().magic(), t.def.damagePerPulse());
                    mob.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 25, 2));
                }
                level.sendParticles(ParticleTypes.ELECTRIC_SPARK, c.x, c.y + 0.8, c.z, 10, r * 0.4, 0.5, r * 0.4, 0.02);
            }
        }
    }

    public List<String> trapIds() {
        return List.copyOf(traps.keySet());
    }

    public void clear() {
        traps.clear();
    }
}
