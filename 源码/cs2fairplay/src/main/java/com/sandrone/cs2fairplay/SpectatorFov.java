package com.sandrone.cs2fairplay;

import io.netty.buffer.ByteBuf;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

final class SpectatorFov {
    static final int UPDATE_INTERVAL = 2;
    static final byte ACTION_FIRE = 1;
    static final byte ACTION_RELOAD = 2;
    static final byte ACTION_DRAW = 3;
    static final byte ACTION_MELEE = 4;
    static final byte ACTION_SWING_MAIN = 5;
    static final byte ACTION_SWING_OFF = 6;

    private record Source(Sample sample, int receivedTick) {}
    private static final Map<ServerPlayer, Source> SAMPLES = new IdentityHashMap<>();
    private static final Map<ServerPlayer, RateLimiter> MOTION_LIMITERS = new IdentityHashMap<>();
    private static final Map<ServerPlayer, Delivery> SENT = new IdentityHashMap<>();
    private static final Map<ServerPlayer, RateLimiter> RATE_LIMITERS = new IdentityHashMap<>();

    private static final Map<ServerPlayer, TimedMotion> MOTIONS = new IdentityHashMap<>();
    private static final Map<ServerPlayer, ObservedMotion> DELIVERED = new IdentityHashMap<>();
    private static final Map<ServerPlayer, Outlines> OUTLINES = new IdentityHashMap<>();

    private SpectatorFov() {}

    static void register(PayloadRegistrar protocol) {
        protocol.playToServer(Sample.TYPE, Sample.CODEC, (sample, context) -> {
            if (context.player() instanceof ServerPlayer player) receiveSample(player, sample);
        });
        protocol.playToClient(Observed.TYPE, Observed.CODEC, (sample, context) -> FairPlayClient.acceptFov(sample));
        protocol.playToClient(Action.TYPE, Action.CODEC, (action, context) -> FairPlayClient.acceptAction(action));
        // Visual metadata only. Clients cannot specify an observer, entity ID, sound or arbitrary resource.
        protocol.playToServer(Motion.TYPE, Motion.CODEC, (motion, context) -> {
            if (context.player() instanceof ServerPlayer player && motion.valid() && Cs2FairPlay.ready(player)
                    && MatchFairPlay.publishesSpectatorFov(player)
                    && MOTION_LIMITERS.computeIfAbsent(player, ignored -> new RateLimiter()).allow(player.server.getTickCount()))
                MOTIONS.put(player, new TimedMotion(motion, player.server.getTickCount()));
        });
        protocol.playToClient(ObservedMotion.TYPE, ObservedMotion.CODEC, (sample, context) ->
                FairPlayClient.acceptMotion(sample));
        protocol.playToClient(Outlines.TYPE, Outlines.CODEC, (sample, context) -> FairPlayClient.outlines(sample));
    }

    static boolean supportsView(ServerPlayer viewer) {
        return Cs2FairPlay.ready(viewer) && Cs2FairPlay.hasChannel(viewer, Observed.TYPE.id());
    }

    static boolean supportsSampling(ServerPlayer target) {
        return Cs2FairPlay.ready(target) && Cs2FairPlay.hasChannel(target, Sample.TYPE.id());
    }

    static boolean receiveSample(ServerPlayer player, Sample sample) {
        if (sample == null || !sample.valid() || !MatchFairPlay.publishesSpectatorFov(player)) return false;
        int tick = player.server.getTickCount();
        if (!allowSample(player, tick)) return false;
        var previous = SAMPLES.get(player);
        if (previous != null && !SpectatorViewTimeline.newerSourceTick(sample.frame().latestTick(),
                previous.sample().frame().latestTick(), tick - previous.receivedTick())) return false;
        SAMPLES.put(player, new Source(sample, tick));
        MatchFairPlay.forEachInEyeViewer(player, (viewer, revision) -> deliver(viewer, player, revision, sample));
        return true;
    }

    static void outlines(ServerPlayer viewer, boolean allowed) {
        if (!allowed && !OUTLINES.containsKey(viewer)) return;
        if (!Cs2FairPlay.hasChannel(viewer, Outlines.TYPE.id())) return;
        var message = new Outlines(allowed, allowed ? Deathmatch.outlineIds(viewer) : List.of());
        var last = allowed ? OUTLINES.put(viewer, message) : OUTLINES.remove(viewer);
        if (!message.equals(last)) PacketDistributor.sendToPlayer(viewer, message);
    }

    static void update(ServerPlayer viewer, ServerPlayer target) {
        int revision = MatchFairPlay.observerRevision(viewer);
        if (revision <= 0 || !supportsView(viewer) || !MatchFairPlay.isWatchingPlayer(viewer, target)) {
            clearViewer(viewer);
            return;
        }
        var source = SAMPLES.get(target);
        if (source != null) deliver(viewer, target, revision, source.sample());
        else SENT.remove(viewer);
        var motion = MOTIONS.get(target);
        if (motion != null && viewer.server.getTickCount() - motion.tick() <= 10
                && Cs2FairPlay.hasChannel(viewer, ObservedMotion.TYPE.id())) {
            var sample = new ObservedMotion(target.getId(), revision, motion.value());
            if (!sample.equals(DELIVERED.put(viewer, sample))) PacketDistributor.sendToPlayer(viewer, sample);
        }
    }

