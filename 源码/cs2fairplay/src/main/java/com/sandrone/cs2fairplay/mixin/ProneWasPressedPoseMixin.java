package com.sandrone.cs2fairplay.mixin;

import com.sandrone.cs2fairplay.ProneClient;
import com.sandrone.cs2fairplay.ProneServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.Event;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "net.mcreator.pronewaspressed.procedures.ProneLogicProcedure", remap = false)
abstract class ProneWasPressedPoseMixin {
    @Inject(method = "execute(Lnet/neoforged/bus/api/Event;Lnet/minecraft/world/entity/Entity;)V",
            at = @At("HEAD"), cancellable = true, require = 0)
    private static void cs2fairplay$avoidReplacingPose(Event event, Entity entity, CallbackInfo ci) {
        if (entity instanceof ServerPlayer server && ProneServer.controlled(server)
                || entity instanceof LivingEntity living && entity.level().isClientSide && ProneClient.synchronizedPose(living)) {
            ci.cancel();
        }
    }
}
