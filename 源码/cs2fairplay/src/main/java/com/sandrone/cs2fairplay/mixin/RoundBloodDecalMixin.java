package com.sandrone.cs2fairplay.mixin;

import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import com.sandrone.cs2fairplay.RoundBloodDecals;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "com.pltaube.cmagic.world.hook.DecalHooks", remap = false)
abstract class RoundBloodDecalMixin {
    @Inject(method = "onEntityHurt", at = @At("HEAD"), require = 0)
    private static void cs2fairplay$rememberFace(LivingDamageEvent.Pre event, CallbackInfo callback,
                                               @Share("mark") LocalRef<RoundBloodDecals.Mark> mark) {
        if (event.getOriginalDamage() > 3f && event.getEntity() instanceof ServerPlayer player) {
            mark.set(RoundBloodDecals.before(player));
        }
    }

    @Inject(method = "onEntityHurt", at = @At("RETURN"), require = 0)
    private static void cs2fairplay$rememberBlood(LivingDamageEvent.Pre event, CallbackInfo callback,
                                                @Share("mark") LocalRef<RoundBloodDecals.Mark> mark) {
        RoundBloodDecals.after(mark.get());
    }
}
