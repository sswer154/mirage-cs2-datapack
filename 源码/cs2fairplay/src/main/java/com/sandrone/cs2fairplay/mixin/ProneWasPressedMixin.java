package com.sandrone.cs2fairplay.mixin;

import com.sandrone.cs2fairplay.ProneServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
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
abstract class ProneWasPressedMixin {
    @Inject(method = "pressAction", at = @At("HEAD"), cancellable = true, require = 0, expect = 0)
    private static void cs2fairplay$redirectKey(Player player, int event, int pressedMillis, CallbackInfo ci) {
        if (event != 0 && event != 1) return;
        if (player instanceof ServerPlayer server && ProneServer.nativeRequest(server, event == 0)) {
            ci.cancel();
        }
    }

    @Inject(method = "execute(Lnet/neoforged/bus/api/Event;Lnet/minecraft/world/entity/Entity;)V",
            at = @At("HEAD"), cancellable = true, require = 0, expect = 0)
    private static void cs2fairplay$avoidReplacingPose(Event event, Entity entity, CallbackInfo ci) {
        if (entity instanceof ServerPlayer player && ProneServer.controlled(player)) ci.cancel();
    }
}
