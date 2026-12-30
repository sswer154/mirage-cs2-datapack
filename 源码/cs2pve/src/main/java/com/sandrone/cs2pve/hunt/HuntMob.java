package com.sandrone.cs2pve.hunt;

import com.sandrone.cs2coopmodels.HuntTrail;
import java.util.List;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Zombie;

/** Server-only behaviour on a vanilla wire type. In particular, a hunt must not create untracked world mobs. */
public final class HuntMob extends Zombie {
    private final HuntConfig.EnemyDef def;
    private final float damage;
    private final HuntTrail trail = new HuntTrail();
    private HuntTelegraph warning;
    private int nextAttack;
    private int impact;

    HuntMob(ServerLevel level, HuntConfig.EnemyDef def, float damage, int now) {
        super("minecraft:husk".equals(def.baseEntity()) ? EntityType.HUSK : EntityType.ZOMBIE, level);
        this.def = def;
        this.damage = damage;
        nextAttack = now + 20;
        setPersistenceRequired();
        setCanPickUpLoot(false);
        setCanBreakDoors(false);
    }

    public HuntTrail trail() { return trail; }

    @Override public void moveTo(double x, double y, double z, float yaw, float pitch) {
        if (trail != null) trail.clear(); // Also drop a short teleport or a round trip between ticks.
        super.moveTo(x, y, z, yaw, pitch);
    }

    @Override public void tick() {
        var from = position();
        float yaw = yBodyRot;
        super.tick();
        if (!isRemoved()) trail.record(level().getGameTime(), from, position(), yaw);
    }

    @Override public boolean shouldBeSaved() { return false; }
    @Override protected boolean shouldDespawnInPeaceful() { return false; }
    @Override protected boolean canRide(Entity vehicle) { return false; }
    @Override protected boolean canAddPassenger(Entity rider) { return false; }
    @Override public boolean canUsePortal(boolean passenger) { return false; }
    @Override public boolean canBeLeashed() { return false; }
    @Override public boolean shouldDropExperience() { return false; }
    @Override protected boolean shouldDropLoot() { return false; }
    @Override protected void dropAllDeathLoot(ServerLevel level, DamageSource source) {}
    @Override protected boolean isSunSensitive() { return false; }
    @Override protected boolean convertsInWater() { return false; }

    @Override public boolean broadcastToPlayer(ServerPlayer p) {
        var session = HuntCommands.active();
        return session != null && session.canObserve(p) && super.broadcastToPlayer(p);
    }

    private boolean canPush(Entity other) {
        var session = HuntCommands.active();
        return session != null && (session.horde.owns(other)
                || other instanceof ServerPlayer p && session.isCombatant(p));
    }

    @Override public void push(Entity other) {
        if (canPush(other)) super.push(other);
    }

    @Override protected void doPush(Entity other) {
        if (canPush(other)) super.doPush(other);
    }

    @Override public boolean canAttack(LivingEntity target) {
        var session = HuntCommands.active();
        return target instanceof ServerPlayer p && session != null && session.isCombatant(p) && super.canAttack(p);
    }

    @Override public boolean doHurtTarget(Entity target) {
        return !def.explosive() && target instanceof ServerPlayer p && canAttack(p) && super.doHurtTarget(p);
    }

    @Override public boolean hurt(DamageSource source, float amount) {
        if (def.shield() && source.getEntity() instanceof ServerPlayer p
                && getLookAngle().dot(p.position().subtract(position()).normalize()) > 0.5) {
            amount *= 0.65f;
        }
        return super.hurt(source, amount);
    }

    HuntTelegraph warning() { return warning; }

    void special(int now, List<ServerPlayer> players) {
        if (!def.ranged() && !def.explosive()) return;
        if (warning != null) {
            if (now < impact) {
                warning = warning.withTimeLeft(impact - now);
                return;
            }
            var hit = warning;
            warning = null;
            for (ServerPlayer p : players) {
                if (Math.abs(p.getY() - hit.y()) <= 2.0 && hit.covers(p.getX(), p.getZ())
                        && canAttack(p) && hasLineOfSight(p)) p.hurt(damageSources().mobAttack(this), damage);
            }
            if (def.explosive()) discard();
            nextAttack = now + 60;
            return;
        }
        if (now < nextAttack || !(getTarget() instanceof ServerPlayer target) || !canAttack(target)) return;
        double range = distanceToSqr(target);
        boolean explosive = def.explosive();
        if ((explosive ? range > 2.75 * 2.75 : range < 16 || range > 24 * 24) || !hasLineOfSight(target)) return;
        var center = explosive ? position() : target.position();
        int windup = explosive ? 16 : 24;
        warning = HuntTelegraph.circle(-getId(), center.x, center.y, center.z, explosive ? 3.5f : 1.9f,
                windup, explosive, explosive ? 0xFF6A28 : 0x8DDC40);
        impact = now + windup;
        if (explosive) {
            getNavigation().stop();
            setNoAi(true);
        }
    }
}