    private static boolean allowSample(ServerPlayer player, int serverTick) {
        return RATE_LIMITERS.computeIfAbsent(player, ignored -> new RateLimiter()).allow(serverTick);
    }

    private static void deliver(ServerPlayer viewer, ServerPlayer target, int revision,
                                Sample sample) {
        if (revision <= 0 || revision > 0xFFFF || sample == null || !sample.valid()
                || !Cs2FairPlay.hasChannel(viewer, Observed.TYPE.id())) {
            SENT.remove(viewer);
            return;
        }
        var next = new Delivery(target.getId(), revision, sample.frame().latestTick());
        var previous = SENT.get(viewer);
        if (previous != null && previous.equals(next)) return;
        boolean attachSnapshot = previous == null || previous.targetId != target.getId() || previous.revision != revision;
        var payloadSample = attachSnapshot ? new Sample(sample.frame().asAttachSnapshot()) : sample;
        SENT.put(viewer, next);
        PacketDistributor.sendToPlayer(viewer, new Observed(target.getId(), revision, payloadSample));
    }

    static void sendAction(ServerPlayer viewer, ServerPlayer target, byte kind) {
        int revision = MatchFairPlay.observerRevision(viewer);
        if (revision > 0 && supportsView(viewer) && MatchFairPlay.isWatchingPlayer(viewer, target)
                && Cs2FairPlay.hasChannel(viewer, Action.TYPE.id())) {
            PacketDistributor.sendToPlayer(viewer, new Action(target.getId(), revision, kind));
        }
    }

    static void forget(ServerPlayer player) {
        clearSample(player);
        clearViewer(player);
        OUTLINES.remove(player);
    }

    static void prune(net.minecraft.server.players.PlayerList players) {
        SAMPLES.keySet().removeIf(p -> players.getPlayer(p.getUUID()) != p);
        SENT.keySet().removeIf(p -> players.getPlayer(p.getUUID()) != p);
        MOTION_LIMITERS.keySet().removeIf(p -> players.getPlayer(p.getUUID()) != p);
        RATE_LIMITERS.keySet().removeIf(p -> players.getPlayer(p.getUUID()) != p);
        MOTIONS.keySet().removeIf(p -> players.getPlayer(p.getUUID()) != p);
        DELIVERED.keySet().removeIf(p -> players.getPlayer(p.getUUID()) != p);
        OUTLINES.keySet().removeIf(p -> players.getPlayer(p.getUUID()) != p);
    }

    static void clearSample(ServerPlayer player) {
        SAMPLES.remove(player);
        RATE_LIMITERS.remove(player);
        MOTION_LIMITERS.remove(player);
        MOTIONS.remove(player);
    }

    static void clearViewer(ServerPlayer player) {
        SENT.remove(player);
        DELIVERED.remove(player);
    }

    static void stop() {
        SAMPLES.clear();
        SENT.clear();
        RATE_LIMITERS.clear();
        MOTION_LIMITERS.clear();
        MOTIONS.clear();
        DELIVERED.clear();
        OUTLINES.clear();
    }

    private record Delivery(int targetId, int revision, int latestTick) {}
    private record TimedMotion(Motion value, int tick) {}

    static final class RateLimiter {
        static final double CAPACITY = 12.0;
        static final double REFILL_PER_TICK = 1.25;

        private double tokens = CAPACITY;
        private int lastTick = Integer.MIN_VALUE;

        boolean allow(int serverTick) {
            if (lastTick == Integer.MIN_VALUE) {
                lastTick = serverTick;
            } else if (serverTick - lastTick > 0) {
                tokens = Math.min(CAPACITY, tokens + (serverTick - lastTick) * REFILL_PER_TICK);
                lastTick = serverTick;
            }
            if (tokens < 1.0) return false;
            tokens -= 1.0;
            return true;
        }
    }

    record Outlines(boolean active, List<Integer> entities) implements CustomPacketPayload {
        static final Type<Outlines> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(
                Cs2FairPlay.MOD_ID, "cast_roster_v1"));
        static final StreamCodec<ByteBuf, Outlines> CODEC = StreamCodec.composite(
                ByteBufCodecs.BOOL, Outlines::active, ByteBufCodecs.VAR_INT.apply(ByteBufCodecs.list()),
                Outlines::entities, Outlines::new);

