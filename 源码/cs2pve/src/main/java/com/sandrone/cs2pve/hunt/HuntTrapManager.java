package com.sandrone.cs2pve.hunt;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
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
        final Set<UUID> notified = new HashSet<>();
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
        if (!session.isCombatant(player) || ps != session.stateOf(player.getUUID())) return false;
        ActiveTrap t = traps.get(trapId);
        if (t == null) {
            player.sendSystemMessage(Component.literal("§c当前阶段没有该机关：" + trapId));
            return false;
        }
        if (!near(player, t)) {
            player.sendSystemMessage(Component.literal("§e请靠近「" + t.def.name() + "」后重试。"));
            return false;
        }
        if (t.cooldownTicks > 0 || t.activeTicks > 0) {
            player.sendSystemMessage(Component.literal(
                    "§e机关冷却中：" + Math.ceilDiv(Math.max(t.activeTicks, t.cooldownTicks), 20) + "s"));
            return false;
        }
        if (ps.coins < t.def.cost()) {
            player.sendSystemMessage(Component.literal(
                    "§c金币不足，需要 " + t.def.cost()));
            return false;
        }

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
                for (Mob mob : level.getEntitiesOfClass(Mob.class, area, session.horde::owns)) {
                    mob.hurt(level.damageSources().magic(), Math.max(80f, t.def.damagePerPulse()));
                }
                HuntEffects.particles(session, ParticleTypes.LAVA, c.x, c.y + 1, c.z, 35, r * 0.4, 0.8, r * 0.4, 0.05);
                HuntEffects.sound(session, t.worldPos, SoundEvents.GENERIC_EXPLODE.value(), SoundSource.BLOCKS, 1.2f, 1.1f);
                session.broadcast("§6[机关] " + player.getScoreboardName() + " 启动清场闸门：" + t.def.name());
            }
            case HEAVY_CRATE -> {
                if (session.currentStage().isCheckpoint() && !session.checkpoint.stageId().equals(session.graph.currentId())) {
                    player.sendSystemMessage(Component.literal("§e请先激活当前检查点。"));
                    return false;
                }
                if (ps.heavyTicks > 0 || !HuntTaCZBridge.available()) return false;
                var before = HuntLoadout.capture(player);
                if (!HuntTaCZBridge.giveGun(player, t.def.weaponId(), 2, "minecraft:crossbow", 3)) {
                    before.restore(player);
                    player.sendSystemMessage(Component.literal("§c无法发放重武器，请检查背包空间。"));
                    return false;
                }
                ps.heavyTicks = t.def.durationTicks();
                ps.heavyGun = t.def.weaponId();
                HuntFairPlayBridge.syncGunModifier(player, ps);
                HuntLoadout.sync(player);
                t.cooldownTicks = t.def.cooldownTicks();
                session.broadcast("§6[补给] " + player.getScoreboardName() + " 领取了重武器，4 号位，进入战斗后 "
                        + Math.ceilDiv(ps.heavyTicks, 20) + " 秒后收回，无法补弹。");
            }
            case JUMP_PAD -> {
                t.activeTicks = t.def.durationTicks();
                t.cooldownTicks = t.def.cooldownTicks();
            }
        }
        ps.coins -= t.def.cost();
        session.syncHudImmediate();
        return true;
    }

    private static boolean near(ServerPlayer p, ActiveTrap trap) {
        return p.position().distanceToSqr(Vec3.atCenterOf(trap.worldPos)) <= 4.5 * 4.5;
    }

    public void suggest(ServerPlayer p) {
        for (var trap : traps.values()) {
            if (trap.cooldownTicks > 0 || trap.activeTicks > 0 || !near(p, trap)) {
                trap.notified.remove(p.getUUID());
                continue;
            }
            if (!trap.notified.add(p.getUUID())) continue;
            p.sendSystemMessage(HuntCommands.action("§6[机关] §e点击使用「" + trap.def.name()
                    + "」 " + trap.def.cost() + " 金币", "trap " + trap.def.id()));
        }
    }

    public void tick(ServerLevel level, List<ServerPlayer> players, HuntSession session) {
        for (ActiveTrap t : traps.values()) {
            if (t.cooldownTicks > 0) t.cooldownTicks--;
            if (t.activeTicks <= 0) continue;
            t.activeTicks--;
            if (t.def.type() == HuntMapDef.TrapType.JUMP_PAD) {
                Vec3 c = Vec3.atCenterOf(t.worldPos);
                double rSq = t.def.radius() * t.def.radius();
                for (ServerPlayer p : players) {
                    if (p.position().distanceToSqr(c) <= rSq && p.onGround()) {
                        p.setDeltaMovement(p.getDeltaMovement().x, 0.92, p.getDeltaMovement().z);
                        p.hurtMarked = true;
                        HuntEffects.sound(session, t.worldPos, SoundEvents.PISTON_EXTEND, SoundSource.BLOCKS, 0.8f, 1.4f);
                    }
                }
                continue;
            }
            if (t.def.type() == HuntMapDef.TrapType.ELECTRIC_GRID && t.activeTicks % 10 == 0) {
                Vec3 c = Vec3.atCenterOf(t.worldPos);
                double r = t.def.radius();
                AABB area = new AABB(c.x - r, c.y - 1.5, c.z - r, c.x + r, c.y + 3, c.z + r);
                for (Mob mob : level.getEntitiesOfClass(Mob.class, area, session.horde::owns)) {
                    mob.hurt(level.damageSources().magic(), t.def.damagePerPulse());
                    mob.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 25, 2));
                }
                HuntEffects.particles(session, ParticleTypes.ELECTRIC_SPARK, c.x, c.y + 0.8, c.z, 10, r * 0.4, 0.5, r * 0.4, 0.02);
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
