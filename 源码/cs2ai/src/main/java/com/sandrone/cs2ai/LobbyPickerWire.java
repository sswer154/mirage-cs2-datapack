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

/** Optional client UI. The shop mod remains responsible for the selection. */
public final class LobbyPickerWire {
    record Open(CompoundTag data) implements CustomPacketPayload {
        static final Type<Open> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("cs2ai", "lobby_picker_open"));
        static final StreamCodec<ByteBuf, Open> CODEC = ByteBufCodecs.COMPOUND_TAG.map(Open::new, Open::data);
        @Override public Type<Open> type() { return TYPE; }
    }

    record Select(int token, int index) implements CustomPacketPayload {
        static final Type<Select> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("cs2ai", "lobby_picker_select"));
        static final StreamCodec<ByteBuf, Select> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Select::token, ByteBufCodecs.VAR_INT, Select::index, Select::new);
        @Override public Type<Select> type() { return TYPE; }
    }

    public static boolean supported(ServerPlayer player) {
        return player.connection != null && NetworkRegistry.hasChannel(player.connection, Open.TYPE.id());
    }

    public static void open(ServerPlayer player, CompoundTag data) {
        if (supported(player)) PacketDistributor.sendToPlayer(player, new Open(data));
    }

    static void select(ServerPlayer player, Select choice) {
        try {
            var access = Class.forName("com.sandrone.cs2shop.LobbyPickerAccess");
            access.getMethod("select", ServerPlayer.class, int.class, int.class)
                    .invoke(null, player, choice.token(), choice.index());
        } catch (ClassNotFoundException | NoSuchMethodException unavailable) {
            // Shop is optional and older shop versions have no searchable picker.
        } catch (ReflectiveOperationException failure) {
            org.slf4j.LoggerFactory.getLogger(LobbyPickerWire.class).warn("Lobby picker selection failed", failure);
        }
    }

    static void register(RegisterPayloadHandlersEvent event, IPayloadHandler<Open> open, IPayloadHandler<Select> select) {
        var protocol = event.registrar("1").optional();
        protocol.playToClient(Open.TYPE, Open.CODEC, open);
        protocol.playToServer(Select.TYPE, Select.CODEC, select);
    }
}
