package com.sandrone.cs2coopmodels;

import java.util.Collections;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Husk;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.item.Items;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartingEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Server-side tracker for Co-op Challenge enemies and preview dummies.
 * Automatically identifies enemies spawned by cs2fairplay ChallengeMode without compile coupling,
 * applies configured scale/dimensions, and syncs optional visual/hitbox state to supporting clients.
 */
public final class CoopEnemyTracker {
    private static final ResourceLocation SCALE_MODIFIER_ID =
            ResourceLocation.fromNamespaceAndPath(Cs2CoopModels.MOD_ID, "variant_scale");
    private static final ResourceLocation SPORE_HOLD_ID =
            ResourceLocation.fromNamespaceAndPath("cs2", "challenge_spore_hold");

    private static final Map<UUID, Tracked> TRACKED = new ConcurrentHashMap<>();

    private static final class Tracked {
        final LivingEntity entity;
        final String variantId;
        CoopProfile profile;
        int lastFlags;
        final Set<ServerPlayer> watchers = Collections.newSetFromMap(new ConcurrentHashMap<>());

        Tracked(LivingEntity entity, String variantId, CoopProfile profile, int flags) {
            this.entity = entity;
            this.variantId = variantId;
            this.profile = profile;
            this.lastFlags = flags;
        }
    }

    private CoopEnemyTracker() {}

    public static void register(IEventBus bus) {
        bus.addListener((ServerStartingEvent event) -> {
            TRACKED.clear();
            CoopProfile.reloadFromDisk();
        });
        bus.addListener((ServerStoppingEvent event) -> TRACKED.clear());
        bus.addListener(CoopEnemyTracker::onEntityJoin);
        bus.addListener(CoopEnemyTracker::onEntityLeave);
        bus.addListener(CoopEnemyTracker::onStartTracking);
        bus.addListener(CoopEnemyTracker::onStopTracking);
        bus.addListener(CoopEnemyTracker::onPlayerLogout);
        bus.addListener(CoopEnemyTracker::onServerTick);
    }

    public static CoopProfile profileOf(LivingEntity entity) {
        if (entity == null || entity.level().isClientSide()) return null;
        Tracked tracked = TRACKED.get(entity.getUUID());
        return tracked != null && tracked.entity == entity ? tracked.profile : null;
    }

    public static boolean suppressSunBurn(LivingEntity entity) {
        CoopProfile profile = profileOf(entity);
        return profile != null && profile.suppressSunBurn();
    }

    public static int trackedCount() {
        return TRACKED.size();
    }

    /** Re-applies reloaded profiles to all currently tracked enemies and re-syncs watchers. */
    public static int reapplyAllProfiles() {
        int updated = 0;
        for (Tracked tracked : TRACKED.values()) {
            if (!tracked.entity.isAlive() || tracked.entity.isRemoved()) continue;
            tracked.profile = CoopProfile.get(tracked.variantId);
            applyServerAttributes(tracked.entity, tracked.profile);
            tracked.lastFlags = computeFlags(tracked.entity, tracked.variantId);
            broadcastState(tracked);
            updated++;
        }
        return updated;
    }

    /** Explicitly registers or refreshes a tracked entity (used by /cs2coop dummy & /cs2coop state). */
    public static void registerOrRefresh(LivingEntity entity, String variantId) {
        String cleanId = CoopVariant.normalize(variantId);
        if (cleanId.isEmpty() || entity.level().isClientSide()) return;
        CoopProfile profile = CoopProfile.get(cleanId);
        int flags = computeFlags(entity, cleanId);
        Tracked tracked = TRACKED.compute(entity.getUUID(), (uuid, existing) -> {
            if (existing != null && existing.entity == entity && existing.variantId.equals(cleanId)) {
                existing.profile = profile;
                existing.lastFlags = flags;
                return existing;
            }
            Tracked fresh = new Tracked(entity, cleanId, profile, flags);
            if (existing != null) fresh.watchers.addAll(existing.watchers);
            return fresh;
        });
        applyServerAttributes(entity, profile);
        if (entity.level() instanceof ServerLevel sl) {
            for (ServerPlayer watcher : sl.getChunkSource().chunkMap.getPlayersWatching(entity)) {
                tracked.watchers.add(watcher);
            }
        }
        // StartTracking is authoritative. Nearness does not imply a client knows the entity.
        broadcastState(tracked);
    }

