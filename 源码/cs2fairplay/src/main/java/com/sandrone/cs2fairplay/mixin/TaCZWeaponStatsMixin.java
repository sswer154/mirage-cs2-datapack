package com.sandrone.cs2fairplay.mixin;

import com.sandrone.cs2fairplay.WeaponStats;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "com.tacz.guns.item.ModernKineticGunScriptAPI", remap = false)
abstract class TaCZWeaponStatsMixin {
    @Shadow(remap = false) private LivingEntity shooter;
    @Shadow(remap = false) private ItemStack itemStack;

    // The server reaches this once per accepted shot, after ammo validation and before the projectile loop.
    @Inject(method = "lambda$shootOnce$2", at = @At(value = "INVOKE",
            target = "Lcom/tacz/guns/resource/pojo/data/gun/GunData;hasHeatData()Z"), require = 0)
    private void cs2fairplay$recordShot(CallbackInfoReturnable<Boolean> callback) {
        if (shooter instanceof ServerPlayer player) WeaponStats.fired(player, itemStack);
    }
}
