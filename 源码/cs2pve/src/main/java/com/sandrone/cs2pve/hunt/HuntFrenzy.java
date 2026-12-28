package com.sandrone.cs2pve.hunt;

import java.util.List;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Server runtime for the 3-choice pre-match Frenzy ultimate system. */
public final class HuntFrenzy {
    private static final ResourceLocation SPEED = ResourceLocation.fromNamespaceAndPath("cs2hunt", "frenzy_speed");

    static void clearSpeed(ServerPlayer player) {
        var speed = player.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed != null) speed.removeModifier(SPEED);
    }

    static void cancel(ServerPlayer player, HuntPlayerState ps) {
        clearSpeed(player);
        if (ps.frenzyActiveTicks > 0) {
            ps.frenzyActiveTicks = 0;
            HuntFairPlayBridge.syncGunModifier(player, ps);
        }
    }

    public void onKill(ServerPlayer player, HuntPlayerState ps, boolean headshot) {
        if (ps == null) return;
        ps.addFrenzyCharge(headshot ? HuntFrenzySpec.HEADSHOT_CHARGE : HuntFrenzySpec.KILL_CHARGE);
        if (ps.frenzyActiveTicks > 0 && ps.spec.healOnKill > 0f && player.isAlive()) {
            player.heal(ps.spec.healOnKill);
        }
    }

    public void addDamageCharge(HuntPlayerState ps, float damage, float referenceMaxHp) {
        if (ps == null || referenceMaxHp <= 1f || damage <= 0f) return;
        int gain = Math.max(1, Math.round(damage / referenceMaxHp * 22f));
        ps.addFrenzyCharge(Math.min(8, gain));
    }

    public boolean activate(ServerLevel level, ServerPlayer player, HuntPlayerState ps,
                            List<ServerPlayer> squad, HuntSession session) {
        if (!session.isCombatant(player) || ps == null || !ps.activateFrenzy()) return false;
        var speed = player.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed != null) {
            speed.removeModifier(SPEED);
            speed.addTransientModifier(new AttributeModifier(SPEED, ps.spec.moveSpeedPct / 100.0,
                    AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
        }
        if (ps.effectiveNoAmmoConsume()) HuntTaCZBridge.topOffCurrentMagazineIfEmpty(player);
        HuntFairPlayBridge.syncGunModifier(player, ps);
        Vec3 pos = player.position();
        HuntEffects.sound(session, player.blockPosition(), SoundEvents.TOTEM_USE, SoundSource.PLAYERS, 1.0f, 1.25f);
        player.sendSystemMessage(Component.literal("§6§l[狂热] §f已开启「" + ps.spec.label + "」8 秒！"));

        if (ps.spec == HuntFrenzySpec.MEDIC) {
            double rSq = HuntFrenzySpec.MEDIC_RADIUS * HuntFrenzySpec.MEDIC_RADIUS;
            for (ServerPlayer mate : squad) {
                if (mate.level() != level || !mate.isAlive() || mate.isSpectator() || mate.position().distanceToSqr(pos) > rSq) continue;
                HuntPlayerState ms = session.stateOf(mate.getUUID());
                if (ms != null && ms.downed) {
                    session.revivePlayer(mate, player);
                }
                mate.heal(HuntFrenzySpec.MEDIC_INSTANT_HEAL);
                mate.setAbsorptionAmount(Math.max(mate.getAbsorptionAmount(), HuntFrenzySpec.MEDIC_SHIELD));
            }
            HuntEffects.particles(session, ParticleTypes.HEART, pos.x, pos.y + 1.2, pos.z, 18, 2.2, 0.8, 2.2, 0.05);
        }
        return true;
    }

    public void tick(ServerLevel level, ServerPlayer player, HuntPlayerState ps,
                     List<ServerPlayer> squad, HuntBoss activeBoss, HuntSession session) {
        if (ps == null || ps.frenzyActiveTicks <= 0) return;
        if (!session.isCombatant(player)) {
            cancel(player, ps);
            return;
        }
        ps.frenzyActiveTicks--;
        if (ps.spec == HuntFrenzySpec.MEDIC && ps.frenzyActiveTicks % 20 == 0) {
            double rSq = HuntFrenzySpec.MEDIC_RADIUS * HuntFrenzySpec.MEDIC_RADIUS;
            for (ServerPlayer mate : squad) {
                if (session.isCombatant(mate) && mate.position().distanceToSqr(player.position()) <= rSq) {
                    mate.heal(1.5f);
                }
            }
        }
        if (ps.spec == HuntFrenzySpec.CRYO && ps.frenzyActiveTicks % HuntFrenzySpec.CRYO_PULSE_INTERVAL == 0) {
            Vec3 c = player.position();
            double r = HuntFrenzySpec.CRYO_RADIUS;
            AABB area = new AABB(c.x - r, c.y - 2, c.z - r, c.x + r, c.y + 3, c.z + r);
            for (Mob mob : level.getEntitiesOfClass(Mob.class, area, session.horde::owns)) {
                mob.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 40, 3));
                mob.setTicksFrozen(80);
                mob.hurt(level.damageSources().freeze(), 3.0f);
            }
            if (activeBoss != null && activeBoss.isAlive() && activeBoss.entity().position().distanceToSqr(c) <= r * r) {
                activeBoss.applyFrostVulnerability(30);
            }
            HuntEffects.particles(session, ParticleTypes.SNOWFLAKE, c.x, c.y + 0.5, c.z, 18, r * 0.45, 0.3, r * 0.45, 0.02);
        }
        if (ps.frenzyActiveTicks == 0) {
            clearSpeed(player);
            HuntFairPlayBridge.syncGunModifier(player, ps);
        }
    }
}
