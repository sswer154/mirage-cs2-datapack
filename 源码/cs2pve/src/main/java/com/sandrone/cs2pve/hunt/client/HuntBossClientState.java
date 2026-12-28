package com.sandrone.cs2pve.hunt.client;

import com.sandrone.cs2pve.hunt.HuntBossPose;
import com.sandrone.cs2pve.hunt.HuntBossWire.PosePayload;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.world.entity.Entity;

/** Safe for the common dimensions mixin: no dependency on client-only classes. */
public final class HuntBossClientState {
    private static final Map<Integer, PosePayload> ACTORS = new ConcurrentHashMap<>();

    public static HuntBossPose get(Entity entity) {
        return get(entity.getId(), entity.getUUID());
    }

    public static HuntBossPose get(int id, UUID uuid) {
        PosePayload update = ACTORS.get(id);
        return update != null && update.uuid().equals(uuid) ? update.pose() : null;
    }

    public static void put(PosePayload update) {
        ACTORS.put(update.entityId(), update);
    }

    public static void remove(int id, UUID uuid) {
        PosePayload old = ACTORS.get(id);
        if (old != null && old.uuid().equals(uuid)) ACTORS.remove(id, old);
    }

    public static void clear() { ACTORS.clear(); }

    private HuntBossClientState() {}
}
