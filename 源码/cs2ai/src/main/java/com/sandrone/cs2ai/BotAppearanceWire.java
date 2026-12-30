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

    // Do not key off an entity class or a translated name. The YSM proxy has the bot UUID
    // but each loot display has a different one, even when it stands in the same spot.
    static boolean hideLabel(java.util.Map<UUID, ?> raidAppearances, UUID entityId) {
        return raidAppearances.containsKey(entityId);
    }

    static BotAppearanceWire forBot(TrainingBot bot) {
        if (bot.raid == null) return new BotAppearanceWire(bot.getUUID(), "", "");
        var role = bot.raid.role;
        // Keep the existing appearance channel. The reserved prefix refers only to bundled art.
        String model = ysmModelFor(role);
        if (bot.raidMatch != null && bot.raidMatch.terminal) {
            var skin = switch (bot.raid.faction) {
                case RUAF -> "ruaf";
                case CIVILIAN -> "civilian";
                case SCAV -> "scav";
                case FOX -> "fox";
                default -> role.name().toLowerCase(java.util.Locale.ROOT);
            };
            model = "terminal/" + skin;
        }
        return new BotAppearanceWire(bot.getUUID(), role.name(), model);
    }

    static void register(RegisterPayloadHandlersEvent event, IPayloadHandler<BotAppearanceWire> handler) {
        event.registrar("1").optional().playToClient(TYPE, CODEC, handler);
    }

    @Override
    public Type<BotAppearanceWire> type() {
        return TYPE;
    }
}
