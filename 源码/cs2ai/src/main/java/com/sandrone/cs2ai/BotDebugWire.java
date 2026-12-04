package com.sandrone.cs2ai;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadHandler;

record BotDebugWire(String text) implements CustomPacketPayload {
    static final Type<BotDebugWire> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("cs2ai", "bot_debug"));
    private static final StreamCodec<ByteBuf, BotDebugWire> CODEC =
            ByteBufCodecs.stringUtf8(8192).map(BotDebugWire::new, BotDebugWire::text);

    static void register(RegisterPayloadHandlersEvent event, IPayloadHandler<BotDebugWire> handler) {
        event.registrar("1").optional().playToClient(TYPE, CODEC, handler);
    }

    @Override public Type<BotDebugWire> type() { return TYPE; }
}
