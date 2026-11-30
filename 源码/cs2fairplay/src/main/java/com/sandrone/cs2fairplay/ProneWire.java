package com.sandrone.cs2fairplay;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

final class ProneWire {
    private ProneWire() {}

    static void register(PayloadRegistrar protocol) {
        protocol.playToServer(Request.TYPE, Request.CODEC, (payload, context) -> {
            if (context.player() instanceof ServerPlayer player) ProneServer.request(player, payload.down());
        });
        protocol.playToClient(View.TYPE, View.CODEC, (payload, context) -> ProneClient.accept(payload));
    }

    record Request(boolean down) implements CustomPacketPayload {
        static final Type<Request> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Cs2FairPlay.MOD_ID, "prone_request_v2"));
        static final StreamCodec<ByteBuf, Request> CODEC = ByteBufCodecs.BOOL.map(Request::new, Request::down);

        @Override
        public Type<Request> type() {
            return TYPE;
        }
    }

    record View(int subject, int phase, int remaining, boolean own, boolean moving) implements CustomPacketPayload {
        static final Type<View> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Cs2FairPlay.MOD_ID, "prone_view_v2"));
        static final StreamCodec<ByteBuf, View> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, View::subject, ByteBufCodecs.VAR_INT, View::phase,
                ByteBufCodecs.VAR_INT, View::remaining, ByteBufCodecs.BOOL, View::own,
                ByteBufCodecs.BOOL, View::moving, View::new);

        @Override
        public Type<View> type() {
            return TYPE;
        }
    }
}
