package com.sandrone.cs2fairplay.mixin;

import com.sandrone.cs2fairplay.HuntMagCapacity;
import com.tacz.guns.resource.pojo.data.gun.GunData;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "com.tacz.guns.util.AttachmentDataUtils", remap = false)
abstract class TaCZHuntMagMixin {
    @Inject(method = "getAmmoCountWithAttachment(Lnet/minecraft/world/item/ItemStack;Lcom/tacz/guns/resource/pojo/data/gun/GunData;)I",
            at = @At("RETURN"), cancellable = true, remap = false, require = 0)
    private static void cs2fairplay$huntMagCapacity(ItemStack gunItem, GunData gunData,
                                                    CallbackInfoReturnable<Integer> cir) {
        int original = cir.getReturnValueI();
        int scaled = HuntMagCapacity.apply(gunItem, original);
        if (scaled != original) {
            cir.setReturnValue(scaled);
        }
    }
}
