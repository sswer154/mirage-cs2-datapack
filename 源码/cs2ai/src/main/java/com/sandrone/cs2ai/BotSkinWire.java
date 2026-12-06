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

record BotSkinWire(UUID id, byte[] png, boolean slim) implements CustomPacketPayload {
    static final int MAX_BYTES = 32768;
    static final Type<BotSkinWire> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("cs2ai", "bot_skin"));
    private static final StreamCodec<ByteBuf, BotSkinWire> CODEC = StreamCodec.composite(
            UUIDUtil.STREAM_CODEC, BotSkinWire::id, ByteBufCodecs.byteArray(MAX_BYTES), BotSkinWire::png,
            ByteBufCodecs.BOOL, BotSkinWire::slim, BotSkinWire::new);
    static void register(RegisterPayloadHandlersEvent event, IPayloadHandler<BotSkinWire> handler) {
        event.registrar("1").optional().playToClient(TYPE, CODEC, handler);
    }
    @Override public Type<BotSkinWire> type() { return TYPE; }
}
