package com.sandrone.cs2fairplay.mixin;

import com.sandrone.cs2fairplay.HitClaim;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "com.tacz.guns.entity.EntityKineticBullet", remap = false)
abstract class TaCZClaimMixin implements HitClaim.Carrier {
    @Shadow private boolean explosion;
    @Unique private final HitClaim.Flight cs2fairplay$flight = new HitClaim.Flight();

    @Override public HitClaim.Flight cs2fairplay$claim() { return cs2fairplay$flight; }

    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void cs2fairplay$awaitReport(CallbackInfo ci) {
        var shot = (Projectile) (Object) this;
        if (!explosion && cs2fairplay$flight.pause(shot)) {
            shot.tickCount--; // preserve TaCZ flight lifetime during the bounded wait
            ci.cancel();
        }
    }

    @Inject(method = "onHitEntity", at = @At("HEAD"))
    private void cs2fairplay$impact(@Coerce EntityHitResult result, Vec3 start, Vec3 end, CallbackInfo ci) {
        cs2fairplay$flight.hit(result.getEntity());
    }

    @Inject(method = "onBulletTick", at = @At(value = "INVOKE", shift = At.Shift.AFTER,
            target = "Lcom/tacz/guns/entity/EntityKineticBullet;onHitEntity(Lcom/tacz/guns/util/TacHitResult;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec3;)V"),
            cancellable = true)
    private void cs2fairplay$finishClaim(CallbackInfo ci) {
        if (cs2fairplay$flight.settled()) {
            ((Projectile) (Object) this).discard();
            ci.cancel();
        }
    }
}
