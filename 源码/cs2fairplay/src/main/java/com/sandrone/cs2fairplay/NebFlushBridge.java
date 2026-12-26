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
            return flushBuffer(buffer, bufferField, flushMethod);
        } catch (Throwable error) {
            disable("flush failed: " + error);
            return false;
        }
    }

    static boolean flushBuffer(Object buffer, Field queueField, Method invokeFlush)
            throws ReflectiveOperationException {
        if (buffer == null) return false;
        synchronized (buffer) {
            if (!(queueField.get(buffer) instanceof Queue<?> queue) || queue.isEmpty()) return false;
            // Only drain existing packets. Advancing lastTickTime here can defer the next native flush.
            invokeFlush.invoke(buffer);
            return true;
        }
    }

    private static synchronized void init() {
        if (initialized) return;
        try {
            var mod = ModList.get().getModContainerById("nebw");
            if (mod.isEmpty()) {
                disabled = true;
                return;
            }
            if (!"0.3.18".equals(mod.get().getModInfo().getVersion().toString())) {
                disable("untested NEB version");
                return;
            }
            Class<?> cls = Class.forName(TARGET_CLASS, false, NebFlushBridge.class.getClassLoader());
            Method get = cls.getMethod("get", Connection.class);
            Method flush = cls.getDeclaredMethod("flush");
            flush.setAccessible(true);
            Field queue = cls.getDeclaredField("buffer");
            queue.setAccessible(true);
            if (!Queue.class.isAssignableFrom(queue.getType()) || get.getReturnType() != cls
                    || flush.getReturnType() != void.class) throw new NoSuchMethodException("NEB buffer");
            getMethod = get;
            flushMethod = flush;
            bufferField = queue;
            Cs2FairPlay.LOGGER.info("[cs2fairplay] NotEnoughBandwidth ordered flush bridge enabled.");
        } catch (Throwable error) {
            disable("incompatible NEB layout: " + error);
        } finally {
            initialized = true;
        }
    }

    private static void disable(String reason) {
        if (!disabled) {
            disabled = true;
            Cs2FairPlay.LOGGER.warn("[cs2fairplay] NotEnoughBandwidth ordered flush bridge disabled ({}).", reason);
        }
    }
}
