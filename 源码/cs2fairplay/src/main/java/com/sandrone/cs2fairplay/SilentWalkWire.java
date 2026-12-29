package com.sandrone.cs2fairplay;

import io.netty.buffer.ByteBuf;
import java.util.List;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

final class SilentWalkWire {
    private SilentWalkWire() {}

    static void register(PayloadRegistrar optional) {
        optional.playToServer(Request.TYPE, Request.CODEC, (request, context) -> {
            if (context.player() instanceof ServerPlayer player) SilentWalkServer.request(player, request.held());
        });
        optional.playToClient(View.TYPE, View.CODEC, (view, context) -> SilentWalkClient.accept(view));
    }

    record Request(boolean held) implements CustomPacketPayload {
        static final Type<Request> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(
                Cs2FairPlay.MOD_ID, "silent_walk_request_v1"));
        static final StreamCodec<ByteBuf, Request> CODEC = ByteBufCodecs.BOOL.map(Request::new, Request::held);
        @Override public Type<Request> type() { return TYPE; }
    }

    /** A replacement snapshot, scoped to one listener, including their own permission and raid input policy. */
    record View(ResourceLocation dimension, int self, boolean allowed, boolean raid, List<Integer> holding)
            implements CustomPacketPayload {
        View { holding = List.copyOf(holding); }
        boolean mutes(int source, boolean shift) {
            return !shift && holding.contains(source);
        }
        boolean matches(ResourceLocation level, int listener) {
            return self == listener && dimension.equals(level);
        }
        static final Type<View> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(
                Cs2FairPlay.MOD_ID, "silent_walk_view_v1"));
        static final StreamCodec<ByteBuf, View> CODEC = StreamCodec.composite(
                ResourceLocation.STREAM_CODEC, View::dimension, ByteBufCodecs.VAR_INT, View::self,
                ByteBufCodecs.BOOL, View::allowed, ByteBufCodecs.BOOL, View::raid,
                ByteBufCodecs.VAR_INT.apply(ByteBufCodecs.list()), View::holding, View::new);
        @Override public Type<View> type() { return TYPE; }
    }
}
