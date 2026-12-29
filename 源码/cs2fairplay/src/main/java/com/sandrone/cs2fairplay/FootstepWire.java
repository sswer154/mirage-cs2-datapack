package com.sandrone.cs2fairplay;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class FootstepWire {
    private record ClientPolicy(ResourceLocation dimension, Set<Integer> sources) {}
    private static ClientPolicy local;
    private static Ranges localRanges;

    private FootstepWire() {}

    /** Server-side lookup, including changes since the last config reload. */
    public static int serverDistance(String action) {
        return FootstepDistanceConfig.distance(Kind.valueOf(action));
    }

    static void register(PayloadRegistrar registrar) {
        registrar.playToClient(Policy.TYPE, Policy.CODEC, (message, context) ->
                local = new ClientPolicy(message.dimension(), new HashSet<>(message.sources())));
    }

    static void registerDistances(PayloadRegistrar registrar) {
        registrar.playToClient(Ranges.TYPE, Ranges.CODEC, (message, context) -> localRanges = message);
    }

    public static int localDistance(Kind kind) {
        return localRanges == null ? kind.defaultDistance : localRanges.distance(kind);
    }

    public static boolean permits(ResourceLocation dimension, int source) {
        return local != null && local.dimension().equals(dimension) && local.sources().contains(source);
    }

    static void resetLocal() {
        local = null;
        localRanges = null;
    }

    public enum Kind {
        SNEAK(4), WALK(20), RUN(20), SPRINT(26), JUMP(12), LANDING(22),
        PRONE(12), PRONE_DOWN(12), PRONE_UP(12);

        final int defaultDistance;

        Kind(int defaultDistance) {
            this.defaultDistance = defaultDistance;
        }

        public boolean mutedBySilentWalk() {
            return this == WALK || this == RUN || this == SPRINT;
        }
    }

    record Ranges(Map<Kind, Integer> distances) implements CustomPacketPayload {
        static final Type<Ranges> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(
                Cs2FairPlay.MOD_ID, "footstep_distances_v1"));
        // Keep the order fixed for this payload version.
        static final StreamCodec<ByteBuf, Ranges> CODEC = StreamCodec.of(
                (buffer, ranges) -> {
                    for (Kind kind : Kind.values()) ByteBufCodecs.VAR_INT.encode(buffer, ranges.distance(kind));
                },
                buffer -> {
                    var distances = new EnumMap<Kind, Integer>(Kind.class);
                    for (Kind kind : Kind.values()) distances.put(kind, ByteBufCodecs.VAR_INT.decode(buffer));
                    return new Ranges(distances);
                });

        Ranges {
            distances = Map.copyOf(distances);
        }

        int distance(Kind kind) {
            int configured = distances.getOrDefault(kind, kind.defaultDistance);
            return configured > 0 ? configured : kind.defaultDistance;
        }

        @Override public Type<Ranges> type() { return TYPE; }
    }

    record Policy(ResourceLocation dimension, List<Integer> sources) implements CustomPacketPayload {
        static final Type<Policy> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Cs2FairPlay.MOD_ID, "footstep_policy_v2"));
        static final StreamCodec<ByteBuf, Policy> CODEC = StreamCodec.composite(
                ResourceLocation.STREAM_CODEC, Policy::dimension,
                ByteBufCodecs.VAR_INT.apply(ByteBufCodecs.list()), Policy::sources, Policy::new);
        @Override public Type<Policy> type() { return TYPE; }
    }
}