    private static void onEntityJoin(EntityJoinLevelEvent event) {
        if (event.getLevel().isClientSide()) return;
        if (!(event.getEntity() instanceof Zombie zombie)) return;
        String variant = detectVariant(zombie);
        if (variant == null) return;
        registerOrRefresh(zombie, variant);
    }

    private static void onEntityLeave(EntityLeaveLevelEvent event) {
        if (event.getLevel().isClientSide()) return;
        removeTracked(event.getEntity());
    }

    private static void onStartTracking(PlayerEvent.StartTracking event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        Entity target = event.getTarget();
        Tracked tracked = TRACKED.get(target.getUUID());
        if (tracked == null && target instanceof Zombie zombie) {
            String variant = detectVariant(zombie);
            if (variant != null) {
                registerOrRefresh(zombie, variant);
                tracked = TRACKED.get(target.getUUID());
            }
        }
        if (tracked != null) {
            tracked.watchers.add(player);
            CoopSyncWire.sendIfSupported(player,
                    new CoopSyncWire.EntityStatePayload(tracked.entity.getId(), tracked.entity.getUUID(), tracked.profile, tracked.lastFlags));
        }
    }

    private static void onStopTracking(PlayerEvent.StopTracking event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        Tracked tracked = TRACKED.get(event.getTarget().getUUID());
        if (tracked != null) {
            tracked.watchers.remove(player);
            CoopSyncWire.sendIfSupported(player, new CoopSyncWire.ClearStatePayload(event.getTarget().getId(), event.getTarget().getUUID()));
        }
    }

