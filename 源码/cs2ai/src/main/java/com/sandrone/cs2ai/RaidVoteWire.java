package com.sandrone.cs2ai;

import io.netty.buffer.ByteBuf;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadHandler;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

/** Optional display channel. Inputs use the same server commands as the chat controls. */
record RaidVoteWire(CompoundTag data) implements CustomPacketPayload {
    static final Type<RaidVoteWire> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("cs2ai", "raid_vote"));
    static final StreamCodec<ByteBuf, RaidVoteWire> CODEC =
            ByteBufCodecs.COMPOUND_TAG.map(RaidVoteWire::new, RaidVoteWire::data);

    static void register(RegisterPayloadHandlersEvent event, IPayloadHandler<RaidVoteWire> handler) {
        event.registrar("1").optional().playToClient(TYPE, CODEC, handler);
    }

    static void send(ServerPlayer p, CompoundTag data) {
        if (p != null && p.connection != null && p.connection.isAcceptingMessages()
                && NetworkRegistry.hasChannel(p.connection, TYPE.id()))
            PacketDistributor.sendToPlayer(p, new RaidVoteWire(data));
    }

    @Override public Type<RaidVoteWire> type() { return TYPE; }
}
