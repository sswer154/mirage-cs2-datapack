package com.sandrone.cs2fairplay.mixin;

import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import com.sandrone.cs2fairplay.RoundBloodDecals;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "com.pltaube.cmagic.world.hook.DecalHooks", remap = false)
abstract class RoundBloodDecalMixin {
    @Inject(method = "onEntityHurt(Lnet/neoforged/neoforge/event/entity/living/LivingDamageEvent$Pre;)V",
            at = @At("HEAD"), require = 0)
    private static void cs2fairplay$beforePre(LivingDamageEvent.Pre event, CallbackInfo callback,
                                            @Share("mark") LocalRef<RoundBloodDecals.Mark> mark) {
        cs2fairplay$capture(event.getEntity(), event.getOriginalDamage(), mark);
    }

    @Inject(method = "onEntityHurt(Lnet/neoforged/neoforge/event/entity/living/LivingDamageEvent$Pre;)V",
            at = @At("RETURN"), require = 0)
    private static void cs2fairplay$afterPre(LivingDamageEvent.Pre event, CallbackInfo callback,
                                           @Share("mark") LocalRef<RoundBloodDecals.Mark> mark) {
        RoundBloodDecals.after(mark.get());
    }

    @Inject(method = "onEntityHurt(Lnet/neoforged/neoforge/event/entity/living/LivingDamageEvent$Post;)V",
            at = @At("HEAD"), require = 0)
    private static void cs2fairplay$beforePost(LivingDamageEvent.Post event, CallbackInfo callback,
                                             @Share("mark") LocalRef<RoundBloodDecals.Mark> mark) {
        cs2fairplay$capture(event.getEntity(), event.getNewDamage(), mark);
    }

    @Inject(method = "onEntityHurt(Lnet/neoforged/neoforge/event/entity/living/LivingDamageEvent$Post;)V",
            at = @At("RETURN"), require = 0)
    private static void cs2fairplay$afterPost(LivingDamageEvent.Post event, CallbackInfo callback,
                                            @Share("mark") LocalRef<RoundBloodDecals.Mark> mark) {
        RoundBloodDecals.after(mark.get());
    }

    @Unique
    private static void cs2fairplay$capture(LivingEntity injured, float damage,
                                           LocalRef<RoundBloodDecals.Mark> mark) {
        if (damage > 3f && injured instanceof ServerPlayer player) {
            mark.set(RoundBloodDecals.before(player));
        }
    }
}
