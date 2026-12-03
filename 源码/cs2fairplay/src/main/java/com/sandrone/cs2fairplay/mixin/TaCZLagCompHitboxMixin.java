package com.sandrone.cs2fairplay.mixin;

import com.sandrone.cs2fairplay.LagCompensation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "com.tacz.guns.util.HitboxHelper", remap = false)
abstract class TaCZLagCompHitboxMixin {
    @Inject(method = "getFixedBoundingBox", at = @At("HEAD"), cancellable = true, require = 0)
    private static void cs2fairplay$lagCompBoundingBox(Entity entity, Entity owner, CallbackInfoReturnable<AABB> cir) {
        if (entity instanceof ServerPlayer target && owner instanceof ServerPlayer shooter) {
            AABB rewound = LagCompensation.compensatedBoundingBox(target, shooter);
            if (rewound != null) {
                cir.setReturnValue(rewound);
            }
        }
    }
}
