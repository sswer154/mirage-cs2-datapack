package com.sandrone.cs2ai;

import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

/** The server grants the goggles and chooses the observer's actual camera. A client
 * may only announce the on/off state of its own granted pair. */
@EventBusSubscriber(modid = "cs2ai")
public final class RaidVisionRelay {
    private static final Map<ServerPlayer, Boolean> GRANTS = new WeakHashMap<>();
    private static final Map<ServerPlayer, RaidVisionWire.View> SENT = new WeakHashMap<>();

    private RaidVisionRelay() {}

    static void permit(ServerPlayer player, boolean allowed) {
        if (allowed) GRANTS.putIfAbsent(player, false);
        else GRANTS.remove(player);
    }

    private static boolean wearing(ServerPlayer player) {
        var tags = player.getTags();
        return player.isAlive() && !player.isSpectator() && !player.hasDisconnected()
                && player.getCamera() == player && player.level().dimension() == Level.OVERWORLD
                && !tags.contains("cs2_raid_down")
                && (tags.contains("cs2_icebreaker") || tags.contains(TerminalCampaign.PLAYING));
    }

    static void toggle(ServerPlayer player, boolean on) {
        if (GRANTS.containsKey(player)) GRANTS.put(player, on && wearing(player));
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void update(ServerTickEvent.Post event) {
        if (GRANTS.isEmpty() && SENT.isEmpty()) return;
        var server = event.getServer();
        for (var viewer : server.getPlayerList().getPlayers()) {
            RaidVisionWire.View next = null;
            if (viewer.isSpectator() && viewer.getCamera() instanceof ServerPlayer target && viewer != target
                    && target.level() == viewer.level() && Boolean.TRUE.equals(GRANTS.get(target)) && wearing(target)) {
                next = new RaidVisionWire.View(target.getId(), target.getUUID());
            }
            var last = SENT.get(viewer);
            if (next == null && last == null || next != null && next.equals(last) && server.getTickCount() % 40 != 0)
                continue;
            if (next == null) SENT.remove(viewer);
            if (viewer.connection == null || !viewer.connection.isAcceptingMessages()
                    || !NetworkRegistry.hasChannel(viewer.connection, RaidVisionWire.View.TYPE.id())) continue;
            if (next != null) SENT.put(viewer, next);
            PacketDistributor.sendToPlayer(viewer, next == null ? RaidVisionWire.View.OFF : next);
        }
    }

    @SubscribeEvent
    public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            GRANTS.remove(player);
            SENT.remove(player);
        }
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        GRANTS.clear();
        SENT.clear();
    }
}
