package com.sandrone.cs2ai;

import io.netty.buffer.ByteBuf;
import java.util.UUID;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadHandler;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

/** Permission stays owner-only. The separate optional channels relay the current view. */
record RaidVisionWire(boolean active) implements CustomPacketPayload {
    private static final Type<RaidVisionWire> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("cs2ai", "raid_vision_v1"));
    private static final StreamCodec<ByteBuf, RaidVisionWire> CODEC =
            ByteBufCodecs.BOOL.map(RaidVisionWire::new, RaidVisionWire::active);

    static void register(RegisterPayloadHandlersEvent event, IPayloadHandler<RaidVisionWire> handler) {
        register(event, handler, (payload, context) -> {});
    }

    static void register(RegisterPayloadHandlersEvent event, IPayloadHandler<RaidVisionWire> handler,
                         IPayloadHandler<View> observe) {
        var registrar = event.registrar("1").optional();
        registrar.playToClient(TYPE, CODEC, handler);
        registrar.playToClient(View.TYPE, View.CODEC, observe);
        registrar.playToServer(Switch.TYPE, Switch.CODEC, (payload, context) -> {
            if (context.player() instanceof ServerPlayer player) RaidVisionRelay.toggle(player, payload.on());
        });
    }

    static boolean supported(ServerPlayer player) {
        return player.connection != null && player.connection.isAcceptingMessages()
                && NetworkRegistry.hasChannel(player.connection, TYPE.id());
    }

    static void sync(ServerPlayer player, boolean active) {
        RaidVisionRelay.permit(player, active);
        if (supported(player)) PacketDistributor.sendToPlayer(player, new RaidVisionWire(active));
    }

    record Switch(boolean on) implements CustomPacketPayload {
        static final Type<Switch> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("cs2ai", "raid_vision_switch_v1"));
        static final StreamCodec<ByteBuf, Switch> CODEC = ByteBufCodecs.BOOL.map(Switch::new, Switch::on);
        @Override public Type<Switch> type() { return TYPE; }
    }

    record View(int entity, UUID player) implements CustomPacketPayload {
        static final View OFF = new View(-1, new UUID(0, 0));
        static final Type<View> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("cs2ai", "raid_vision_view_v1"));
        static final StreamCodec<ByteBuf, View> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, View::entity, UUIDUtil.STREAM_CODEC, View::player, View::new);
        @Override public Type<View> type() { return TYPE; }
    }

    @Override public Type<RaidVisionWire> type() { return TYPE; }
}
