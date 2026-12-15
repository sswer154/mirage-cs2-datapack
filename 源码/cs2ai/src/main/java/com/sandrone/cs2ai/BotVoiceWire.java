package com.sandrone.cs2ai;

import io.netty.buffer.ByteBuf;
import java.util.UUID;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadHandler;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

/** The speaker may already have despawned by the time its final cue arrives. */
record BotVoiceWire(UUID speaker, String path, double x, double y, double z) implements CustomPacketPayload {
    static final Type<BotVoiceWire> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("cs2ai", "bot_voice"));
    static final StreamCodec<ByteBuf, BotVoiceWire> CODEC = StreamCodec.composite(
            UUIDUtil.STREAM_CODEC, BotVoiceWire::speaker, ByteBufCodecs.STRING_UTF8, BotVoiceWire::path,
            ByteBufCodecs.DOUBLE, BotVoiceWire::x, ByteBufCodecs.DOUBLE, BotVoiceWire::y,
            ByteBufCodecs.DOUBLE, BotVoiceWire::z, BotVoiceWire::new);

    static void register(RegisterPayloadHandlersEvent event, IPayloadHandler<BotVoiceWire> handler) {
        event.registrar("1").optional().playToClient(TYPE, CODEC, handler);
    }

    void send(ServerLevel level, BotVoice.Cue cue) {
        var fallback = new ClientboundSoundPacket(BotVoice.sound(cue), SoundSource.HOSTILE,
                x, y, z, 1f, 1f, level.getRandom().nextLong());
        for (var player : level.players()) {
            if (player.distanceToSqr(x, y, z) >= BotVoice.RANGE * BotVoice.RANGE
                    || player.connection == null || !player.connection.isAcceptingMessages()) continue;
            if (NetworkRegistry.hasChannel(player.connection, TYPE.id())) PacketDistributor.sendToPlayer(player, this);
            else player.connection.send(fallback);
        }
    }

    @Override public Type<BotVoiceWire> type() { return TYPE; }
}
