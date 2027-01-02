package com.sandrone.cs2ai.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Read the final attachment-adjusted property captured at launch, even after a weapon switch. */
@Pseudo
@Mixin(targets = "com.tacz.guns.entity.EntityKineticBullet", remap = false)
public interface RaidBulletAccess {
    @Accessor("armorIgnore") float cs2ai$penetration();
    @Accessor("armorIgnore") void cs2ai$setPenetration(float value);
    // EntityKineticBullet.applyShotgunDamageSpread stores 1 / pellet count here.
    @Accessor("damageModifier") float cs2ai$pelletWeight();
}
