package com.sandrone.cs2ai.mixin;

import com.sandrone.cs2ai.RaidAtmosphereClient;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.biome.Biome;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Biome.class)
abstract class RaidSnowBiomeMixin {
    @Inject(method = "getPrecipitationAt", at = @At("HEAD"), cancellable = true)
    private void cs2ai$forceRaidSnow(BlockPos pos, CallbackInfoReturnable<Biome.Precipitation> cir) {
        if (RaidAtmosphereClient.snowing()) {
            cir.setReturnValue(Biome.Precipitation.SNOW);
        }
    }
}