    private static void onPlayerLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        for (Tracked tracked : TRACKED.values()) {
            tracked.watchers.remove(player);
        }
    }

    private static void onServerTick(ServerTickEvent.Post event) {
        if (TRACKED.isEmpty()) return;
        Iterator<Map.Entry<UUID, Tracked>> it = TRACKED.entrySet().iterator();
        while (it.hasNext()) {
            Tracked tracked = it.next().getValue();
            LivingEntity entity = tracked.entity;
            if (entity.isRemoved()) {
                broadcastClear(tracked);
                it.remove();
                continue;
            }
            int flags = computeFlags(entity, tracked.variantId);
            if (flags != tracked.lastFlags) {
                tracked.lastFlags = flags;
                broadcastState(tracked);
            }
        }
    }

    private static void removeTracked(Entity entity) {
        Tracked removed = TRACKED.remove(entity.getUUID());
        if (removed != null) {
            broadcastClear(removed);
        }
    }

    private static void broadcastState(Tracked tracked) {
        var payload = new CoopSyncWire.EntityStatePayload(
                tracked.entity.getId(), tracked.entity.getUUID(), tracked.profile, tracked.lastFlags);
        tracked.watchers.removeIf(p -> p.hasDisconnected() || p.level() != tracked.entity.level());
        for (ServerPlayer watcher : tracked.watchers) {
            CoopSyncWire.sendIfSupported(watcher, payload);
        }
    }

    private static void broadcastClear(Tracked tracked) {
        var payload = new CoopSyncWire.ClearStatePayload(tracked.entity.getId(), tracked.entity.getUUID());
        for (ServerPlayer watcher : tracked.watchers) {
            if (!watcher.hasDisconnected()) {
                CoopSyncWire.sendIfSupported(watcher, payload);
            }
        }
        tracked.watchers.clear();
    }

    private static String detectVariant(Zombie zombie) {
        CompoundTag data = zombie.getPersistentData();
        if (data.contains(CoopVariant.EXPLICIT_VARIANT_TAG)) {
            String explicit = CoopVariant.normalize(data.getString(CoopVariant.EXPLICIT_VARIANT_TAG));
            if (!explicit.isEmpty()) return explicit;
        }
        if (!data.hasUUID(CoopVariant.CHALLENGE_SESSION_TAG)) return null;
        String customName = zombie.hasCustomName() && zombie.getCustomName() != null
                ? zombie.getCustomName().getString() : "";
        boolean isHusk = zombie instanceof Husk;
        boolean hasIronChest = zombie.getItemBySlot(EquipmentSlot.CHEST).is(Items.IRON_CHESTPLATE);
        AttributeInstance speed = zombie.getAttribute(Attributes.MOVEMENT_SPEED);
        double baseSpeed = speed != null ? speed.getBaseValue() : 0.23;
        return CoopVariant.inferFromChallengeProperties(customName, isHusk, hasIronChest, baseSpeed);
    }

    static int castingFlag(String variantId, boolean casting) {
        return casting && (CoopVariant.SPORE.equals(variantId) || CoopVariant.HUNT_SPITTER.equals(variantId))
                ? CoopVariant.FLAG_CASTING : 0;
    }

    private static int computeFlags(LivingEntity entity, String variantId) {
        CompoundTag data = entity.getPersistentData();
        int flags = data.getInt(CoopVariant.EXPLICIT_ANIM_TAG) & CoopVariant.STATE_MASK;
        if (entity.isInvisible()) flags |= CoopVariant.FLAG_INVISIBLE;
        if ((flags & CoopVariant.FLAG_DUMMY) != 0) return flags;

        var resistance = entity.getEffect(MobEffects.DAMAGE_RESISTANCE);
        if (resistance != null) flags = CoopVariant.withResistance(flags, resistance.getAmplifier() + 1);
        int tick = entity.getServer().getTickCount();
        boolean frozen = data.contains("Cs2CoopFrozen") ? data.getBoolean("Cs2CoopFrozen")
                : entity instanceof Zombie zombie && zombie.isNoAi();
        if (frozen) flags |= CoopVariant.FLAG_FROZEN;
        if (CoopVariant.SPORE.equals(variantId) || CoopVariant.HUNT_SPITTER.equals(variantId)) {
            AttributeInstance speed = entity.getAttribute(Attributes.MOVEMENT_SPEED);
            boolean casting = data.contains("Cs2CoopCasting") ? data.getBoolean("Cs2CoopCasting")
                    : CoopVariant.SPORE.equals(variantId) && speed != null && speed.hasModifier(SPORE_HOLD_ID);
            flags |= castingFlag(variantId, casting);
        } else if (CoopVariant.SCREAMER.equals(variantId) || CoopVariant.HEALER.equals(variantId)) {
            // Do not predict a pulse from cooldowns: a heal or summon may have been blocked.
            if (data.getInt("Cs2CoopPulseUntil") > tick) flags |= CoopVariant.FLAG_PULSE;
        } else if (CoopVariant.BOSS.equals(variantId)) {
            int phase = data.contains("Cs2CoopBossPhase") ? data.getInt("Cs2CoopBossPhase")
                    : CoopVariant.bossPhase(entity.getHealth(), entity.getMaxHealth());
            flags = CoopVariant.withPhase(flags, phase);
            if (data.getInt("Cs2CoopLockUntil") > tick) flags |= CoopVariant.FLAG_SHIELD;
            if (entity.getDeltaMovement().horizontalDistanceSqr() >= 0.25) flags |= CoopVariant.FLAG_CHARGING;
        }
        return flags;
    }

    private static void applyServerAttributes(LivingEntity entity, CoopProfile profile) {
        if (profile == null) return;
        AttributeInstance scaleAttr = entity.getAttribute(Attributes.SCALE);
        if (scaleAttr != null) {
            scaleAttr.removeModifier(SCALE_MODIFIER_ID);
            if (Math.abs(profile.scale() - 1.0f) > 1e-4f) {
                scaleAttr.addTransientModifier(new AttributeModifier(
                        SCALE_MODIFIER_ID, profile.scale() - 1.0, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
            }
        }
        entity.refreshDimensions();
    }
}
