package com.sandrone.cs2fairplay.mixin;

import com.sandrone.cs2fairplay.InputAuditServer;
import com.sandrone.cs2fairplay.ProneServer;
import com.sandrone.cs2fairplay.ProneTaCZ;
import java.util.function.Supplier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "com.tacz.guns.entity.shooter.LivingEntityShoot", remap = false)
abstract class TaCZProneServerShootMixin {
    @Shadow(remap = false) @Final private LivingEntity shooter;

    @Inject(method = "shoot(Ljava/util/function/Supplier;Ljava/util/function/Supplier;JFZ)Lcom/tacz/guns/api/entity/ShootResult;",
            at = @At("HEAD"), cancellable = true)
    private void cs2fairplay$blockShot(Supplier<?> pitch, Supplier<?> yaw, long timestamp, float charge,
                                     boolean charged, CallbackInfoReturnable<Object> ci) {
        if (shooter instanceof ServerPlayer player && ProneServer.blocksHands(player)) {
            var result = ProneTaCZ.rejectedShot();
            if (result != null) ci.setReturnValue(result);
        }
    }

    @Inject(method = "shoot(Ljava/util/function/Supplier;Ljava/util/function/Supplier;JFZ)Lcom/tacz/guns/api/entity/ShootResult;",
            at = @At("RETURN"), require = 0)
    private void cs2fairplay$observeShootResult(Supplier<?> pitch, Supplier<?> yaw, long timestamp, float charge,
                                                boolean charged, CallbackInfoReturnable<Object> ci) {
        if (!(shooter instanceof ServerPlayer player)) return;
        Object returned = ci.getReturnValue();
        if (ProneServer.blocksHands(player) && returned != null && returned == ProneTaCZ.rejectedShot()) {
            InputAuditServer.onShootValidation(player, false, "PRONE_BLOCKED");
            return;
        }
        String name = returned instanceof Enum<?> e ? e.name() : (returned == null ? "unknown" : returned.toString());
        InputAuditServer.onShootValidation(player, "SUCCESS".equals(name), name);
        if (!"SUCCESS".equals(name)) {
            com.sandrone.cs2fairplay.Cs2FairPlay.LOGGER.info("[shoot] result player={} result={}",
                    player.getScoreboardName(), name);
        }
        if ("NOT_DRAW".equals(name)) {
            com.sandrone.cs2fairplay.Cs2FairPlay.LOGGER.info("[shoot] NOT_DRAW player={} mainhand={} bound={}",
                    player.getScoreboardName(),
                    net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(player.getMainHandItem().getItem()),
                    ProneTaCZ.bound(player));
            ProneTaCZ.recoverUndrawnGun(player);
        }
    }
}
