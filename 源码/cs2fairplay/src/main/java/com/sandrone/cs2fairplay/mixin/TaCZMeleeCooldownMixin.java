package com.sandrone.cs2fairplay.mixin;

import com.sandrone.cs2fairplay.FairPlayClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import java.util.function.Predicate;

@Pseudo
@Mixin(targets = "com.tacz.guns.client.gameplay.LocalPlayerMelee", remap = false)
abstract class TaCZMeleeCooldownMixin {
    @ModifyArg(method = "prepareMelee()Z", at = @At(value = "INVOKE",
            target = "Lcom/tacz/guns/client/gameplay/LocalPlayerDataHolder;lockState(Ljava/util/function/Predicate;)V"),
            index = 0, require = 0)
    private Predicate<Object> cs2fairplay$clearRespawnMelee(Predicate<Object> cooldown) {
        return operator -> !FairPlayClient.recentRespawn() && cooldown.test(operator);
    }
}
