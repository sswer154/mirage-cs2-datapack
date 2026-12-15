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

/**
 * Syncs Icebreaker raid role appearance (built-in tactical skin + 3D gear + optional Wedge YSM model)
 * from server to tracking clients.
 */
record BotAppearanceWire(UUID entity, String role, String ysmModel) implements CustomPacketPayload {
    static final String WEDGE_YSM_MODEL = "黑色酒狐";
    static final Type<BotAppearanceWire> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("cs2ai", "bot_appearance"));
    static final StreamCodec<ByteBuf, BotAppearanceWire> CODEC = StreamCodec.composite(
            UUIDUtil.STREAM_CODEC, BotAppearanceWire::entity,
            ByteBufCodecs.STRING_UTF8, BotAppearanceWire::role,
            ByteBufCodecs.STRING_UTF8, BotAppearanceWire::ysmModel,
            BotAppearanceWire::new);

    static String ysmModelFor(BotRole role) {
        return role == BotRole.WEDGE ? WEDGE_YSM_MODEL : "";
    }

    static BotAppearanceWire forBot(TrainingBot bot) {
        if (bot.raid == null) return new BotAppearanceWire(bot.getUUID(), "", "");
        var role = bot.raid.role;
        return new BotAppearanceWire(bot.getUUID(), role.name(), ysmModelFor(role));
    }

    static void register(RegisterPayloadHandlersEvent event, IPayloadHandler<BotAppearanceWire> handler) {
        event.registrar("1").optional().playToClient(TYPE, CODEC, handler);
    }

    @Override
    public Type<BotAppearanceWire> type() {
        return TYPE;
    }
}
