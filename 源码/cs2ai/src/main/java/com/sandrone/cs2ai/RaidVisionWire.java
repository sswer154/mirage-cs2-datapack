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

/** Only the owner receives permission. Switching the goggles is entirely local. */
record RaidVisionWire(boolean active) implements CustomPacketPayload {
    private static final Type<RaidVisionWire> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("cs2ai", "raid_vision_v1"));
    private static final StreamCodec<ByteBuf, RaidVisionWire> CODEC =
            ByteBufCodecs.BOOL.map(RaidVisionWire::new, RaidVisionWire::active);

    static void register(RegisterPayloadHandlersEvent event, IPayloadHandler<RaidVisionWire> handler) {
        event.registrar("1").optional().playToClient(TYPE, CODEC, handler);
    }

    static boolean supported(ServerPlayer player) {
        return player.connection != null && player.connection.isAcceptingMessages()
                && NetworkRegistry.hasChannel(player.connection, TYPE.id());
    }

    static void sync(ServerPlayer player, boolean active) {
        if (supported(player)) PacketDistributor.sendToPlayer(player, new RaidVisionWire(active));
    }

    @Override public Type<RaidVisionWire> type() { return TYPE; }
}
