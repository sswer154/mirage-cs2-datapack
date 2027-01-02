package com.sandrone.cs2taczcompat.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.sandrone.cs2taczcompat.BulletFlight;
import com.sandrone.cs2taczcompat.CoverAudit;
import com.tacz.guns.util.TacHitResult;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** TaCZ r6 still owns entity ordering, pierce count, distance, headshot and armor settlement. */
@Pseudo
@Mixin(targets = "com.tacz.guns.entity.EntityKineticBullet", remap = false)
abstract class BulletCoverMixin implements BulletFlight.Carrier {
    @Shadow private boolean explosion;
    @Shadow private ResourceLocation gunId;
    @Shadow private float shotDamageMultiplier;
    @Unique private BulletFlight cs2cover$path;

    @Override public BulletFlight cs2cover$flight() { return cs2cover$path; }

    @ModifyArg(method = "onBulletTick", at = @At(value = "INVOKE",
            target = "Lcom/tacz/guns/util/block/BlockRayTrace;rayTraceBlocks(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/level/ClipContext;)Lnet/minecraft/world/phys/BlockHitResult;"),
            index = 1, require = 0)
    private ClipContext cs2cover$clip(ClipContext original) {
        Projectile bullet = (Projectile) (Object) this;
        if (explosion || !(bullet.level() instanceof ServerLevel level)) return original;
        if (cs2cover$path == null) cs2cover$path = new BulletFlight(level, bullet, gunId);
        return cs2cover$path.trace(original);
    }

    @WrapMethod(method = "onHitEntity", require = 0)
    private void cs2cover$damage(TacHitResult result, Vec3 from, Vec3 to, Operation<Void> original) {
        var flight = cs2cover$path;
        if (flight == null || !flight.reach(from, result.getLocation())) {
            original.call(result, from, to);
            return;
        }
        float old = shotDamageMultiplier;
        var previous = CoverAudit.swap(flight.audit(result.getEntity()));
        try {
            shotDamageMultiplier = old * flight.retained();
            original.call(result, from, to);
        } finally {
            shotDamageMultiplier = old;
            CoverAudit.swap(previous);
        }
    }

    // TaCZ also invokes onHitBlock for a MISS, including ticks spent inside a log.
    @Inject(method = "onHitBlock", at = @At("HEAD"), require = 0)
    private void cs2cover$finishSegment(BlockHitResult hit, Vec3 from, Vec3 to, CallbackInfo ci) {
        if (cs2cover$path != null) cs2cover$path.reach(from, to);
    }
}
