package com.sandrone.cs2fairplay.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.sandrone.cs2fairplay.CoveredHit;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Suppresses TaCZ's ServerMessageGunHurt hitmarker when Entity.hurt(...) was canceled
 * (e.g. spawn protection, friendly fire off, preparation freeze) so clients do not see
 * a fake red hitmarker for zero damage (#1265).
 */
@Pseudo
@Mixin(targets = "com.tacz.guns.entity.EntityKineticBullet", remap = false)
abstract class TaCZFakeHitMarkerMixin implements CoveredHit.Bullet {
    @Shadow(remap = false) private boolean explosion;
    @Override
    public boolean cs2fairplay$explosive() {
        return explosion;
    }

    @Unique private boolean cs2fairplay$lastAttackHurt;
    @Unique private boolean cs2fairplay$observedHurt;

    @Inject(method = "onHitEntity", at = @At("HEAD"), require = 0)
    private void cs2fairplay$resetHurtFlag(CallbackInfo ci) {
        cs2fairplay$lastAttackHurt = false;
        cs2fairplay$observedHurt = false;
    }

    @WrapOperation(method = "tacAttackEntity", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/Entity;hurt(Lnet/minecraft/world/damagesource/DamageSource;F)Z"),
            require = 0)
    private boolean cs2fairplay$captureHurtResult(Entity instance, DamageSource source, float amount,
                                                  Operation<Boolean> original) {
        var player = instance instanceof ServerPlayer p ? p : null;
        float health = player == null ? 0 : player.getHealth();
        float absorption = player == null ? 0 : player.getAbsorptionAmount();
        boolean hurt = original.call(instance, source, amount);
        cs2fairplay$observedHurt = true;
        // LivingDamageEvent.Pre may set damage to zero without changing hurt()'s return value.
        // Preserve TaCZ's two-component attack, absorption hits and custom PvE damage handling.
        if (hurt && (player == null || player.getHealth() < health || player.getAbsorptionAmount() < absorption)) {
            cs2fairplay$lastAttackHurt = true;
        }
        return hurt;
    }

    @WrapOperation(method = "onHitEntity", at = @At(value = "INVOKE",
            target = "Lcom/tacz/guns/network/NetworkHandler;sendToDimension(Lnet/minecraft/network/protocol/common/custom/CustomPacketPayload;Lnet/minecraft/world/entity/Entity;)V"),
            require = 0)
    private void cs2fairplay$suppressCanceledHurtMarker(CustomPacketPayload message, Entity target,
                                                        Operation<Void> original) {
        if (!explosion && cs2fairplay$observedHurt && !cs2fairplay$lastAttackHurt && message != null
                && "com.tacz.guns.network.message.event.ServerMessageGunHurt".equals(message.getClass().getName())) {
            return;
        }
        original.call(message, target);
    }
}
