package com.sandrone.cs2fairplay;

import java.util.IdentityHashMap;
import java.util.Map;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Marker;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.phys.AABB;

final class BombSpectator {
    private static final String BOMB_MARKER = "cs2_bomb";
    private static final String BOMB_HITBOX = "cs2_c4_hit";
    private static final Map<ServerPlayer, Anchor> VIEWERS = new IdentityHashMap<>();

    private BombSpectator() {}

    static boolean eligible(ServerPlayer viewer) {
        if (!viewer.isSpectator() || viewer.getTeam() == null || !"cs2_t".equals(viewer.getTeam().getName())
                || !MatchFairPlay.participant(viewer)) return false;
        var server = viewer.getServer();
        return MatchFairPlay.score(server, viewer, "cs2_alive") == 0
                && MatchFairPlay.state(server, "#state", "cs2_state") == 4
                && MatchFairPlay.state(server, "#bomb", "cs2_bomb_state") == 3
                && MatchFairPlay.state(server, "#bomb_timer", "cs2_bomb_timer") > 0
                && Cs2FairPlay.ready(viewer);
    }

    static boolean follow(ServerPlayer viewer) {
        var anchor = VIEWERS.get(viewer);
        if (anchor == null || !anchor.valid()) anchor = find(viewer.getServer());
        if (anchor == null) return false;
        VIEWERS.put(viewer, anchor);
        if (viewer.getCamera() != anchor.hitbox()) viewer.setCamera(anchor.hitbox());
        return viewer.getCamera() == anchor.hitbox();
    }

    static ArmorStand target(ServerPlayer viewer) {
        var anchor = VIEWERS.get(viewer);
        return anchor != null && anchor.valid() && eligible(viewer) ? anchor.hitbox() : null;
    }

    static boolean watching(ServerPlayer viewer, Entity target) {
        return target instanceof ArmorStand && viewer.getCamera() == target && target(viewer) == target;
    }

    static boolean release(ServerPlayer viewer) {
        var anchor = VIEWERS.remove(viewer);
        if (anchor == null) return false;
        if (viewer.getCamera() == anchor.hitbox()) viewer.setCamera(null);
        return true;
    }

    static void discard(ServerPlayer viewer) {
        VIEWERS.remove(viewer);
    }

    static void prune(PlayerList players) {
        VIEWERS.keySet().removeIf(viewer -> players.getPlayer(viewer.getUUID()) != viewer);
    }

    static void stop() {
        VIEWERS.clear();
    }

    private static Anchor find(MinecraftServer server) {
        Anchor result = null;
        for (var level : server.getAllLevels()) {
            for (var marker : level.getEntities(EntityType.MARKER, e -> e.getTags().contains(BOMB_MARKER))) {
                var nearby = new AABB(marker.position(), marker.position()).inflate(0.5);
                for (var hitbox : level.getEntitiesOfClass(ArmorStand.class, nearby, e -> e.getTags().contains(BOMB_HITBOX))) {
                    var anchor = new Anchor(marker, hitbox);
                    if (!anchor.valid()) continue;
                    // The match has one active C4. Avoid picking an unrelated map if the world contains duplicates.
                    if (result != null) return null;
                    result = anchor;
                }
            }
        }
        return result;
    }

    private record Anchor(Marker marker, ArmorStand hitbox) {
        boolean valid() {
            return marker.isAlive() && hitbox.isAlive() && marker.level() == hitbox.level()
                    && marker.getTags().contains(BOMB_MARKER) && hitbox.getTags().contains(BOMB_HITBOX)
                    && marker.distanceToSqr(hitbox) <= 0.25;
        }
    }
}
