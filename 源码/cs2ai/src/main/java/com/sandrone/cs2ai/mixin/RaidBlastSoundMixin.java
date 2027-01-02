package com.sandrone.cs2ai.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.sandrone.cs2ai.Cs2Ai;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

@Pseudo
@Mixin(targets = "com.sandrone.cs2grenade.RaidGrenades", remap = false)
abstract class RaidBlastSoundMixin {
    @WrapOperation(method = "blast", at = @At(value = "INVOKE",
            target = "Lcom/sandrone/cs2grenade/GrenadeAudio;explosion(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/resources/ResourceLocation;Z)V"), require = 0)
    private static void cs2ai$raidBlast(ServerLevel level, Vec3 point, ResourceLocation type, boolean impact,
                                       Operation<Void> original, @Local(argsOnly = true) LivingEntity thrower) {
        Cs2Ai.withRaidThrower(thrower, () -> original.call(level, point, type, impact));
    }
}
