package com.sandrone.cs2ai;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadHandler;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

/** Per-player precipitation override so clients render snow instead of rain in Icebreaker. */
record RaidAtmosphereWire(boolean snowing) implements CustomPacketPayload {
    private static final Type<RaidAtmosphereWire> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath("cs2ai", "raid_atmosphere"));
    private static final StreamCodec<ByteBuf, RaidAtmosphereWire> CODEC =
            ByteBufCodecs.BOOL.map(RaidAtmosphereWire::new, RaidAtmosphereWire::snowing);

    static void register(RegisterPayloadHandlersEvent event, IPayloadHandler<RaidAtmosphereWire> handler) {
        event.registrar("1").optional().playToClient(TYPE, CODEC, handler);
    }

    static void sync(ServerPlayer player, boolean snowing) {
        if (player.connection != null && player.connection.isAcceptingMessages()
                && NetworkRegistry.hasChannel(player.connection, TYPE.id())) {
            PacketDistributor.sendToPlayer(player, new RaidAtmosphereWire(snowing));
        }
    }

    @Override public Type<RaidAtmosphereWire> type() { return TYPE; }
}
