package com.sandrone.cs2fairplay;

import com.sandrone.cs2grenade.C4Defuse;
import com.sandrone.cs2grenade.C4Plant;
import com.sandrone.cs2grenade.SurgeryKit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

public final class SilentWalkServer {
    private static final Set<ServerPlayer> HELD = Collections.newSetFromMap(new IdentityHashMap<>());
    private static final Map<ServerPlayer, SilentWalkWire.View> SENT = new IdentityHashMap<>();

    private SilentWalkServer() {}

    static boolean supported(ServerPlayer player) {
        return player.connection != null && player.connection.getConnection().channel() != null
                && Cs2FairPlay.hasChannel(player, SilentWalkWire.View.TYPE.id())
                && Cs2FairPlay.hasChannel(player, SilentWalkWire.Request.TYPE.id());
    }

    static boolean inScope(ServerPlayer player) {
        if (!player.isAlive() || player.isRemoved() || player.isSpectator() || player.isCreative()) return false;
        if (ModeOwnership.raid(player)) return MatchFairPlay.raidInput(player);
        if (ModeOwnership.rainport(player) || ModeOwnership.hunt(player)
                || ChallengeMode.spectatorSeat(player).member()) return false;
        if (Deathmatch.inProgress(player.server)) return Deathmatch.canFight(player);
        // Includes bomb practice, unlike the competitive input lock.
        return MatchFairPlay.active(player.server) && MatchFairPlay.participant(player)
                && MatchFairPlay.score(player.server, player, "cs2_alive") == 1;
    }

    private static boolean channeling(ServerPlayer player) {
        return ModList.get().isLoaded("cs2server") && (C4Plant.isChanneling(player)
                || C4Defuse.isChanneling(player) || SurgeryKit.isChanneling(player.getUUID()));
    }

    static boolean allowed(ServerPlayer player) {
        return inScope(player) && SilentWalk.canHold(player,
                ProneServer.blocksJump(player) || ProneServer.blocksMovement(player))
                && !MatchFairPlay.isFrozenInPreparation(player) && !channeling(player);
    }

    static void request(ServerPlayer player, boolean held) {
        // Only intent crosses the wire. Never trust a client-supplied speed, owner or match state.
        if (held && supported(player) && allowed(player)) HELD.add(player);
        else HELD.remove(player);
        SilentWalk.apply(player, HELD.contains(player) && SilentWalk.standing(player.getPose(), player.isShiftKeyDown()));
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void tick(ServerTickEvent.Post event) {
        var players = event.getServer().getPlayerList().getPlayers();
        var audience = new IdentityHashMap<ServerPlayer, List<Integer>>();
        for (var player : players) {
            if (supported(player)) audience.put(player, new ArrayList<>());
            else if (SENT.containsKey(player) || HELD.contains(player)) clear(player);
        }
        // Apply conflicts before the AI samples this tick. Only send tracked entities, including spectators' targets.
        for (var player : players) {
            if (!HELD.contains(player)) continue;
            if (!allowed(player)) HELD.remove(player);
            boolean walking = HELD.contains(player) && SilentWalk.standing(player.getPose(), player.isShiftKeyDown());
            SilentWalk.apply(player, walking);
            // Entity metadata can reach a watcher a tick before our next snapshot. Keep the held
            // key across crouch so both the sneak sound and the return to silence follow Shift.
            if (!walking && !(HELD.contains(player) && player.isShiftKeyDown())) continue;
            audience.get(player).add(player.getId());
            for (var watcher : player.serverLevel().getChunkSource().chunkMap.getPlayersWatching(player)) {
                var visible = audience.get(watcher);
                if (visible != null && watcher != player && watcher.level() == player.level())
                    visible.add(player.getId());
            }
        }
        audience.forEach((listener, ids) -> {
            var view = new SilentWalkWire.View(listener.level().dimension().location(), listener.getId(),
                    HELD.contains(listener) || allowed(listener), MatchFairPlay.raidInput(listener), ids);
            if (!view.equals(SENT.put(listener, view))) PacketDistributor.sendToPlayer(listener, view);
        });
    }

    private static void clear(ServerPlayer player) {
        HELD.remove(player);
        SENT.remove(player);
        SilentWalk.apply(player, false);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void died(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) clear(player);
    }

    @SubscribeEvent
    public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) clear(player);
    }

    @SubscribeEvent
    public static void clone(PlayerEvent.Clone event) {
        if (event.getOriginal() instanceof ServerPlayer player) clear(player);
    }

    @SubscribeEvent
    public static void dimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) clear(player);
    }

    @SubscribeEvent
    public static void stopping(ServerStoppingEvent event) {
        for (var player : event.getServer().getPlayerList().getPlayers()) clear(player);
        HELD.clear();
        SENT.clear();
    }
}
