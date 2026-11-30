package com.sandrone.cs2fairplay.mixin;

import com.sandrone.cs2fairplay.ProneClient;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.Event;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = {
        "net.mcreator.pronewaspressed.network.ProneMessage",
        "net.mcreator.pronewaspressed.procedures.ProneLogicProcedure"
}, remap = false)
abstract class ProneWasPressedClientMixin {
    @Inject(method = "pressAction", at = @At("HEAD"), cancellable = true, require = 0, expect = 0)
    private static void cs2fairplay$predictKey(Player player, int event, int pressedMillis, CallbackInfo ci) {
        if ((event == 0 || event == 1) && player instanceof LocalPlayer local
                && ProneClient.request(local, event == 0)) ci.cancel();
    }

    @Inject(method = "execute(Lnet/neoforged/bus/api/Event;Lnet/minecraft/world/entity/Entity;)V",
            at = @At("HEAD"), cancellable = true, require = 0, expect = 0)
    private static void cs2fairplay$predictPose(Event event, Entity entity, CallbackInfo ci) {
        if (entity instanceof LivingEntity living && living.level().isClientSide
                && ProneClient.synchronizedPose(living)) ci.cancel();
    }
}
