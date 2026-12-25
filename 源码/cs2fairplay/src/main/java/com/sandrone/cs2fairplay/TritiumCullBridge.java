package com.sandrone.cs2fairplay;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import net.neoforged.fml.ModList;

/**
 * Optional client-side reflection bridge to invalidate Tritium's entity cull cache when caster
 * highlight state changes, avoiding stale hidden entries for entities behind walls (#1233).
 */
final class TritiumCullBridge {
    private static final String CLIENT_CLASS = "org.craftamethyst.tritium.client.TritiumClient";
    private static final String CACHE_CLASS = "org.craftamethyst.tritium.cull.CullCache";

    private static volatile boolean initialized;
    private static volatile boolean disabled;
    private static volatile Field instanceField;
    private static volatile Method getCullCacheMethod;
    private static volatile Method clearMethod;

    private TritiumCullBridge() {}

    static void clearCache() {
        if (disabled) return;
        if (!initialized) init();
        if (disabled) return;
        try {
            Object client = instanceField.get(null);
            if (client == null) return;
            Object cache = getCullCacheMethod.invoke(client);
            if (cache != null) clearMethod.invoke(cache);
        } catch (Throwable error) {
            disable("clearCache failed: " + error);
        }
    }

    private static synchronized void init() {
        if (initialized) return;
        initialized = true;
        if (!ModList.get().isLoaded("tritium")) {
            disabled = true;
            return;
        }
        try {
            ClassLoader loader = TritiumCullBridge.class.getClassLoader();
            Class<?> clientCls = Class.forName(CLIENT_CLASS, false, loader);
            Class<?> cacheCls = Class.forName(CACHE_CLASS, false, loader);
            Field instance = clientCls.getField("instance");
            Method getCache = clientCls.getMethod("getCullCache");
            Method clear = cacheCls.getMethod("clear");
            instanceField = instance;
            getCullCacheMethod = getCache;
            clearMethod = clear;
            Cs2FairPlay.LOGGER.info("[cs2fairplay] Tritium entity cull cache bridge enabled.");
        } catch (Throwable error) {
            disable("incompatible Tritium layout: " + error);
        }
    }

    private static void disable(String reason) {
        if (!disabled) {
            disabled = true;
            Cs2FairPlay.LOGGER.warn("[cs2fairplay] Tritium entity cull cache bridge disabled ({}).", reason);
        }
    }
}
