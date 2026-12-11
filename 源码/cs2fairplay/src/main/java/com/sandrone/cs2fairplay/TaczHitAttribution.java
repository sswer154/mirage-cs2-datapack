package com.sandrone.cs2fairplay;

import java.lang.reflect.Method;
import java.util.IdentityHashMap;
import java.util.Map;

import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.component.CustomData;
import net.neoforged.bus.api.Event;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.LogicalSide;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

final class TaczHitAttribution {
    private static final String API = "com.tacz.guns.api.event.common.";
    private static final ResourceLocation TACZ_BULLET = ResourceLocation.fromNamespaceAndPath("tacz", "bullet");
    private static final ResourceLocation P90 = ResourceLocation.fromNamespaceAndPath("tacz", "p90");
    private static final String HOLLOW_POINT_ATTACHMENT = "huanmeng:ss197sr_57_laser";
    private static final String HOLLOW_POINT_TAG = "cs2:p90_hollow_point";
    private static final Map<LivingEntity, Hit> PENDING = new IdentityHashMap<>();

    private TaczHitAttribution() {
    }

    static void register(IEventBus bus) {
        if (!ModList.get().isLoaded("tacz")) {
            return;
        }
        bus.addListener(TaczHitAttribution::markBullet);
        try {
            Class<?> event = Class.forName(API + "EntityHurtByGunEvent");
            Class<? extends Event> pre = Class.forName(event.getName() + "$Pre").asSubclass(Event.class);
            Class<? extends Event> post = Class.forName(event.getName() + "$Post").asSubclass(Event.class);
            Class<?> part = Class.forName(API + "GunDamageSourcePart");
            Reader reader = new Reader(event.getMethod("getLogicalSide"), event.getMethod("getHurtEntity"),
                    event.getMethod("getAttacker"), event.getMethod("getBullet"), event.getMethod("getGunId"),
                    event.getMethod("getDamageSource", part), event.getMethod("isHeadShot"),
                    part.getField("NON_ARMOR_PIERCING").get(null), part.getField("ARMOR_PIERCING").get(null));
            // Read the selected sources after other handlers have had a chance to replace them.
            bus.addListener(EventPriority.LOWEST, pre, reader::onPre);
            bus.addListener(post, reader::onPost);
            bus.addListener(TaczHitAttribution::onServerTick);
        } catch (ReflectiveOperationException | LinkageError | ClassCastException e) {
            Cs2FairPlay.LOGGER.warn("[cs2] 无法读取 TaCZ 命中事件，保留伤害源枪械识别", e);
        }
    }

    static Hit peek(ServerPlayer victim, DamageSource source) {
        Hit hit = PENDING.get(victim);
        return hit != null && (hit.normal() == source || hit.armorPiercing() == source) ? hit : null;
    }

    static Hit consume(LivingEntity victim, DamageSource source) {
        Hit hit = PENDING.remove(victim);
        return hit != null && (hit.normal() == source || hit.armorPiercing() == source) ? hit : null;
    }

    static boolean isP90HollowPoint(ResourceLocation gunId, Entity bullet) {
        return P90.equals(gunId) && bullet != null && bullet.getPersistentData().getBoolean(HOLLOW_POINT_TAG);
    }

    private static void markBullet(EntityJoinLevelEvent event) {
        if (event.getLevel().isClientSide() || event.loadedFromDisk()
                || !(event.getEntity() instanceof Projectile bullet)
                || !TACZ_BULLET.equals(BuiltInRegistries.ENTITY_TYPE.getKey(bullet.getType()))
                || !(bullet.getOwner() instanceof ServerPlayer shooter)) {
            return;
        }
        // TaCZ spawns each bullet synchronously while the firing stack is still in the shooter's main hand.
        CustomData data = shooter.getMainHandItem().get(DataComponents.CUSTOM_DATA);
        String gunIdStr = data == null ? "unknown" : data.copyTag().getString("GunId");
        InputAuditServer.onShootProjectileSpawned(shooter, bullet.getId(), gunIdStr);
        if (bullet.getPersistentData().contains(HOLLOW_POINT_TAG) || data == null) {
            return;
        }
        CompoundTag gun = data.copyTag();
        if (!P90.toString().equals(gun.getString("GunId"))) {
            return;
        }
        String attachmentId = gun.getCompound("AttachmentLASER").getCompound("components")
                .getCompound("minecraft:custom_data").getString("AttachmentId");
        bullet.getPersistentData().putBoolean(HOLLOW_POINT_TAG, HOLLOW_POINT_ATTACHMENT.equals(attachmentId));
    }

