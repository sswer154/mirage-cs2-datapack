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

/** Suppress local door prediction only for participants. The server still controls every interaction. */
record RaidDoorWire(boolean active) implements CustomPacketPayload {
    private static final Type<RaidDoorWire> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("cs2ai", "raid_doors"));
    private static final StreamCodec<ByteBuf, RaidDoorWire> CODEC =
            ByteBufCodecs.BOOL.map(RaidDoorWire::new, RaidDoorWire::active);

    static void register(RegisterPayloadHandlersEvent event, IPayloadHandler<RaidDoorWire> handler) {
        event.registrar("1").optional().playToClient(TYPE, CODEC, handler);
    }

    static void sync(ServerPlayer player, boolean active) {
        // Enter and exit both reset the local goggles. The current kit grants them afterwards.
        RaidVisionRelay.permit(player, false);
        if (player.connection != null && player.connection.isAcceptingMessages()
                && NetworkRegistry.hasChannel(player.connection, TYPE.id())) {
            PacketDistributor.sendToPlayer(player, new RaidDoorWire(active));
        }
    }

    @Override public Type<RaidDoorWire> type() { return TYPE; }
}
