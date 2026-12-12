package com.sandrone.cs2fairplay;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/** A report can select a server-observed pose, never apply damage or decide headshots. */
public record HitClaim(int bullet, int target, Vec3 point, Vec3 feet, boolean head) implements CustomPacketPayload {
    static final Type<HitClaim> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Cs2FairPlay.MOD_ID, "hit_claim"));
    private static final StreamCodec<ByteBuf, Vec3> VECTOR = StreamCodec.composite(
            ByteBufCodecs.DOUBLE, Vec3::x, ByteBufCodecs.DOUBLE, Vec3::y, ByteBufCodecs.DOUBLE, Vec3::z, Vec3::new);
    static final StreamCodec<ByteBuf, HitClaim> CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, HitClaim::bullet, ByteBufCodecs.VAR_INT, HitClaim::target,
            VECTOR, HitClaim::point, VECTOR, HitClaim::feet, ByteBufCodecs.BOOL, HitClaim::head, HitClaim::new);

    @Override public Type<HitClaim> type() { return TYPE; }

    static void register(PayloadRegistrar registrar) {
        registrar.playToServer(TYPE, CODEC, (claim, context) -> {
            if (context.player() instanceof ServerPlayer player) claim.receive(player);
        });
    }

    void receive(ServerPlayer player) {
        var entity = player.level().getEntity(bullet);
        if (!(entity instanceof Projectile shot) || !(shot instanceof Carrier carrier)
                || shot.getOwner() != player || !shot.isAlive() || shot.tickCount > 40) return;
        var state = carrier.cs2fairplay$claim();
        if (state.reported) return;
        state.reported = true;
        var victim = player.level().getEntity(target);
        if (victim == null || !LagCompensation.supportsClaims(player)
                || !Double.isFinite(point.lengthSqr()) || !Double.isFinite(feet.lengthSqr())
                || !LagCompensation.candidate(victim, player) || feet.distanceToSqr(victim.position()) > 9
                || point.distanceToSqr(feet) > 16) {
            Cs2FairPlay.debug("[lagcomp] invalid claim bullet={} target={}", bullet, target);
            return;
        }
        state.pending = this;
        state.expires = player.getServer().getTickCount() + LagCompensation.waitBudget(player);
    }

    public interface Carrier {
        Flight cs2fairplay$claim();
    }

    /** Per-projectile state, collected with the entity, independent on each logical side. */
    public static final class Flight {
        private boolean reported;
        private int waitUntil = -1;
        private int expires;
        private HitClaim pending;
        private Entity selected;
        private AABB box;
        private boolean settled;

        public AABB boxFor(Entity target) { return selected == target ? box : null; }
        public Vec3 relativeOrigin(Entity target) {
            return target.position().add(box.getCenter().subtract(target.getBoundingBox().getCenter()));
        }
        public boolean verified() { return selected != null; }
        public void hit(Entity target) {
            settled = target == selected;
            reported = true;
            pending = null;
        }
        public boolean settled() { return settled; }

        public boolean pause(Projectile shot) {
            if (shot.level().isClientSide()) {
                if (!reported && shot.tickCount <= 40) reported = ClientHitTrace.report(shot);
                return false;
            }
            selected = null;
            box = null;
            if (!(shot.getOwner() instanceof ServerPlayer shooter) || shot.tickCount > 40
                    || !LagCompensation.supportsClaims(shooter)) return false;
            int now = shooter.getServer().getTickCount();
            Vec3 start = shot.position(), end = start.add(shot.getDeltaMovement());
            if (pending != null) {
                var victim = shot.level().getEntity(pending.target());
                if (victim != null && now <= expires) {
                    box = LagCompensation.verifyClaim(shooter, victim, pending, start, end);
                    if (box != null) {
                        selected = victim;
                        pending = null;
                        return false;
                    }
                    // The client can already be simulating the next segment.
                    if (pending.point().subtract(end).dot(shot.getDeltaMovement()) > 0) return false;
                }
                Cs2FairPlay.debug("[lagcomp] rejected claim bullet={} target={}", shot.getId(), pending.target());
                pending = null;
            }
            if (reported || shooter.connection.getConnection() == null
                    || shooter.connection.getConnection().channel() == null
                    || !Cs2FairPlay.hasChannel(shooter, TYPE.id())) return false;
            // A fast bullet can be discarded against a wall before the first client tick.
            // Give it one bounded response window, only on a segment close to a managed target.
            if (waitUntil < 0 && start.distanceToSqr(end) <= 256 * 256
                    && !shot.level().getEntities(shot, new AABB(start, end).inflate(2),
                    e -> LagCompensation.candidate(e, shooter)
                            && e.getBoundingBox().inflate(2).intersects(start, end)).isEmpty()) {
                waitUntil = now + LagCompensation.waitBudget(shooter);
            }
            return now < waitUntil;
        }
    }
}
