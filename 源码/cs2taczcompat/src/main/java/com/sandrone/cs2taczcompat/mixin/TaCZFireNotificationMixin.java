package com.sandrone.cs2taczcompat.mixin;

import com.sandrone.cs2taczcompat.Cs2TaCZCompat;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Pseudo
@Mixin(targets = Cs2TaCZCompat.TACZ_GUN_SCRIPT, remap = false)
abstract class TaCZFireNotificationMixin {
    @ModifyArg(method = "lambda$shootOnce$2", at = @At(value = "INVOKE",
            target = "Lcom/tacz/guns/network/message/event/ServerMessageGunFire;<init>(ILnet/minecraft/world/item/ItemStack;)V"),
            index = 1, require = 1)
    private static ItemStack cs2taczcompat$snapshotGunForFireNotification(ItemStack gun) {
        // The original stack may be cleared before the network encoder runs.
        return gun.copy();
    }
}
