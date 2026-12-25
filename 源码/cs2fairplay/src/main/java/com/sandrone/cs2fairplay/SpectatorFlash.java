package com.sandrone.cs2fairplay;

import com.sandrone.cs2grenade.GrenadeManager;
import io.netty.buffer.ByteBuf;
import java.util.IdentityHashMap;
import java.util.Map;
import net.minecraft.Util;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

final class SpectatorFlash {
    private static final Map<ServerPlayer, Observed> SENT = new IdentityHashMap<>();
    private static final Snapshot CLEAR = new Snapshot(-1, 0, 0, 0, 0);

    private SpectatorFlash() {}

    static void register(PayloadRegistrar protocol) {
        protocol.playToClient(Snapshot.TYPE, Snapshot.CODEC, (payload, context) -> SpectatorFlashClient.accept(payload));
    }

    static void update(ServerPlayer viewer, ServerPlayer target) {
        if (!ModList.get().isLoaded("cs2grenade") || !Cs2FairPlay.hasChannel(viewer, Snapshot.TYPE.id())) return;
        var mask = GrenadeIntegration.current(target);
        if (mask == null) {
            clear(viewer);
            return;
        }
        var next = new Observed(target.getId(), mask);
        if (next.equals(SENT.put(viewer, next))) return;
        int elapsed = mask.fadeStarted() < 0 ? -1
                : (int) Math.clamp(Util.getMillis() - mask.fadeStarted(), 0, mask.fadeMillis());
        PacketDistributor.sendToPlayer(viewer,
                new Snapshot(next.target(), mask.color(), mask.alpha(), mask.fadeMillis(), elapsed));
    }

    static void clear(ServerPlayer viewer) {
        if (SENT.remove(viewer) != null && viewer.connection != null
                && NetworkRegistry.hasChannel(viewer.connection, Snapshot.TYPE.id())) {
            PacketDistributor.sendToPlayer(viewer, CLEAR);
        }
    }

    static void logout(ServerPlayer viewer) {
        SENT.remove(viewer);
    }

    static void prune(net.minecraft.server.players.PlayerList players) {
        SENT.keySet().removeIf(p -> players.getPlayer(p.getUUID()) != p);
    }

    static void stop() {
        SENT.clear();
    }

    private record Flash(int color, int alpha, int holdEnd, int fadeMillis, long fadeStarted) {}
    private record Observed(int target, Flash flash) {}

    private static final class GrenadeIntegration {
        private static Flash current(ServerPlayer target) {
            var flash = GrenadeManager.currentFlash(target);
            return flash == null ? null : new Flash(flash.color(), flash.alpha(), flash.holdEnd(),
                    flash.fadeTicks() * 50, flash.fadeStarted());
        }
    }

    record Snapshot(int target, int color, int alpha, int fadeMillis, int fadeElapsedMillis)
            implements CustomPacketPayload {
        static final Type<Snapshot> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Cs2FairPlay.MOD_ID, "observed_flash_v2"));
        static final StreamCodec<ByteBuf, Snapshot> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Snapshot::target, ByteBufCodecs.INT, Snapshot::color,
                ByteBufCodecs.VAR_INT, Snapshot::alpha, ByteBufCodecs.VAR_INT, Snapshot::fadeMillis,
                ByteBufCodecs.VAR_INT, Snapshot::fadeElapsedMillis, Snapshot::new);

        @Override
        public Type<Snapshot> type() {
            return TYPE;
        }
    }
}
