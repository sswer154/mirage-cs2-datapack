package com.sandrone.cs2grenade;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/**
 * CS2 三键拉环投掷可选协议 cs2grenade:throw_v1。
 * 旧版客户端不协商此通道，自动回退原有右键投掷逻辑。
 */
public record GrenadeThrowPayload(Action action, int seq, int slot, ThrowStrength strength) implements CustomPacketPayload {
    public enum Action {
        PIN_START,
        RELEASE,
        CANCEL
    }

    public enum ThrowStrength {
        HIGH,
        MID,
        LOW
    }

    public static final Type<GrenadeThrowPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath("cs2grenade", "throw_v1"));

    public static final StreamCodec<ByteBuf, GrenadeThrowPayload> CODEC = StreamCodec.of(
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
            if (ctx.flow() == PacketFlow.SERVERBOUND && ctx.player() instanceof ServerPlayer sp) {
                ctx.enqueueWork(() -> GrenadeManager.onThrowPayload(sp, payload));
            }
        });
    }

    static void sendCancel(ServerPlayer player, int seq, int slot) {
        if (player != null && seq >= 0 && slot >= 0 && slot <= 8
                && GrenadeSoundPayload.supports(player, TYPE.id())) {
            PacketDistributor.sendToPlayer(player, new GrenadeThrowPayload(Action.CANCEL, seq, slot, ThrowStrength.HIGH));
        }
    }
}
