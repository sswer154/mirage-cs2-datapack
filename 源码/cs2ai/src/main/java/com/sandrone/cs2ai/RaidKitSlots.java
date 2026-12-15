package com.sandrone.cs2ai;

import java.lang.reflect.Method;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;

/** Optional InventoryFree API. Only method handles are cached, never per-player slot counts. */
final class RaidKitSlots {
    private record Access(Method read, Method write, Method available) {}
    private static final Access API = discover();

    private RaidKitSlots() {}

    private static Method method(Class<?> api, String name, boolean setter) throws NoSuchMethodException {
        for (var player : new Class<?>[]{ServerPlayer.class, Player.class}) {
            try {
                return setter ? api.getMethod(name, player, int.class) : api.getMethod(name, player);
            } catch (NoSuchMethodException ignored) {}
        }
        throw new NoSuchMethodException(name);
    }

    private static Access discover() {
        try {
            var api = Class.forName("kirderf1.inventoryfree.PlayerData", false, RaidKitSlots.class.getClassLoader());
            return new Access(method(api, "getUnlockedSlots", false), method(api, "setUnlockedSlots", true),
                    method(api, "getAvailableSlots", false));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError absent) {
            return null;
        }
    }

    private static boolean supported(ServerPlayer player) {
        return API != null && player != null && !player.isFakePlayer();
    }

    static int unlocked(ServerPlayer player) {
        if (!supported(player)) return -1;
        try {
            return (int) API.read.invoke(null, player);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            throw new IllegalStateException("无法记录原始背包格数", failure);
        }
    }

    static int available(ServerPlayer player) {
        if (!supported(player)) return Inventory.INVENTORY_SIZE;
        try {
            return Math.clamp((int) API.available.invoke(null, player), 0, Inventory.INVENTORY_SIZE);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            throw new IllegalStateException("无法核实可用格数，拒绝写入", failure);
        }
    }

    static void set(ServerPlayer player, int count) {
        if (!supported(player) || count < 0) return;
        try {
            API.write.invoke(null, player, count);
            if (unlocked(player) != count) throw new IllegalStateException("背包格数未生效");
        } catch (ReflectiveOperationException | LinkageError failure) {
            throw new IllegalStateException("无法设置背包格数", failure);
        }
    }
}
