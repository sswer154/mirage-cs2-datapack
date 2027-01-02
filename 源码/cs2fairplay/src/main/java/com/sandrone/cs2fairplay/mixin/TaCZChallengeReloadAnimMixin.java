package com.sandrone.cs2fairplay.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import com.sandrone.cs2fairplay.ChallengeGunRules;
import com.sandrone.cs2fairplay.ChallengeGuns;
import com.sandrone.cs2fairplay.SpectatorHands;
import com.tacz.guns.api.client.animation.ObjectAnimation;
import com.tacz.guns.api.client.animation.ObjectAnimationRunner;
import net.minecraft.client.Minecraft;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "com.tacz.guns.api.client.animation.ObjectAnimationRunner", remap = false)
abstract class TaCZChallengeReloadAnimMixin {
    @Shadow(remap = false) @Final private ObjectAnimation animation;
    @Shadow(remap = false) private ObjectAnimationRunner transitionTo;
    @Shadow(remap = false) private long transitionProgressNs;

    @Unique
    private float cs2fairplay$reloadScale() {
        if (SpectatorHands.isRendering()) return 1f;
        var player = Minecraft.getInstance().player;
        if (player == null || player.isSpectator()) return 1f;
        return ChallengeGuns.rules(player).reloadScale();
    }

    @ModifyVariable(method = "updateProgress(J)V", at = @At("HEAD"), argsOnly = true, remap = false, require = 0)
    private long cs2fairplay$scaleReloadProgress(long delta) {
        if (animation != null && ChallengeGunRules.isReloadAnimation(animation.name)) {
            return ChallengeGunRules.scaleAnimationDelta(delta, cs2fairplay$reloadScale());
        }
        return delta;
    }

    @Inject(method = "update(Z)V", at = @At(value = "FIELD",
            target = "Lcom/tacz/guns/api/client/animation/ObjectAnimationRunner;transitionProgressNs:J",
            opcode = Opcodes.PUTFIELD, shift = At.Shift.AFTER), remap = false, require = 0)
    private void cs2fairplay$scaleReloadTransition(boolean blend, CallbackInfo ci, @Local(ordinal = 2) long delta) {
        if (delta <= 0L) return;
        boolean reloadTransition = (animation != null && ChallengeGunRules.isReloadAnimation(animation.name))
                || (transitionTo != null && transitionTo.getAnimation() != null
                        && ChallengeGunRules.isReloadAnimation(transitionTo.getAnimation().name));
        if (reloadTransition) {
            transitionProgressNs += ChallengeGunRules.extraAnimationDelta(delta, cs2fairplay$reloadScale());
        }
    }
}
