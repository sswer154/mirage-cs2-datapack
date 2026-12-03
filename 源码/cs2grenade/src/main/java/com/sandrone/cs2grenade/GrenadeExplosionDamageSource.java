package com.sandrone.cs2grenade;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.LivingEntity;

/** Marks the mod's HE damage while retaining vanilla explosion behavior and tags. */
public final class GrenadeExplosionDamageSource extends DamageSource {
    private final ResourceLocation grenadeId;

    GrenadeExplosionDamageSource(ServerLevel level, LivingEntity thrower, ResourceLocation grenadeId) {
        super(level.registryAccess().registryOrThrow(Registries.DAMAGE_TYPE)
                .getHolderOrThrow(DamageTypes.EXPLOSION), thrower, null);
        this.grenadeId = grenadeId;
    }

    public ResourceLocation grenadeId() {
        return grenadeId;
    }
}
