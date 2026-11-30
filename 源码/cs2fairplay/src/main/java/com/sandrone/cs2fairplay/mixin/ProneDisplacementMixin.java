package com.sandrone.cs2fairplay.mixin;

import com.sandrone.cs2fairplay.ProneClient;
import com.sandrone.cs2fairplay.ProneServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Entity.class)
abstract class ProneDisplacementMixin {
    @Inject(method = "move", at = @At("HEAD"), cancellable = true)
    private void cs2fairplay$lockProneDisplacement(MoverType type, Vec3 displacement, CallbackInfo callback) {
        if (!((Object) this instanceof Player player)) return;
        boolean locked = player instanceof ServerPlayer serverPlayer ? ProneServer.blocksMovement(serverPlayer)
                : player.level().isClientSide && ProneClient.blocksMovement(player);
        if (locked) {
            player.setDeltaMovement(Vec3.ZERO);
            callback.cancel();
        }
    }
}
