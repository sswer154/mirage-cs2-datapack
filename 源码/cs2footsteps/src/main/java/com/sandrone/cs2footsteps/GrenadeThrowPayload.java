package com.sandrone.cs2footsteps;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/**
 * CS2 三键拉环投掷可选协议 cs2grenade:throw_v1（客户端镜像）。
 */
record GrenadeThrowPayload(Action action, int seq, int slot, ThrowStrength strength) implements CustomPacketPayload {
    enum Action {
        PIN_START,
        RELEASE,
        CANCEL
    }

    enum ThrowStrength {
        HIGH,
        MID,
        LOW
    }

    static final Type<GrenadeThrowPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath("cs2grenade", "throw_v1"));

    static final StreamCodec<ByteBuf, GrenadeThrowPayload> CODEC = StreamCodec.of(
            (buffer, packet) -> {
                FriendlyByteBuf out = new FriendlyByteBuf(buffer);
                out.writeByte(packet.action.ordinal());
                out.writeVarInt(packet.seq);
                out.writeByte(packet.slot);
                out.writeByte(packet.strength.ordinal());
            },
            buffer -> {
                FriendlyByteBuf in = new FriendlyByteBuf(buffer);
                int actionOrd = in.readUnsignedByte();
                if (actionOrd >= Action.values().length) {
                    throw invalid();
                }
                int seq = in.readVarInt();
                if (seq < 0) {
                    throw invalid();
                }
                int slot = in.readUnsignedByte();
                if (slot > 8) {
                    throw invalid();
                }
                int strengthOrd = in.readUnsignedByte();
                if (strengthOrd >= ThrowStrength.values().length) {
                    throw invalid();
                }
                return new GrenadeThrowPayload(
                        Action.values()[actionOrd],
                        seq,
                        slot,
                        ThrowStrength.values()[strengthOrd]);
            });

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Invalid throw_v1");
    }

    @Override
    public Type<GrenadeThrowPayload> type() {
        return TYPE;
    }

    static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").optional().playBidirectional(TYPE, CODEC, (payload, ctx) -> {
            if (ctx.flow() == PacketFlow.CLIENTBOUND) {
                ctx.enqueueWork(() -> GrenadeThrowClient.onServerPayload(payload));
            }
        });
    }
}
