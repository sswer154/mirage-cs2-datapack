package com.sandrone.cs2fairplay;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Queue;
import net.minecraft.network.Connection;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.ModList;

/**
 * Optional, ordered FIFO flush bridge for NotEnoughBandwidth (nebw 0.3.18).
 * Bypasses NEB's 20ms flush gate on active competitive connections without reordering packets
 * or disabling Zstd compression. Safely degrades to a no-op when NEB is absent or incompatible.
 */
public final class NebFlushBridge {
    private static final String TARGET_CLASS =
            "cn.ussshenzhou.notenoughbandwidth.network.aggressive.AggressiveBuffer";

    private static volatile boolean initialized;
    private static volatile boolean disabled;
    private static volatile Method getMethod;
    private static volatile Method flushMethod;
    private static volatile Field bufferField;
    private static volatile Field lastTickTimeField;

    private NebFlushBridge() {}

    public static boolean flush(ServerPlayer player) {
        return player != null && player.connection != null && flush(player.connection.getConnection());
    }

    public static boolean flush(Connection connection) {
        if (disabled || connection == null || !connection.isConnected()) return false;
        var channel = connection.channel();
        if (channel == null || !channel.isActive()) return false;
        if (!initialized) init();
        if (disabled) return false;
        try {
            Object buffer = getMethod.invoke(null, connection);
            return flushBuffer(buffer, bufferField, lastTickTimeField, flushMethod, System.currentTimeMillis());
        } catch (Throwable error) {
            disable("flush failed: " + error);
            return false;
        }
    }

    static boolean flushBuffer(Object buffer, Field queueField, Field lastTickField, Method invokeFlush, long now)
            throws ReflectiveOperationException {
        if (buffer == null) return false;
        if (queueField != null && queueField.get(buffer) instanceof Queue<?> queue && queue.isEmpty()) {
            return false;
        }
        if (lastTickField != null) {
            lastTickField.setLong(buffer, now);
        }
        invokeFlush.invoke(buffer);
        return true;
    }

    private static synchronized void init() {
        if (initialized) return;
        initialized = true;
        if (!ModList.get().isLoaded("nebw")) {
            disabled = true;
            return;
        }
        try {
            Class<?> cls = Class.forName(TARGET_CLASS, false, NebFlushBridge.class.getClassLoader());
            Method get = cls.getMethod("get", Connection.class);
            Method flush = cls.getDeclaredMethod("flush");
            flush.setAccessible(true);
            Field queue = cls.getDeclaredField("buffer");
            queue.setAccessible(true);
            Field lastTick = cls.getDeclaredField("lastTickTime");
            lastTick.setAccessible(true);
            getMethod = get;
            flushMethod = flush;
            bufferField = queue;
            lastTickTimeField = lastTick;
            Cs2FairPlay.LOGGER.info("[cs2fairplay] NotEnoughBandwidth ordered flush bridge enabled.");
        } catch (Throwable error) {
            disable("incompatible NEB layout: " + error);
        }
    }

    private static void disable(String reason) {
        if (!disabled) {
            disabled = true;
            Cs2FairPlay.LOGGER.warn("[cs2fairplay] NotEnoughBandwidth ordered flush bridge disabled ({}).", reason);
        }
    }
}
