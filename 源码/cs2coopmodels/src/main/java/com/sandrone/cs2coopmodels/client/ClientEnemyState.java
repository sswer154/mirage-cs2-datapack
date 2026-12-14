package com.sandrone.cs2coopmodels.client;

import com.sandrone.cs2coopmodels.CoopSyncWire.EntityStatePayload;
import com.sandrone.cs2coopmodels.CoopVariant;
import java.util.Collection;
import java.util.UUID;
import com.sandrone.cs2coopmodels.CoopProfile;
import net.minecraft.world.entity.LivingEntity;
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

    private static int tick;

    public record Entry(int entityId, UUID uuid, CoopProfile profile, int animFlags, int skillStart) {
        public String variantId() {
            return profile.id();
        }

        public int phase() {
            return CoopVariant.BOSS.equals(variantId()) ? CoopVariant.phase(animFlags) : 0;
        }

        public int resistance() {
            return CoopVariant.resistance(animFlags);
        }

        public boolean isShielded() {
            return CoopVariant.BOSS.equals(variantId()) && (animFlags & CoopVariant.FLAG_SHIELD) != 0;
        }

        public boolean isPulsing() {
            return (animFlags & CoopVariant.FLAG_PULSE) != 0;
        }

        public float skillAge(float partialTick) {
            return tick - skillStart + partialTick;
        }

        public boolean isCasting() {
            return (animFlags & CoopVariant.FLAG_CASTING) != 0;
        }

        public boolean isCharging() {
            return (animFlags & CoopVariant.FLAG_CHARGING) != 0;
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

    public static void tick() {
        tick++;
    }

    public static void put(EntityStatePayload payload) {
        Entry old = STATES.get(payload.entityId());
        boolean same = old != null && old.uuid().equals(payload.uuid()) && old.profile().equals(payload.profile());
        int active = CoopVariant.FLAG_CASTING | CoopVariant.FLAG_PULSE | CoopVariant.FLAG_SHIELD;
        boolean unchangedSkill = same && ((old.animFlags() ^ payload.animFlags()) & active) == 0;
        STATES.put(payload.entityId(), new Entry(payload.entityId(), payload.uuid(), payload.profile(),
                payload.animFlags(), unchangedSkill ? old.skillStart() : tick));
        if (!same) onStateUpdated.accept(payload.entityId());
    }

    public static void remove(int entityId, UUID uuid) {
        Entry old = STATES.get(entityId);
        if (old != null && old.uuid().equals(uuid) && STATES.remove(entityId, old)) {
            onStateUpdated.accept(entityId);
        }
    }

    public static Entry get(LivingEntity entity) {
        Entry state = STATES.get(entity.getId());
        return state != null && state.uuid().equals(entity.getUUID()) ? state : null;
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
