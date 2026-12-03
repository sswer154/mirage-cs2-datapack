package com.sandrone.cs2fairplay;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.netty.buffer.ByteBuf;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import java.util.List;
import java.util.UUID;

final class LobbyBook {
    private LobbyBook() {}

    static void commands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("cs2lobbybook")
                .requires(source -> source.hasPermission(2))
                .then(Commands.argument("token", UuidArgument.uuid()).executes(context -> {
                    var player = context.getSource().getPlayerOrException();
                    if (!player.hasPermissions(2) || !NetworkRegistry.hasChannel(player.connection, Open.TYPE.id())
                            || !NetworkRegistry.hasChannel(player.connection, Save.TYPE.id())) {
                        context.getSource().sendFailure(Component.literal("书本改名需要安装新版公平模组，或改用聊天、铁砧"));
                        return 0;
                    }
                    PacketDistributor.sendToPlayer(player, new Open(UuidArgument.getUuid(context, "token")));
                    return 1;
                })));
    }

    static void register(PayloadRegistrar protocol) {
        protocol.playToClient(Open.TYPE, Open.CODEC, (packet, context) -> LobbyBookClient.open(packet.token));
        protocol.playToServer(Save.TYPE, Save.CODEC, (packet, context) -> {
            if (!(context.player() instanceof ServerPlayer player) || !player.hasPermissions(2)) return;
            var dispatcher = player.server.getCommands().getDispatcher();
            if (dispatcher.findNode(List.of("cs2lobby", "preset", "book_response")) == null) return;
            try {
                dispatcher.execute("cs2lobby preset book_response " + packet.token + " "
                        + quote(packet.name), player.createCommandSourceStack());
            } catch (CommandSyntaxException e) {
                Cs2FairPlay.LOGGER.debug("Invalid lobby book response", e);
            }
        });
    }

    private static String quote(String name) {
        return "\"" + name.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    record Open(UUID token) implements CustomPacketPayload {
        static final Type<Open> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Cs2FairPlay.MOD_ID, "lobby_book_open"));
        static final StreamCodec<ByteBuf, Open> CODEC = UUIDUtil.STREAM_CODEC.map(Open::new, Open::token);
        @Override public Type<Open> type() { return TYPE; }
    }

    record Save(UUID token, String name) implements CustomPacketPayload {
        static final Type<Save> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Cs2FairPlay.MOD_ID, "lobby_book_save"));
        static final StreamCodec<ByteBuf, Save> CODEC = StreamCodec.composite(UUIDUtil.STREAM_CODEC, Save::token,
                ByteBufCodecs.stringUtf8(128), Save::name, Save::new);
        @Override public Type<Save> type() { return TYPE; }
    }
}
