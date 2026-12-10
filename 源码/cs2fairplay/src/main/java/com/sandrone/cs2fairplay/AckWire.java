package com.sandrone.cs2fairplay;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/** Client-reported server game time that was last rendered. */
public final class AckWire {
    private AckWire() {}

    public record Ack(int tick) implements CustomPacketPayload {
        public static final Type<Ack> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(Cs2FairPlay.MOD_ID, "render_ack"));
        public static final StreamCodec<ByteBuf, Ack> CODEC =
                ByteBufCodecs.VAR_INT.map(Ack::new, Ack::tick);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    static void register(PayloadRegistrar registrar) {
        registrar.playToServer(Ack.TYPE, Ack.CODEC, (payload, context) -> {
            if (context.player() instanceof ServerPlayer player) {
                LagCompensation.acceptAck(player, payload.tick());
            }
        });
    }
}
