package com.sandrone.cs2ai.mixin;

import com.sandrone.cs2ai.Cs2Ai;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.injection.Coerce;

@Pseudo
@Mixin(targets = "com.sandrone.cs2grenade.GrenadeAudio", remap = false)
abstract class GrenadeSoundMixin {
    private static final String ENABLED = "Lcom/sandrone/cs2grenade/GrenadeAudioConfig$Profile;enabled()Z";

    @WrapOperation(method = {"flash", "explosion"}, at = @At(value = "INVOKE", target = ENABLED), require = 0)
    private static boolean cs2ai$explosion(@Coerce Object profile, Operation<Boolean> original,
                                           @Local(argsOnly = true) ServerLevel level, @Local(argsOnly = true) Vec3 origin) {
        boolean enabled = original.call(profile);
        if (enabled && profile instanceof GrenadeProfileAccess data && data.cs2ai$gain() > 0)
            Cs2Ai.grenadeSound(level, origin, data.cs2ai$range(), null);
        return enabled;
    }

    @WrapOperation(method = "burst", at = @At(value = "INVOKE", target = ENABLED), require = 0)
    private static boolean cs2ai$burst(@Coerce Object profile, Operation<Boolean> original,
                                       @Local(argsOnly = true) ServerLevel level, @Local(argsOnly = true) Vec3 origin,
                                       @Local(argsOnly = true) String event, @Local(argsOnly = true, ordinal = 0) float gain) {
        boolean enabled = original.call(profile);
        if (enabled && gain > 0 && profile instanceof GrenadeProfileAccess data && data.cs2ai$gain() > 0)
            Cs2Ai.grenadeSound(level, origin, data.cs2ai$range(), event);
        return enabled;
    }
}
