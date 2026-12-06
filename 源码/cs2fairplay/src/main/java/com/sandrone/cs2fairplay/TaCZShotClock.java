package com.sandrone.cs2fairplay;

import io.netty.buffer.ByteBuf;
import java.util.Map;
import net.minecraft.network.codec.ByteBufCodecs;
import java.util.WeakHashMap;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

final class TaCZShotClock {
    private static final Map<ServerPlayer, Integer> LAST_REQUEST = new WeakHashMap<>();

    private TaCZShotClock() {}

    static void register(PayloadRegistrar protocol) {
        protocol.playToServer(Request.TYPE, Request.CODEC, (payload, context) -> {
            if (context.player() instanceof ServerPlayer player) sync(player, payload.refreshClock());
        });
    }

    private static void sync(ServerPlayer player, boolean refreshClock) {
        var server = player.getServer();
        if (server == null || server.getPlayerList().getPlayer(player.getUUID()) != player
                || !player.isAlive() || !ModList.get().isLoaded("tacz")) return;

        int now = server.getTickCount();
        var last = LAST_REQUEST.get(player);
        if (last != null && now - last < 20) return;
        LAST_REQUEST.put(player, now);
        if (refreshClock) {
            var sync = NativeSync.PAYLOAD;
            if (sync != null && Cs2FairPlay.hasChannel(player, sync.type().id())) {
                PacketDistributor.sendToPlayer(player, sync);
            }
        }
        try {
            NativeGunState.resend(player);
        } catch (ReflectiveOperationException | LinkageError error) {
            Cs2FairPlay.LOGGER.debug("TaCZ gun state snapshot unavailable", error);
        }
        Cs2FairPlay.LOGGER.debug("[shoot-recovery] Resent TaCZ recovery state to {}", player.getScoreboardName());
    }

    private static final class NativeSync {
        private static final CustomPacketPayload PAYLOAD = load();

        private static CustomPacketPayload load() {
            try {
                var type = Class.forName("com.tacz.guns.network.message.ServerMessageSyncBaseTimestamp");
                return (CustomPacketPayload) type.getField("INSTANCE").get(null);
            } catch (ReflectiveOperationException | LinkageError error) {
                Cs2FairPlay.LOGGER.debug("TaCZ clock sync payload unavailable", error);
                return null;
            }
        }
    }

    private static final class NativeGunState {
        private static final Object INSTANCE;
        private static final java.lang.reflect.Method DATA_HOLDER;
        private static final java.lang.reflect.Method GATHER_ALL;
        private static final java.lang.reflect.Constructor<?> PACKET;

        static {
            try {
                var sync = Class.forName("com.tacz.guns.entity.sync.core.SyncedEntityData");
                INSTANCE = sync.getMethod("instance").invoke(null);
                DATA_HOLDER = sync.getMethod("getDataHolder", net.minecraft.world.entity.Entity.class);
                GATHER_ALL = DATA_HOLDER.getReturnType().getMethod("gatherAll");
                var update = Class.forName("com.tacz.guns.network.message.ServerMessageUpdateEntityData");
                PACKET = update.getConstructor(int.class, java.util.List.class);
            } catch (ReflectiveOperationException error) {
                throw new ExceptionInInitializerError(error);
            }
        }

        private static void resend(ServerPlayer player) throws ReflectiveOperationException {
            var data = DATA_HOLDER.invoke(INSTANCE, player);
            if (data == null) return;
            var entries = (java.util.List<?>) GATHER_ALL.invoke(data);
            if (entries.isEmpty()) return;
            var packet = (CustomPacketPayload) PACKET.newInstance(player.getId(), entries);
            if (Cs2FairPlay.hasChannel(player, packet.type().id())) PacketDistributor.sendToPlayer(player, packet);
        }
    }

    record Request(boolean refreshClock) implements CustomPacketPayload {
        static final Type<Request> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(Cs2FairPlay.MOD_ID, "tacz_recovery_request"));
        static final StreamCodec<ByteBuf, Request> CODEC = ByteBufCodecs.BOOL.map(Request::new, Request::refreshClock);

        @Override
        public Type<Request> type() {
            return TYPE;
        }
    }
}
