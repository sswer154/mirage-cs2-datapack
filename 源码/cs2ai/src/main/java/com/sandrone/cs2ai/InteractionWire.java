package com.sandrone.cs2ai;

import io.netty.buffer.ByteBuf;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadHandler;

final class InteractionWire {
    private InteractionWire() {}

    record Open(CompoundTag data) implements CustomPacketPayload {
        static final Type<Open> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("cs2ai", "interaction_editor_open"));
        static final StreamCodec<ByteBuf, Open> CODEC = ByteBufCodecs.COMPOUND_TAG.map(Open::new, Open::data);
        @Override public Type<Open> type() { return TYPE; }
    }

    record Edit(int token, int action, String map, String target, String group, String name) implements CustomPacketPayload {
        static final Type<Edit> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("cs2ai", "interaction_editor_edit"));
        static final StreamCodec<ByteBuf, Edit> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Edit::token, ByteBufCodecs.VAR_INT, Edit::action,
                ByteBufCodecs.stringUtf8(32), Edit::map, ByteBufCodecs.stringUtf8(36), Edit::target,
                ByteBufCodecs.stringUtf8(36), Edit::group, ByteBufCodecs.stringUtf8(48), Edit::name, Edit::new);
        @Override public Type<Edit> type() { return TYPE; }
    }

    static void register(RegisterPayloadHandlersEvent event, IPayloadHandler<Open> open, IPayloadHandler<Edit> edit) {
        var protocol = event.registrar("1").optional();
        protocol.playToClient(Open.TYPE, Open.CODEC, open);
        protocol.playToServer(Edit.TYPE, Edit.CODEC, edit);
    }
}
