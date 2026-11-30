package com.sandrone.cs2fairplay;

import java.lang.reflect.Method;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.fml.ModList;

public final class ProneTaCZ {
    private ProneTaCZ() {}

    static void serverAimOff(LivingEntity player) {
        if (ModList.get().isLoaded("tacz")) invoke(ServerOperator.AIM, player, false);
    }

    static void serverCrawl(LivingEntity player, boolean value) {
        if (ModList.get().isLoaded("tacz")) invoke(ServerOperator.CRAWL, player, value);
    }

    static void clientAimOff(LivingEntity player) {
        if (ModList.get().isLoaded("tacz")) invoke(ClientOperator.AIM, player, false);
    }

    public static Object rejectedShot() {
        return ShotResult.CANCELED;
    }

    private static Method find(String owner, String method) {
        try {
            return Class.forName(owner).getMethod(method, boolean.class);
        } catch (ReflectiveOperationException | LinkageError error) {
            Cs2FairPlay.LOGGER.warn("TaCZ prone integration: missing {}.{}", owner, method, error);
            return null;
        }
    }

    private static void invoke(Method method, LivingEntity player, boolean value) {
        if (method == null || !method.getDeclaringClass().isInstance(player)) return;
        try {
            method.invoke(player, value);
        } catch (ReflectiveOperationException error) {
            Cs2FairPlay.LOGGER.warn("TaCZ prone integration: could not call {}", method.getName(), error);
        }
    }

    private static final class ServerOperator {
        private static final String CLASS = "com.tacz.guns.api.entity.IGunOperator";
        private static final Method AIM = find(CLASS, "aim");
        private static final Method CRAWL = find(CLASS, "crawl");
    }

    private static final class ClientOperator {
        private static final Method AIM = find("com.tacz.guns.api.client.gameplay.IClientPlayerGunOperator", "aim");
    }

    private static final class ShotResult {
        private static final Object CANCELED = load();

        private static Object load() {
            try {
                return Class.forName("com.tacz.guns.api.entity.ShootResult").getField("FORGE_EVENT_CANCEL").get(null);
            } catch (ReflectiveOperationException | LinkageError error) {
                Cs2FairPlay.LOGGER.warn("TaCZ prone integration: no cancelled shot result", error);
                return null;
            }
        }
    }
}
