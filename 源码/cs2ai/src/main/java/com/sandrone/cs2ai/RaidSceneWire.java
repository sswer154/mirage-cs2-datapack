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

/** Optional, sent on changes and once per snow cycle. Older clients still get real lights and weather. */
record RaidSceneWire(CompoundTag data) implements CustomPacketPayload {
    record State(boolean participant, boolean snow, boolean blackout, boolean paused) {}

    private static final Type<RaidSceneWire> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath("cs2ai", "raid_scene_v1"));
    private static final StreamCodec<ByteBuf, RaidSceneWire> CODEC =
            ByteBufCodecs.COMPOUND_TAG.map(RaidSceneWire::new, RaidSceneWire::data);

    static void register(RegisterPayloadHandlersEvent event, IPayloadHandler<RaidSceneWire> handler) {
        event.registrar("1").optional().playToClient(TYPE, CODEC, handler);
    }

    static CompoundTag describe(RaidLighting lights, State previous, State now, int elapsed) {
        var tag = new CompoundTag();
        tag.putLong("origin", lights.offset.asLong());
        tag.putBoolean("participant", now.participant);
        tag.putBoolean("snow", now.snow);
        tag.putBoolean("paused", now.paused);
        tag.putInt("outage", elapsed);
        tag.putInt("weatherTick", RaidLoop.weatherTick());
        tag.putBoolean("start", previous != null && !previous.blackout && previous.participant
                && now.blackout && elapsed <= 1);
        tag.putLongArray("marks", lights.markers());
        return tag;
    }

    static void send(ServerPlayer player, CompoundTag data) {
        if (player.connection != null && player.connection.isAcceptingMessages()
                && NetworkRegistry.hasChannel(player.connection, TYPE.id())) {
            PacketDistributor.sendToPlayer(player, new RaidSceneWire(data));
        }
    }

    @Override public Type<RaidSceneWire> type() { return TYPE; }
}
