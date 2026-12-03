package com.sandrone.cs2fairplay;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import java.util.IdentityHashMap;
import java.util.Map;

final class SpectatorFov {
    static final int UPDATE_INTERVAL = 1;
    static final byte ACTION_FIRE = 1;
    static final byte ACTION_RELOAD = 2;
    static final byte ACTION_DRAW = 3;
    static final byte ACTION_MELEE = 4;
    static final byte ACTION_SWING_MAIN = 5;
    static final byte ACTION_SWING_OFF = 6;

    private static final float IMMEDIATE_CHANGE = 8f;
    private static final float FOV_EPSILON = 0.05f;
    private static final float ROT_EPSILON = 0.05f;
    private static final float AIM_EPSILON = 0.01f;
    private static final Map<ServerPlayer, Sample> SAMPLES = new IdentityHashMap<>();
    private static final Map<ServerPlayer, Delivery> SENT = new IdentityHashMap<>();

    private SpectatorFov() {}

    static void register(PayloadRegistrar protocol) {
        protocol.playToServer(Sample.TYPE, Sample.CODEC, (sample, context) -> {
            if (context.player() instanceof ServerPlayer player && Cs2FairPlay.ready(player)
                    && MatchFairPlay.publishesSpectatorFov(player) && sample.valid()) {
                SAMPLES.put(player, sample);
            }
        });
        protocol.playToClient(Observed.TYPE, Observed.CODEC, (sample, context) -> FairPlayClient.acceptFov(sample));
        protocol.playToClient(Action.TYPE, Action.CODEC, (action, context) -> FairPlayClient.acceptAction(action));
    }

    static void update(ServerPlayer viewer, ServerPlayer target) {
        var sample = SAMPLES.get(target);
        if (sample == null) {
            SENT.remove(viewer);
            return;
        }
        var observed = new Observed(target.getId(), sample);
        var previous = SENT.get(viewer);
        int now = viewer.getServer().getTickCount();
        if (previous == null || previous.observed.target() != target.getId()
                || sample.shouldSend(previous.observed.fov(), now - previous.tick)) {
            SENT.put(viewer, new Delivery(observed, now));
            PacketDistributor.sendToPlayer(viewer, observed);
        }
    }

    static void sendAction(ServerPlayer viewer, ServerPlayer target, byte kind) {
        if (Cs2FairPlay.ready(viewer)) {
            PacketDistributor.sendToPlayer(viewer, new Action(target.getId(), kind));
        }
    }

    static void forget(ServerPlayer player) {
        clearSample(player);
        clearViewer(player);
    }

    static void clearSample(ServerPlayer player) {
        SAMPLES.remove(player);
    }

    static void clearViewer(ServerPlayer player) {
        SENT.remove(player);
    }

    static void stop() {
        SAMPLES.clear();
        SENT.clear();
    }

    private record Delivery(Observed observed, int tick) {}

    record Sample(float world, float hands, float aspect, float yRot, float xRot, float aim) implements CustomPacketPayload {
        static final Type<Sample> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Cs2FairPlay.MOD_ID, "view_sample_v2"));
        static final StreamCodec<ByteBuf, Sample> CODEC = StreamCodec.composite(
                ByteBufCodecs.FLOAT, Sample::world,
                ByteBufCodecs.FLOAT, Sample::hands,
                ByteBufCodecs.FLOAT, Sample::aspect,
                ByteBufCodecs.FLOAT, Sample::yRot,
                ByteBufCodecs.FLOAT, Sample::xRot,
                ByteBufCodecs.FLOAT, Sample::aim,
                Sample::new);

        boolean valid() {
            return Float.isFinite(world) && Float.isFinite(hands) && Float.isFinite(aspect)
                    && Float.isFinite(yRot) && Float.isFinite(xRot) && Float.isFinite(aim)
                    && world >= 1f && world <= 175f && hands >= 1f && hands <= 175f
                    && aspect >= 0.25f && aspect <= 8f
                    && aim >= 0f && aim <= 1f;
        }

        boolean shouldSend(Sample previous, int ticksSinceLast) {
            if (previous == null) return true;
            boolean fovChanged = Math.abs(previous.world - world) >= FOV_EPSILON
                    || Math.abs(previous.hands - hands) >= FOV_EPSILON
                    || Math.abs(previous.aspect - aspect) >= 0.005f;
            boolean rotChanged = Math.abs(Mth.degreesDifference(previous.yRot, yRot)) >= ROT_EPSILON
                    || Math.abs(previous.xRot - xRot) >= ROT_EPSILON;
            boolean aimChanged = Math.abs(previous.aim - aim) >= AIM_EPSILON;
            if (!fovChanged && !rotChanged && !aimChanged) return false;
            return ticksSinceLast >= UPDATE_INTERVAL
                    || Math.abs(previous.world - world) >= IMMEDIATE_CHANGE
                    || Math.abs(previous.hands - hands) >= IMMEDIATE_CHANGE
                    || Math.abs(previous.aspect - aspect) >= 0.005f;
        }

        double worldForAspect(float viewerAspect, boolean clampForFairPlay) {
            if (!clampForFairPlay || viewerAspect <= aspect) return world;
            double halfAngle = Math.tan(Math.toRadians(world) / 2);
            return Math.toDegrees(2 * Math.atan(halfAngle * aspect / viewerAspect));
        }

        @Override public Type<Sample> type() { return TYPE; }
    }

    record Observed(int target, Sample fov) implements CustomPacketPayload {
        static final Type<Observed> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Cs2FairPlay.MOD_ID, "observed_view_v2"));
        static final StreamCodec<ByteBuf, Observed> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Observed::target, Sample.CODEC, Observed::fov, Observed::new);

        @Override public Type<Observed> type() { return TYPE; }
    }

    record Action(int target, byte kind) implements CustomPacketPayload {
        static final Type<Action> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Cs2FairPlay.MOD_ID, "observed_action_v1"));
        static final StreamCodec<ByteBuf, Action> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Action::target, ByteBufCodecs.BYTE, Action::kind, Action::new);

        @Override public Type<Action> type() { return TYPE; }
    }
}
