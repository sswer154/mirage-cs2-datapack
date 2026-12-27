package com.sandrone.cs2coopmodels.mixin;

import com.sandrone.cs2coopmodels.CoopEnemyTracker;
import com.sandrone.cs2coopmodels.CoopProfile;
import com.sandrone.cs2coopmodels.client.ClientEnemyState;
import com.sandrone.cs2pve.hunt.client.HuntBossClientState;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Aligns LivingEntity base dimensions (before Attributes.SCALE) to the configured Co-op profile
 * so Minecraft broadphase, collisions, and F3+B boxes match the custom 3D model.
 */
@Mixin(LivingEntity.class)
abstract class LivingEntityDimensionsMixin {
    @Inject(method = "getDefaultDimensions", at = @At("RETURN"), cancellable = true)
    private void cs2coopmodels$overrideDimensions(Pose pose, CallbackInfoReturnable<EntityDimensions> cir) {
        LivingEntity self = (LivingEntity) (Object) this;
        if (!(self instanceof net.minecraft.world.entity.monster.Zombie) || self.level() == null) return;
        if (self.level().isClientSide()) {
            var hunt = HuntBossClientState.get(self);
            if (hunt != null) {
                cir.setReturnValue(EntityDimensions.scalable(hunt.width(), hunt.height())
                        .withEyeHeight(hunt.height() * 0.85f));
                return;
            }
            var state = ClientEnemyState.get(self);
            if (state != null && state.profile().useCustomHitbox()) {
                cir.setReturnValue(EntityDimensions.scalable(state.profile().bodyWidth(), state.profile().bodyHeight())
                        .withEyeHeight(state.profile().eyeHeight()));
            }
            return;
        }
        CoopProfile profile = CoopEnemyTracker.profileOf(self);
        if (profile != null && profile.useCustomHitbox()) {
            cir.setReturnValue(EntityDimensions.scalable(profile.bodyWidth(), profile.bodyHeight())
                    .withEyeHeight(profile.eyeHeight()));
        }
    }
}
