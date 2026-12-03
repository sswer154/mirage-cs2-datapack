package com.sandrone.cs2ai;

import io.netty.buffer.ByteBuf;
import java.util.UUID;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadHandler;

record BotWire(UUID entity, int action) implements CustomPacketPayload {
    static final Type<BotWire> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("cs2ai", "bot_visual_2"));
    private static final StreamCodec<ByteBuf, BotWire> CODEC = StreamCodec.composite(
            UUIDUtil.STREAM_CODEC, BotWire::entity, ByteBufCodecs.VAR_INT, BotWire::action, BotWire::new);

    static void register(RegisterPayloadHandlersEvent event) { register(event, (payload, context) -> {}); }

    static void register(RegisterPayloadHandlersEvent event, IPayloadHandler<BotWire> handler) {
        event.registrar("2").optional().playToClient(TYPE, CODEC, handler);
    }

    @Override public Type<BotWire> type() { return TYPE; }
}
