package com.sandrone.cs2pve.hunt;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Husk;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Server-only living hit proxy. Vanilla husk tracking keeps other modes independent of the client
 * renderer. Unlike marker armor stands, this reaches the NeoForge incoming damage event for TaCZ.
 * It has no zombie goals, loot, persistence on disk or unsolicited equipment interaction.
 */
public final class HuntBossActor extends Husk {
    private final Set<ServerPlayer> viewers = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Map<Projectile, HuntBossPart.Hit> impacts = new WeakHashMap<>();
    private final HuntBossPart.Rig rig;
    private int feedbackTick = Integer.MIN_VALUE;
    private final Map<java.util.UUID, HuntWire.HitType> feedback = new java.util.HashMap<>();
    private HuntBossPose pose;

    HuntBossActor(ServerLevel level, HuntBossPose.Kind kind, HuntBossPart.Rig rig,
                  Vec3 feet, float yaw, float width, float height, int flags) {
        super(EntityType.HUSK, level);
        this.rig = rig;
        this.pose = new HuntBossPose(kind, HuntBossPose.Motion.IDLE, level.getGameTime(), 0, flags, yaw, width, height);
        setPersistenceRequired();
        setSilent(true);
        setCanPickUpLoot(false);
        setNoAi(!kind.isBoss());
        setNoGravity(!kind.isBoss());
        getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1.0);
        refreshDimensions();
        moveTo(feet.x, feet.y, feet.z, yaw, 0);
        face(yaw);
    }

    void face(float yaw) {
        setYRot(yaw);
        yBodyRot = yaw;
        setYHeadRot(yaw);
    }

    void animate(HuntBossPose.Motion motion, int duration, int flags) {
        pose = new HuntBossPose(pose.kind(), motion, level().getGameTime(), duration, flags, getYRot(), pose.width(), pose.height());
        publish();
    }

    void setFlags(int flags) {
        if (pose.flags() == flags) return;
        pose = new HuntBossPose(pose.kind(), pose.motion(), pose.startedAt(), pose.duration(), flags,
                pose.yaw(), pose.width(), pose.height());
        publish();
    }

    private void publish() {
        if (viewers.isEmpty()) return;
        var packet = new HuntBossWire.PosePayload(getId(), getUUID(), pose);
        for (ServerPlayer player : viewers) {
            if (broadcastToPlayer(player)) HuntBossWire.send(player, packet);
        }
    }

    @Override public boolean broadcastToPlayer(ServerPlayer player) {
        HuntSession session = HuntCommands.active();
        return session != null && session.level == level()
                && session.canObserve(player) && super.broadcastToPlayer(player);
    }

    @Override public void startSeenByPlayer(ServerPlayer player) {
        super.startSeenByPlayer(player);
        if (broadcastToPlayer(player) && viewers.add(player)) {
            HuntBossWire.send(player, new HuntBossWire.PosePayload(getId(), getUUID(), pose));
        }
    }

    @Override public void stopSeenByPlayer(ServerPlayer player) {
        viewers.remove(player);
        super.stopSeenByPlayer(player);
    }

    @Override public EntityDimensions getDefaultDimensions(Pose vanillaPose) {
        if (pose == null) return super.getDefaultDimensions(vanillaPose);
        return EntityDimensions.scalable(pose.width(), pose.height()).withEyeHeight(pose.height() * 0.85f);
    }

    @Override protected AABB makeBoundingBox() {
        AABB bounds = super.makeBoundingBox();
        return pose != null && pose.kind() == HuntBossPose.Kind.BARRICADE ? barrierBounds(bounds, pose.yaw()) : bounds;
    }

    /** Cardinal orientation on the face of the physical barricade. */
    public static AABB barrierBounds(AABB bounds, float yaw) {
        Vec3 c = bounds.getCenter();
        boolean xNormal = Math.abs(Math.sin(Math.toRadians(yaw))) > 0.5;
        return xNormal ? new AABB(c.x - 0.25, bounds.minY, bounds.minZ, c.x + 0.25, bounds.maxY, bounds.maxZ)
                       : new AABB(bounds.minX, bounds.minY, c.z - 0.25, bounds.maxX, bounds.maxY, c.z + 0.25);
    }

    static ServerPlayer shooter(DamageSource source, HuntSession session) {
        Entity attacker = source.getEntity();
        if (source.getDirectEntity() instanceof Projectile projectile && projectile.getOwner() != null) {
            attacker = projectile.getOwner();
        }
        return attacker instanceof ServerPlayer player && session.isCombatant(player) ? player : null;
    }

    /** Called during the actual TaCZ clip, before TaCZ emits one or both damage channels. */
    public Optional<Vec3> clipShot(Projectile projectile, Vec3 from, Vec3 to) {
        HuntSession session = HuntCommands.active();
        if (session == null || session.level != level() || !(projectile.getOwner() instanceof ServerPlayer player)
                || !session.isCombatant(player)) return Optional.empty();
        if (rig == null || rig.parts().isEmpty()) {
            var point = getBoundingBox().contains(from) ? Optional.of(from) : getBoundingBox().clip(from, to);
            point.ifPresent(pos -> impacts.put(projectile, new HuntBossPart.Hit(null, pos)));
            return point;
        }
        HuntBossPart.Hit hit = rig.trace(position(), getYRot(), from, to);
        if (hit == null) return Optional.empty();
        impacts.put(projectile, hit);
        return Optional.of(hit.point());
    }

    HuntBossPart.PartState impactPart(Projectile projectile) {
        if (projectile == null) return null;
        HuntBossPart.Hit hit = impacts.get(projectile);
        if (hit != null) return hit.part();
        // Vanilla arrows and other mods may not use TaCZ clipping. Never promote a miss
        // to the nearest weak spot; use only a real ray along this projectile's path.
        Vec3 step = projectile.getDeltaMovement();
        if (step.lengthSqr() < 1e-8) return null;
        hit = rig.trace(position(), getYRot(), projectile.position().subtract(step), projectile.position().add(step));
        if (hit != null) impacts.put(projectile, hit);
        return hit == null ? null : hit.part();
    }

    // The physical shot may deliver both normal and AP channels or several pellets.
    // Keep their damage, but coalesce the cosmetic packets per actor and per shooter.
    void confirm(HuntSession session, ServerPlayer shooter, Projectile projectile, HuntWire.HitType hit) {
        int now = session.level.getServer().getTickCount();
        if (feedbackTick != now) {
            feedbackTick = now;
            feedback.clear();
            var hurt = new net.minecraft.network.protocol.game.ClientboundHurtAnimationPacket(this);
            for (var viewer : viewers) {
                if (HuntBossWire.connected(viewer) && broadcastToPlayer(viewer)) viewer.connection.send(hurt);
            }
            var impact = projectile == null ? null : impacts.get(projectile);
            var eye = shooter.getEyePosition();
            var point = impact != null ? impact.point() : getBoundingBox().clip(eye,
                    eye.add(shooter.getLookAngle().scale(96))).orElse(getBoundingBox().getCenter());
            var particles = switch (pose.kind()) {
                case NEST -> net.minecraft.core.particles.ParticleTypes.ITEM_SLIME;
                case BARRICADE -> net.minecraft.core.particles.ParticleTypes.CRIT;
                case PILLAR, BARREL, CRYO -> net.minecraft.core.particles.ParticleTypes.ELECTRIC_SPARK;
                default -> hit == HuntWire.HitType.SHIELD ? net.minecraft.core.particles.ParticleTypes.ELECTRIC_SPARK
                        : net.minecraft.core.particles.ParticleTypes.DAMAGE_INDICATOR;
            };
            HuntEffects.particles(session, particles, point.x, point.y, point.z, 4, .09, .09, .09, .09);
        }
        var previous = feedback.get(shooter.getUUID());
        if (previous == null || hit.ordinal() > previous.ordinal()) {
            feedback.put(shooter.getUUID(), hit);
            HuntWire.sendHit(shooter, new HuntWire.HitFeedbackPayload(hit, pose.kind()));
        }
    }

    @Override public boolean hurt(DamageSource source, float amount) {
        HuntSession session = HuntCommands.active();
        if (session == null || session.level != level() || shooter(source, session) == null) return false;
        // NeoForge 21.1 can return on a cancelled IncomingDamageEvent before popping its container.
        // Do not retain every projectile for a multi-minute fight.
        int depth = damageContainers.size();
        try {
            return super.hurt(source, amount);
        } finally {
            while (damageContainers.size() > depth) damageContainers.pop();
        }
    }

    @Override public void travel(Vec3 input) {
        // Body motion during a cast is either locked or explicitly swept by HuntBoss.
        // A stale navigation input or water current must never slide the damage zone.
        if (isNoAi()) setDeltaMovement(Vec3.ZERO);
        else super.travel(input);
    }

    @Override protected void registerGoals() {}
    @Override protected boolean shouldDespawnInPeaceful() { return false; }
    @Override protected boolean convertsInWater() { return false; }
    @Override public boolean shouldBeSaved() { return false; }
    @Override public boolean canBeSeenAsEnemy() { return false; }
    @SuppressWarnings("deprecation") // NeoForge marks this override-only hook deprecated for direct calls.
    @Override public boolean canBeAffected(MobEffectInstance effect) { return false; }
    @Override public boolean canBeLeashed() { return false; }
    @Override protected boolean canRide(Entity vehicle) { return false; }
    @Override protected boolean canAddPassenger(Entity rider) { return false; }
    @Override public boolean canUsePortal(boolean passenger) { return false; }
    @Override public boolean isPushable() { return false; }
    @Override protected void pushEntities() {}
    @Override public void push(Entity other) {}
    @Override public void push(double x, double y, double z) {}
    @Override public boolean shouldDropExperience() { return false; }
    @Override protected boolean shouldDropLoot() { return false; }
    @Override protected void dropAllDeathLoot(ServerLevel level, DamageSource source) {}
}
