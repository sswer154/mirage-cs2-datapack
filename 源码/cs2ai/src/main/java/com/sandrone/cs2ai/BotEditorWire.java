package com.sandrone.cs2ai;

import io.netty.buffer.ByteBuf;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadHandler;

final class BotEditorWire {
    private BotEditorWire() {}

    record Open(CompoundTag data) implements CustomPacketPayload {
        static final Type<Open> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("cs2ai", "bot_editor_open"));
        static final StreamCodec<ByteBuf, Open> CODEC = ByteBufCodecs.COMPOUND_TAG.map(Open::new, Open::data);
        @Override public Type<Open> type() { return TYPE; }
    }

    record Edit(int token, int action, String map, String name, int difficulty, int health, int armor, String weapon, CompoundTag options)
            implements CustomPacketPayload {
        Edit(int token, int action, String map, String name, int difficulty, int health, int armor, String weapon) {
            this(token, action, map, name, difficulty, health, armor, weapon, new CompoundTag());
        }
        static final Type<Edit> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("cs2ai", "bot_editor_edit"));
        static final StreamCodec<ByteBuf, Edit> CODEC = StreamCodec.of((buf, edit) -> {
            ByteBufCodecs.VAR_INT.encode(buf, edit.token);
            ByteBufCodecs.VAR_INT.encode(buf, edit.action);
            ByteBufCodecs.stringUtf8(32).encode(buf, edit.map);
            ByteBufCodecs.stringUtf8(48).encode(buf, edit.name);
            ByteBufCodecs.VAR_INT.encode(buf, edit.difficulty);
            ByteBufCodecs.VAR_INT.encode(buf, edit.health);
            ByteBufCodecs.VAR_INT.encode(buf, edit.armor);
            ByteBufCodecs.stringUtf8(96).encode(buf, edit.weapon);
            ByteBufCodecs.COMPOUND_TAG.encode(buf, edit.options);
        }, buf -> new Edit(ByteBufCodecs.VAR_INT.decode(buf), ByteBufCodecs.VAR_INT.decode(buf),
                ByteBufCodecs.stringUtf8(32).decode(buf), ByteBufCodecs.stringUtf8(48).decode(buf),
                ByteBufCodecs.VAR_INT.decode(buf), ByteBufCodecs.VAR_INT.decode(buf), ByteBufCodecs.VAR_INT.decode(buf),
                ByteBufCodecs.stringUtf8(96).decode(buf), ByteBufCodecs.COMPOUND_TAG.decode(buf)));
        @Override public Type<Edit> type() { return TYPE; }
    }

    static void register(RegisterPayloadHandlersEvent event, IPayloadHandler<Open> open, IPayloadHandler<Edit> edit) {
        var protocol = event.registrar("2").optional();
        protocol.playToClient(Open.TYPE, Open.CODEC, open);
        protocol.playToServer(Edit.TYPE, Edit.CODEC, edit);
    }
}
