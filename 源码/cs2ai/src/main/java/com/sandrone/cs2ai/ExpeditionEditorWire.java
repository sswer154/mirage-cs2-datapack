package com.sandrone.cs2ai;

import io.netty.buffer.ByteBuf;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadHandler;

final class ExpeditionEditorWire {
    record Open(CompoundTag data) implements CustomPacketPayload {
        static final Type<Open> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("cs2ai", "expedition_editor_open"));
        static final StreamCodec<ByteBuf, Open> CODEC = ByteBufCodecs.COMPOUND_TAG.map(Open::new, Open::data);
        @Override public Type<Open> type() { return TYPE; }
    }

    record Edit(CompoundTag data) implements CustomPacketPayload {
        static final Type<Edit> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("cs2ai", "expedition_editor_edit"));
        static final StreamCodec<ByteBuf, Edit> CODEC = ByteBufCodecs.COMPOUND_TAG.map(Edit::new, Edit::data);
        @Override public Type<Edit> type() { return TYPE; }
    }

    static void register(RegisterPayloadHandlersEvent event, IPayloadHandler<Open> open, IPayloadHandler<Edit> edit) {
        var protocol = event.registrar("1").optional();
        protocol.playToClient(Open.TYPE, Open.CODEC, open);
        protocol.playToServer(Edit.TYPE, Edit.CODEC, edit);
    }
}