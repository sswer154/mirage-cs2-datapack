package com.sandrone.cs2ai;

import io.netty.buffer.ByteBuf;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadHandler;

final class RegionEditorWire {
    private RegionEditorWire() {}

    record Open(CompoundTag data) implements CustomPacketPayload {
        static final Type<Open> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("cs2ai", "region_editor_open"));
        static final StreamCodec<ByteBuf, Open> CODEC = ByteBufCodecs.COMPOUND_TAG.map(Open::new, Open::data);
        @Override public Type<Open> type() { return TYPE; }
    }

    record Save(int revision, String map, String name, boolean boundary) implements CustomPacketPayload {
        static final Type<Save> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("cs2ai", "region_editor_save"));
        static final StreamCodec<ByteBuf, Save> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Save::revision, ByteBufCodecs.stringUtf8(32), Save::map,
                ByteBufCodecs.stringUtf8(48), Save::name, ByteBufCodecs.BOOL, Save::boundary, Save::new);
        @Override public Type<Save> type() { return TYPE; }
    }

    record Preview(String map) implements CustomPacketPayload {
        static final Type<Preview> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("cs2ai", "region_editor_preview"));
        static final StreamCodec<ByteBuf, Preview> CODEC = ByteBufCodecs.stringUtf8(32).map(Preview::new, Preview::map);
        @Override public Type<Preview> type() { return TYPE; }
    }

    static void register(RegisterPayloadHandlersEvent event, IPayloadHandler<Open> open, IPayloadHandler<Save> save,
                         IPayloadHandler<Preview> preview) {
        var protocol = event.registrar("1").optional();
        protocol.playToClient(Open.TYPE, Open.CODEC, open);
        protocol.playToServer(Save.TYPE, Save.CODEC, save);
        protocol.playToServer(Preview.TYPE, Preview.CODEC, preview);
    }
}
