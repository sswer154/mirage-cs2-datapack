package com.sandrone.cs2fairplay;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

public final class TaCZClientBoltState {
    public static final Method HOLDER;
    public static final Method SERVER_BOLTING;
    public static final Field BOLTING;
    public static final Field STATE_LOCK;

    static {
        try {
            var client = Class.forName("com.tacz.guns.api.client.gameplay.IClientPlayerGunOperator");
            var server = Class.forName("com.tacz.guns.api.entity.IGunOperator");
            HOLDER = client.getMethod("getDataHolder");
            SERVER_BOLTING = server.getMethod("getSynIsBolting");
            BOLTING = HOLDER.getReturnType().getField("isBolting");
            STATE_LOCK = HOLDER.getReturnType().getField("clientStateLock");
        } catch (ReflectiveOperationException error) {
            throw new ExceptionInInitializerError(error);
        }
    }

    private TaCZClientBoltState() {}
}
