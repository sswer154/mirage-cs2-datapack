package com.sandrone.cs2pve.hunt;

import java.lang.reflect.Method;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.ModList;

/** Optional runtime bridge into cs2fairplay public PvE hooks (no hard load crash if absent). */
public final class HuntFairPlayBridge {
    private static final boolean PRESENT = ModList.get().isLoaded("cs2fairplay");

    private HuntFairPlayBridge() {}

    public static boolean available() {
        return PRESENT;
    }

    public static void syncGunModifier(ServerPlayer player, HuntPlayerState state) {
        if (!PRESENT || player == null || state == null) return;
        try {
            Class<?> modCls = Class.forName("com.sandrone.cs2fairplay.PveGunModifier");
            Object mod;
            try {
                mod = modCls.getConstructor(int.class, int.class, int.class, int.class, boolean.class, int.class)
                        .newInstance(
                                state.effectiveDamageBonusPct(),
                                0,
                                state.effectiveRateBonusPct(),
                                state.effectiveReloadBonusPct(),
                                state.effectiveNoAmmoConsume(),
                                state.effectiveReloadMoveBonusPct());
            } catch (NoSuchMethodException legacy) {
                mod = modCls.getConstructor(int.class, int.class, int.class, int.class, boolean.class)
                        .newInstance(
                                state.effectiveDamageBonusPct(),
                                0,
                                state.effectiveRateBonusPct(),
                                state.effectiveReloadBonusPct(),
                                state.effectiveNoAmmoConsume());
            }
            Method sync = modCls.getMethod("syncExternal", ServerPlayer.class, modCls);
            sync.invoke(null, player, mod);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            com.sandrone.cs2coopmodels.Cs2CoopModels.LOGGER.warn("[cs2hunt] Failed to sync PveGunModifier", e);
        }
    }

    public static void clearGunModifier(ServerPlayer player) {
        if (!PRESENT || player == null) return;
        try {
            Class<?> modCls = Class.forName("com.sandrone.cs2fairplay.PveGunModifier");
            modCls.getMethod("clearExternal", ServerPlayer.class).invoke(null, player);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            com.sandrone.cs2coopmodels.Cs2CoopModels.LOGGER.warn("[cs2hunt] Failed to clear PveGunModifier", e);
        }
    }

    public static boolean preflightInventory(ServerPlayer player) {
        if (!PRESENT || player == null) return true;
        try {
            Class<?> invCls = Class.forName("com.sandrone.cs2fairplay.MatchInventory");
            return Boolean.TRUE.equals(invCls.getMethod("preflightExternal", ServerPlayer.class).invoke(null, player));
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            com.sandrone.cs2coopmodels.Cs2CoopModels.LOGGER.warn("[cs2hunt] MatchInventory.preflightExternal failed", e);
            return false;
        }
    }

    public static boolean saveInventory(ServerPlayer player) {
        if (!PRESENT || player == null) return true;
        try {
            Class<?> invCls = Class.forName("com.sandrone.cs2fairplay.MatchInventory");
            return Boolean.TRUE.equals(invCls.getMethod("saveExternal", ServerPlayer.class).invoke(null, player));
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            com.sandrone.cs2coopmodels.Cs2CoopModels.LOGGER.warn("[cs2hunt] MatchInventory.saveExternal failed", e);
            return false;
        }
    }

    public static boolean restoreInventory(ServerPlayer player) {
        if (!PRESENT || player == null) return true;
        try {
            Class<?> invCls = Class.forName("com.sandrone.cs2fairplay.MatchInventory");
            return Boolean.TRUE.equals(invCls.getMethod("restoreExternal", ServerPlayer.class).invoke(null, player));
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            com.sandrone.cs2coopmodels.Cs2CoopModels.LOGGER.warn("[cs2hunt] MatchInventory.restoreExternal failed", e);
            return false;
        }
    }

    public static void clearBlood(MinecraftServer server) {
        if (!PRESENT || server == null) return;
        try {
            Class<?> decalCls = Class.forName("com.sandrone.cs2fairplay.RoundBloodDecals");
            decalCls.getMethod("clearHunt", MinecraftServer.class).invoke(null, server);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            com.sandrone.cs2coopmodels.Cs2CoopModels.LOGGER.warn("[cs2hunt] RoundBloodDecals.clearHunt failed", e);
        }
    }
}
