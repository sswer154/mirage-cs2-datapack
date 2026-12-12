package com.sandrone.cs2fairplay;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/** A report can select a server-observed pose, never apply damage or decide headshots. */
public record HitClaim(int bullet, int target, Vec3 point, Vec3 feet, boolean head) implements CustomPacketPayload {
    static final Type<HitClaim> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Cs2FairPlay.MOD_ID, "hit_claim"));
    private static final StreamCodec<ByteBuf, Vec3> VECTOR = StreamCodec.composite(
            ByteBufCodecs.DOUBLE, Vec3::x, ByteBufCodecs.DOUBLE, Vec3::y, ByteBufCodecs.DOUBLE, Vec3::z, Vec3::new);
    static final StreamCodec<ByteBuf, HitClaim> CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, HitClaim::bullet, ByteBufCodecs.VAR_INT, HitClaim::target,
            VECTOR, HitClaim::point, VECTOR, HitClaim::feet, ByteBufCodecs.BOOL, HitClaim::head, HitClaim::new);

    public record Toggle(boolean enabled) implements CustomPacketPayload {
        static final Type<Toggle> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Cs2FairPlay.MOD_ID, "hit_claim_toggle"));
        static final StreamCodec<ByteBuf, Toggle> CODEC = StreamCodec.composite(
                ByteBufCodecs.BOOL, Toggle::enabled, Toggle::new);

        @Override public Type<Toggle> type() { return TYPE; }
    }

    @Override public Type<HitClaim> type() { return TYPE; }

    static void register(PayloadRegistrar registrar) {
        registrar.playToServer(TYPE, CODEC, (claim, context) -> {
            if (context.player() instanceof ServerPlayer player) claim.receive(player);
        });
        registrar.playToClient(Toggle.TYPE, Toggle.CODEC, (payload, context) ->
                ClientHitTrace.setEnabled(payload.enabled()));
    }

    static void sync(ServerPlayer player) {
        if (player == null || !Cs2FairPlay.hasChannel(player, Toggle.TYPE.id())) return;
        PacketDistributor.sendToPlayer(player, new Toggle(LagCompensation.enabled()));
    }

    static void broadcast(MinecraftServer server, boolean enabled) {
        if (server == null) return;
        Toggle payload = new Toggle(enabled);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (Cs2FairPlay.hasChannel(player, Toggle.TYPE.id())) {
                PacketDistributor.sendToPlayer(player, payload);
            }
        }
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
                || !LagCompensation.candidate(victim, player) || feet.distanceToSqr(victim.position()) > 16
                || point.distanceToSqr(feet) > 16) {
            Cs2FairPlay.debug("[lagcomp] invalid claim bullet={} target={}", bullet, target);
            return;
        }
        state.pending = this;
        state.expires = player.getServer().getTickCount() + LagCompensation.waitBudget(player) + 4;
    }

    public interface Carrier {
        Flight cs2fairplay$claim();
    }

    /** Per-projectile state, collected with the entity, independent on each logical side. */
    public static final class Flight {
        private boolean reported;
        private int waitUntil = -1;
        private int lastWaitedSegment = -1;
        private int pausedTicks;
        private int expires;
        private HitClaim pending;
        private Entity selected;
        private AABB box;
        private boolean settled;

        // Client-side fire-moment alignment so hits match the pose seen when pulling the trigger.
        private boolean fireAnchorBound;
        private long fireTick;
        private float firePartial = 0.5f;
        private int clientSegments;

        boolean hasFireAnchor() { return fireAnchorBound; }
        long fireTick() { return fireTick; }
        float firePartial() { return firePartial; }
        int clientSegments() { return clientSegments; }
        void nextClientSegment() { clientSegments++; }
        void bindFireAnchor(long tick, float partial) {
            this.fireAnchorBound = true;
            this.fireTick = tick;
            this.firePartial = partial;
        }

        public int pausedTicks() { return pausedTicks; }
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
                if (!reported && shot.tickCount <= 40) reported = ClientHitTrace.report(shot, this);
                return false;
            }
            selected = null;
            box = null;
            if (!(shot.getOwner() instanceof ServerPlayer shooter) || shot.tickCount > 40
                    || !LagCompensation.supportsClaims(shooter)) {
                pending = null;
                return false;
            }
            int now = shooter.getServer().getTickCount();
            Vec3 start = shot.position(), rawEnd = start.add(shot.getDeltaMovement());
            Vec3 end = shot.level().clip(new ClipContext(start, rawEnd, ClipContext.Block.COLLIDER,
                    ClipContext.Fluid.NONE, shot)).getLocation();
            if (pending != null) {
                var victim = shot.level().getEntity(pending.target());
                if (victim != null && now <= expires) {
                    box = LagCompensation.verifyClaim(shooter, victim, pending, start, end, pausedTicks);
                    if (box != null) {
                        selected = victim;
                        pending = null;
                        return false;
                    }
                    // The client can already be simulating a later flight segment.
                    if (pending.point().subtract(rawEnd).dot(shot.getDeltaMovement()) > 0) return false;
                }
                Cs2FairPlay.debug("[lagcomp] rejected claim bullet={} target={}", shot.getId(), pending.target());
                pending = null;
            }
            if (reported || shooter.connection.getConnection() == null
                    || shooter.connection.getConnection().channel() == null
                    || !Cs2FairPlay.hasChannel(shooter, TYPE.id())) return false;
            int budget = LagCompensation.waitBudget(shooter);
            int maxTotalPause = budget + 2;
            if (pausedTicks >= maxTotalPause) return false;
            // Give the client one bounded response window on any segment passing near a managed target.
            if (lastWaitedSegment != shot.tickCount && start.distanceToSqr(end) <= 256 * 256
                    && !shot.level().getEntities(shot, new AABB(start, end).inflate(3.5),
                    e -> LagCompensation.candidate(e, shooter)
                            && e.getBoundingBox().inflate(3.5).intersects(start, end)).isEmpty()) {
                lastWaitedSegment = shot.tickCount;
                waitUntil = now + Math.min(budget, maxTotalPause - pausedTicks);
            }
            if (now < waitUntil) {
                pausedTicks++;
                return true;
            }
            return false;
        }
    }
}
