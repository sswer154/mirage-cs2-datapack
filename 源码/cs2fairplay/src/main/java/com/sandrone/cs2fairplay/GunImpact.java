package com.sandrone.cs2fairplay;

import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.entity.living.LivingKnockBackEvent;

public final class GunImpact {
    private static final int AIR_INTERVAL = 4;
    private static final Map<ServerPlayer, Long> LAST_AIR_IMPACT = new WeakHashMap<>();

    private GunImpact() {}

    public static float adjust(LivingKnockBackEvent event, float original) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return original;
        if (MatchFairPlay.isFrozenInPreparation(player)) {
            event.setCanceled(true);
            return 0.0F;
        }
        if (!inMatch(player)) return original;
        if (player.onGround()) {
            LAST_AIR_IMPACT.remove(player);
            return strength(original, true);
        }
        if (original <= 0) return original;
        long tick = player.serverLevel().getGameTime();
        Long last = LAST_AIR_IMPACT.get(player);
        if (last != null && tick >= last && tick - last < AIR_INTERVAL) {
            event.setCanceled(true);
            return original;
        }
        LAST_AIR_IMPACT.put(player, tick);
        return strength(original, false);
    }

    static float strength(float original, boolean grounded) {
        return grounded ? original * 0.5F : Math.min(original * 0.25F, 0.12F);
    }

    private static boolean inMatch(ServerPlayer player) {
        var server = player.getServer();
        int phase = MatchFairPlay.state(server, "#state", "cs2_state");
        return phase == 8 ? MatchFairPlay.score(server, player, "cs2_dm") == 1
                : phase >= 1 && phase <= 6 && MatchFairPlay.participant(player);
    }
}
