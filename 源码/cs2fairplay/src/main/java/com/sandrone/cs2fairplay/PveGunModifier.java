package com.sandrone.cs2fairplay;

import java.util.IdentityHashMap;
import java.util.Map;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/** Public linear gun modifier hook for external PvE modes (e.g. cs2pve Hunt). */
public record PveGunModifier(int damageBonusPct, int pierceBonusPct, int rateBonusPct,
                             int reloadBonusPct, boolean noAmmoConsume, int reloadMoveBonusPct) {
    public static final PveGunModifier NONE = new PveGunModifier(0, 0, 0, 0, false, 0);

    private static final Map<ServerPlayer, PveGunModifier> EXTERNAL = new IdentityHashMap<>();

    public PveGunModifier(int damageBonusPct, int pierceBonusPct, int rateBonusPct,
                          int reloadBonusPct, boolean noAmmoConsume) {
        this(damageBonusPct, pierceBonusPct, rateBonusPct, reloadBonusPct, noAmmoConsume, 0);
    }

    public PveGunModifier {
        damageBonusPct = Math.clamp(damageBonusPct, 0, 300);
        pierceBonusPct = Math.clamp(pierceBonusPct, 0, 100);
        rateBonusPct = Math.clamp(rateBonusPct, 0, 100);
        reloadBonusPct = Math.clamp(reloadBonusPct, 0, 150);
        reloadMoveBonusPct = Math.clamp(reloadMoveBonusPct, 0, 100);
    }

    public boolean isEmpty() {
        return damageBonusPct == 0 && pierceBonusPct == 0 && rateBonusPct == 0
                && reloadBonusPct == 0 && !noAmmoConsume && reloadMoveBonusPct == 0;
    }

    public static void syncExternal(ServerPlayer player, PveGunModifier modifier) {
        if (player == null) return;
        if (modifier == null || modifier.isEmpty()) {
            clearExternal(player);
            return;
        }
        EXTERNAL.put(player, modifier);
        ChallengeGuns.syncExternal(player, modifier);
    }

    public static void clearExternal(ServerPlayer player) {
        if (player == null) return;
        boolean removed = EXTERNAL.remove(player) != null;
        if (removed) {
            ChallengeGuns.clearExternal(player);
        }
    }

    static boolean hasExternal(ServerPlayer player) {
        return player != null && EXTERNAL.containsKey(player);
    }

    static PveGunModifier external(ServerPlayer player) {
        return player == null ? NONE : EXTERNAL.getOrDefault(player, NONE);
    }

    static void forget(ServerPlayer player) {
        if (player != null) EXTERNAL.remove(player);
    }

    static void clearServer(MinecraftServer server) {
        if (server == null) {
            EXTERNAL.clear();
            return;
        }
        EXTERNAL.keySet().removeIf(player -> player.getServer() == server);
    }
}