    private static void onServerTick(ServerTickEvent.Post event) {
        // A cancelled or interrupted hit may never post its completion event.
        PENDING.clear();
    }

    static final class Hit {
        private final Entity bullet;
        private final LivingEntity attacker;
        private final ResourceLocation gunId;
        private final DamageSource normal;
        private final DamageSource armorPiercing;
        private final boolean headshot;
        private boolean counted;
        private boolean auditConfirmed;

        Hit(Entity bullet, LivingEntity attacker, ResourceLocation gunId,
            DamageSource normal, DamageSource armorPiercing, boolean headshot) {
            this.bullet = bullet;
            this.attacker = attacker;
            this.gunId = gunId;
            this.normal = normal;
            this.armorPiercing = armorPiercing;
            this.headshot = headshot;
        }

        Entity bullet() { return bullet; }
        LivingEntity attacker() { return attacker; }
        ResourceLocation gunId() { return gunId; }
        DamageSource normal() { return normal; }
        DamageSource armorPiercing() { return armorPiercing; }
        boolean headshot() { return headshot; }

        boolean countForStats() {
            if (counted) return false;
            counted = true;
            return true;
        }

        boolean countForAudit() {
            if (auditConfirmed) return false;
            auditConfirmed = true;
            return true;
        }
    }

    private record Reader(Method side, Method target, Method attacker, Method bullet, Method gunId,
                          Method source, Method headShot, Object normalPart, Object armorPiercingPart) {
        void onPre(Event event) {
            try {
                if (side.invoke(event) != LogicalSide.SERVER || !(target.invoke(event) instanceof LivingEntity victim)
                        || !(victim instanceof ServerPlayer || Deathmatch.isMatchBot(victim))
                        || !(attacker.invoke(event) instanceof LivingEntity shooter)
                        || !(shooter instanceof ServerPlayer || Deathmatch.isMatchBot(shooter)) || !(bullet.invoke(event) instanceof Entity projectile)
                        || !(gunId.invoke(event) instanceof ResourceLocation id)) {
                    return;
                }
                DamageSource normal = (DamageSource) source.invoke(event, normalPart);
                DamageSource armorPiercing = (DamageSource) source.invoke(event, armorPiercingPart);
                boolean hs = Boolean.TRUE.equals(headShot.invoke(event));
                if (shooter instanceof ServerPlayer player && victim instanceof ServerPlayer targetPlayer) {
                    InputAuditServer.onShootHitObserved(player, targetPlayer, projectile.getId(), id.toString(), hs);
                }
                if (normal != null || armorPiercing != null) {
                    PENDING.put(victim, new Hit(projectile, shooter, id, normal, armorPiercing, hs));
                }
            } catch (ReflectiveOperationException | ClassCastException e) {
                Cs2FairPlay.LOGGER.debug("TaCZ 命中事件读取失败", e);
            }
        }

        void onPost(Event event) {
            try {
                if (side.invoke(event) == LogicalSide.SERVER && target.invoke(event) instanceof LivingEntity victim) {
                    Hit hit = PENDING.get(victim);
                    if (hit != null && hit.bullet() == bullet.invoke(event)) {
                        PENDING.remove(victim);
                    }
                }
            } catch (ReflectiveOperationException e) {
                Cs2FairPlay.LOGGER.debug("TaCZ 命中结束事件读取失败", e);
            }
        }
    }
}