        @Override public Type<Outlines> type() { return TYPE; }
    }

    record Motion(int gun, String clip, int millis, int sequence) implements CustomPacketPayload {
        static final Type<Motion> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(
                Cs2FairPlay.MOD_ID, "watch_clip_v1"));
        static final StreamCodec<ByteBuf, Motion> CODEC = StreamCodec.composite(
                ByteBufCodecs.INT, Motion::gun, ByteBufCodecs.stringUtf8(48), Motion::clip,
                ByteBufCodecs.VAR_INT, Motion::millis, ByteBufCodecs.VAR_INT, Motion::sequence, Motion::new);
        static final Motion IDLE = new Motion(0, "", 0, 0);
        private static final java.util.regex.Pattern CLIP =
                java.util.regex.Pattern.compile("(?:[a-z0-9_]+_)?(?:bolt|draw|reload|put_away|pump|lever|chamber|melee)(?:_[a-z0-9_]+)?");

        static boolean supported(String name) {
            return name != null && name.length() <= 48 && CLIP.matcher(name).matches();
        }

        boolean shouldPublish(Motion previous, int elapsedTicks) {
            if (equals(previous)) return false;
            return previous == null || gun != previous.gun || sequence != previous.sequence
                    || !clip.equals(previous.clip) || millis < previous.millis || elapsedTicks >= UPDATE_INTERVAL;
        }

        boolean valid() {
            return equals(IDLE) || millis >= 0 && millis <= 60_000 && sequence >= 0 && supported(clip);
        }

        @Override public Type<Motion> type() { return TYPE; }
    }

    record ObservedMotion(int target, int revision, Motion motion) implements CustomPacketPayload {
        static final Type<ObservedMotion> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(
                Cs2FairPlay.MOD_ID, "observed_clip_v2"));
        static final StreamCodec<ByteBuf, ObservedMotion> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, ObservedMotion::target, ByteBufCodecs.VAR_INT, ObservedMotion::revision,
                Motion.CODEC, ObservedMotion::motion, ObservedMotion::new);

        @Override public Type<ObservedMotion> type() { return TYPE; }
    }

    record Sample(SpectatorViewTimeline.WireFrame frame) implements CustomPacketPayload {
        static final Type<Sample> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(
                Cs2FairPlay.MOD_ID, "view_sample_v3"));
        static final StreamCodec<ByteBuf, Sample> CODEC = StreamCodec.of(
                (buf, sample) -> {
                    var f = sample.frame();
                    buf.writeShort(f.latestTick());
                    buf.writeByte(f.flags());
                    buf.writeShort(f.prevYawQ());
                    buf.writeShort(f.prevPitchQ());
                    buf.writeByte(f.prevAimQ());
                    buf.writeShort(f.currYawQ());
                    buf.writeShort(f.currPitchQ());
                    buf.writeByte(f.currAimQ());
                    buf.writeShort(f.worldFovQ());
                    buf.writeShort(f.handsFovQ());
                    buf.writeShort(f.aspectQ());
                },
                buf -> new Sample(new SpectatorViewTimeline.WireFrame(
                        buf.readUnsignedShort(),
                        buf.readUnsignedByte(),
                        buf.readUnsignedShort(),
                        buf.readUnsignedShort(),
                        buf.readUnsignedByte(),
                        buf.readUnsignedShort(),
                        buf.readUnsignedShort(),
                        buf.readUnsignedByte(),
                        buf.readUnsignedShort(),
                        buf.readUnsignedShort(),
                        buf.readUnsignedShort())));

        boolean valid() {
            return frame != null && frame.valid();
        }

        @Override public Type<Sample> type() { return TYPE; }
    }

    record Observed(int target, int revision, Sample sample) implements CustomPacketPayload {
        static final Type<Observed> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(
                Cs2FairPlay.MOD_ID, "observed_view_v3"));
        static final StreamCodec<ByteBuf, Observed> CODEC = StreamCodec.of(
                (buf, observed) -> {
                    ByteBufCodecs.VAR_INT.encode(buf, observed.target());
                    buf.writeShort(observed.revision());
                    Sample.CODEC.encode(buf, observed.sample());
                },
                buf -> new Observed(
                        ByteBufCodecs.VAR_INT.decode(buf),
                        buf.readUnsignedShort(),
                        Sample.CODEC.decode(buf)));

        boolean valid() {
            return revision > 0 && revision <= 0xFFFF && sample != null && sample.valid();
        }

        @Override public Type<Observed> type() { return TYPE; }
    }

    record Action(int target, int revision, byte kind) implements CustomPacketPayload {
        static final Type<Action> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(
                Cs2FairPlay.MOD_ID, "observed_action_v2"));
        // Preserve the common two-byte payload for small target ids and the first 15 bindings.
        static final StreamCodec<ByteBuf, Action> CODEC = StreamCodec.of((buf, action) -> {
            ByteBufCodecs.VAR_INT.encode(buf, action.target());
            ByteBufCodecs.VAR_INT.encode(buf, (action.revision() << 3) | (action.kind() & 7));
        }, buf -> {
            int target = ByteBufCodecs.VAR_INT.decode(buf);
            int packed = ByteBufCodecs.VAR_INT.decode(buf);
            return new Action(target, packed >>> 3, (byte) (packed & 7));
        });

        @Override public Type<Action> type() { return TYPE; }
    }
}
