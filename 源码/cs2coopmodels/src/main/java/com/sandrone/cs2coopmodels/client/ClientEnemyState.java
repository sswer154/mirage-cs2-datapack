package com.sandrone.cs2coopmodels.client;

import com.sandrone.cs2coopmodels.CoopSyncWire.EntityStatePayload;
import com.sandrone.cs2coopmodels.CoopVariant;
import java.util.Collection;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntConsumer;

/**
 * Pure-Java client cache of synced Co-op enemy states (zero net.minecraft.client imports
 * so common mixins such as LivingEntityDimensionsMixin can safely read it without triggering
 * client classloading on dedicated servers).
 */
public final class ClientEnemyState {
    private static final Map<Integer, Entry> STATES = new ConcurrentHashMap<>();
    private static volatile IntConsumer onStateUpdated = entityId -> {};

    public record Entry(
            int entityId,
            String variantId,
            byte animFlags,
            float scale,
            boolean hideVanillaArmor,
            boolean useCustomHitbox,
            float bodyWidth,
            float bodyHeight,
            float headMinX,
            float headMinY,
            float headMinZ,
            float headMaxX,
            float headMaxY,
            float headMaxZ,
            boolean rotateHeadWithBody) {

        public boolean isCasting() {
            return (animFlags & CoopVariant.FLAG_CASTING) != 0;
        }

        public boolean isCharging() {
            return (animFlags & CoopVariant.FLAG_CHARGING) != 0;
        }

        public boolean isBossPhase2() {
            return (animFlags & CoopVariant.FLAG_BOSS_PHASE2) != 0;
        }

        public boolean isFrozen() {
            return (animFlags & CoopVariant.FLAG_FROZEN) != 0;
        }

        public boolean isInvisibleFlag() {
            return (animFlags & CoopVariant.FLAG_INVISIBLE) != 0;
        }

        public boolean isDummy() {
            return (animFlags & CoopVariant.FLAG_DUMMY) != 0;
        }
    }

    private ClientEnemyState() {}

    public static void setUpdateListener(IntConsumer listener) {
        onStateUpdated = listener != null ? listener : id -> {};
    }

    public static void put(EntityStatePayload payload) {
        Entry entry = new Entry(
                payload.entityId(),
                payload.variantId(),
                payload.animFlags(),
                payload.scale(),
                payload.hideVanillaArmor(),
                payload.useCustomHitbox(),
                payload.bodyWidth(),
                payload.bodyHeight(),
                payload.headMinX(),
                payload.headMinY(),
                payload.headMinZ(),
                payload.headMaxX(),
                payload.headMaxY(),
                payload.headMaxZ(),
                payload.rotateHeadWithBody());
        STATES.put(payload.entityId(), entry);
        onStateUpdated.accept(payload.entityId());
    }

    public static void remove(int entityId) {
        if (STATES.remove(entityId) != null) {
            onStateUpdated.accept(entityId);
        }
    }

    public static Entry get(int entityId) {
        return STATES.get(entityId);
    }

    public static Collection<Entry> all() {
        return STATES.values();
    }

    public static int size() {
        return STATES.size();
    }

    public static void clear() {
        STATES.clear();
    }
}
