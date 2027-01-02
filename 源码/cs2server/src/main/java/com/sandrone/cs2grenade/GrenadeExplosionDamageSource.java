package com.sandrone.cs2grenade;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.LivingEntity;

/** Marks the mod's HE damage while retaining vanilla explosion behavior and tags. */
public final class GrenadeExplosionDamageSource extends DamageSource {
    private final ResourceLocation grenadeId;

    GrenadeExplosionDamageSource(ServerLevel level, LivingEntity thrower, ResourceLocation grenadeId) {
        super(level.registryAccess().registryOrThrow(Registries.DAMAGE_TYPE)
                .getHolderOrThrow(DamageTypes.EXPLOSION), thrower, thrower);
        this.grenadeId = grenadeId;
    }

    // Keep the thrower as the causing entity for raid kill credit, even after they move.
    GrenadeExplosionDamageSource(ServerLevel level, LivingEntity thrower, ResourceLocation grenadeId,
                                 ResourceKey<DamageType> damageType, net.minecraft.world.phys.Vec3 origin) {
        super(level.registryAccess().registryOrThrow(Registries.DAMAGE_TYPE)
                .getHolderOrThrow(damageType), thrower, thrower, origin);
        this.grenadeId = grenadeId;
    }

    public ResourceLocation grenadeId() {
        return grenadeId;
    }
}
