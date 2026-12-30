package com.sandrone.cs2pve.hunt;

import com.sandrone.cs2coopmodels.HuntTrail;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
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
    private HuntSpit spit;
    private static final DustParticleOptions ACID =
            new DustParticleOptions(new org.joml.Vector3f(.62f, 1f, .08f), 1.35f);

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
        if (spit != null) endSpit();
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
        return !def.explosive() && (spit == null || !spit.casting()) && target instanceof ServerPlayer p && canAttack(p) && super.doHurtTarget(p);
    }

    @Override public boolean hurt(DamageSource source, float amount) {
        if (def.shield() && source.getEntity() instanceof ServerPlayer p
                && getLookAngle().dot(p.position().subtract(position()).normalize()) > 0.5) {
            amount *= 0.65f;
        }
        return super.hurt(source, amount);
    }

    @Override public void travel(Vec3 movement) {
        super.travel(spit != null && spit.casting() ? Vec3.ZERO : movement);
    }

    HuntTelegraph warning() { return warning; }

    private Vec3 obstruction(Vec3 from, Vec3 to) {
        var result = level().clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, this));
        return result.getType() == HitResult.Type.MISS ? null
                : result.getLocation().add(Vec3.atLowerCornerOf(result.getDirection().getNormal()).scale(.03));
    }

    private void endSpit() {
        getPersistentData().remove("Cs2CoopCasting");
        spit = null;
        warning = null;
    }

    private void updateSpit(int now, List<ServerPlayer> players) {
        var session = HuntCommands.active();
        if (session == null || session.level != level() || !isAlive()) {
            endSpit();
            return;
        }
        var eye = getEyePosition().add(0, -.12, 0);
        boolean winding = spit.casting();
        if (winding) {
            var dir = spit.target().subtract(eye);
            float yaw = HuntTelegraph.yawTo(dir.x, dir.z);
            getNavigation().stop();
            setYRot(yaw);
            setYHeadRot(yaw);
            setYBodyRot(yaw);
            setXRot((float) -Math.toDegrees(Math.atan2(dir.y, dir.horizontalDistance())));
            var mouth = eye.add(dir.normalize().scale(.32));
            if (now % 2 == 0)
                HuntEffects.particles(session, ACID, mouth.x, mouth.y, mouth.z, 3, .07, .07, .07, .01);
        }
        boolean splash = spit.step(now, eye, this::obstruction);
        if (winding && !spit.casting()) {
            getPersistentData().remove("Cs2CoopCasting");
            HuntEffects.sound(session, blockPosition(), SoundEvents.LLAMA_SPIT, SoundSource.HOSTILE, 1.5f, .85f);
        }
        var pos = spit.current();
        if (pos != null)
            HuntEffects.particles(session, ACID, pos.x, pos.y, pos.z, splash ? 14 : 4,
                    splash ? .65 : .08, splash ? .24 : .08, splash ? .65 : .08, .01);
        if (!splash) {
            warning = warning.withTimeLeft(impact - now);
            return;
        }
        HuntEffects.particles(session, ParticleTypes.ITEM_SLIME, pos.x, pos.y, pos.z, 14, .55, .2, .55, .12);
        HuntEffects.sound(session, BlockPos.containing(pos), SoundEvents.SLIME_SQUISH, SoundSource.HOSTILE, 1.1f, .72f);
        var shot = spit;
        endSpit();
        nextAttack = now + 60;
        for (var player : players) {
            if (canAttack(player) && shot.covers(player.position(), player.getBoundingBox().getCenter(), this::obstruction))
                player.hurt(damageSources().mobAttack(this), damage);
        }
    }

    void special(int now, List<ServerPlayer> players) {
        if (!def.ranged() && !def.explosive()) return;
        if (spit != null) {
            updateSpit(now, players);
            return;
        }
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
        int windup = explosive ? 16 : HuntSpit.TOTAL;
        warning = HuntTelegraph.circle(-getId(), center.x, center.y, center.z, explosive ? 3.5f : HuntSpit.RADIUS,
                windup, explosive, explosive ? 0xFF6A28 : 0x8DDC40);
        impact = now + windup;
        if (explosive) {
            getNavigation().stop();
            setNoAi(true);
        } else {
            spit = new HuntSpit(center, now);
            getPersistentData().putBoolean("Cs2CoopCasting", true);
            var session = HuntCommands.active();
            if (session != null)
                HuntEffects.sound(session, blockPosition(), SoundEvents.SLIME_JUMP, SoundSource.HOSTILE, 1.5f, .55f);
            updateSpit(now, players);
        }
    }
}
