package com.sandrone.cs2fairplay.mixin;

import com.sandrone.cs2fairplay.FootstepWire;
import com.sandrone.cs2fairplay.ServerFootsteps;
import com.sandrone.cs2fairplay.SilentWalk;
import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.monster.Vindicator;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Entity.class)
abstract class PlayerStepSoundMixin {
    @Inject(method = {"walkingStepSound", "playStepSound"}, at = @At("HEAD"), cancellable = true)
    private void cs2fairplay$useMatchStepSound(BlockPos pos, BlockState state, CallbackInfo callback) {
        if (cs2fairplay$useCustomSteps()) callback.cancel();
    }

    @Inject(method = {"playCombinationStepSounds", "playMuffledStepSound"}, at = @At("HEAD"), cancellable = true)
    private void cs2fairplay$useMatchLayeredSteps(CallbackInfo callback) {
        if (cs2fairplay$useCustomSteps()) callback.cancel();
    }

    @Redirect(method = {"playStepSound", "playMuffledStepSound"},
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;playSound(Lnet/minecraft/sounds/SoundEvent;FF)V"))
    private void cs2fairplay$filterBotFallback(Entity source, SoundEvent sound, float volume, float pitch) {
        if (!ServerFootsteps.playVanillaBotStep(source, sound, volume, pitch)) source.playSound(sound, volume, pitch);
    }

    @Unique
    private boolean cs2fairplay$useCustomSteps() {
        // No vanilla fallback when the optional custom audio module is absent.
        if ((Object) this instanceof Player player && SilentWalk.active(player)) return true;
        if ((Object) this instanceof Vindicator bot && SilentWalk.active(bot)) return true;
        if ((Object) this instanceof ServerPlayer player) return ServerFootsteps.customSource(player);
        Entity entity = (Entity) (Object) this;
        if (entity instanceof Zombie) {
            return entity.level().isClientSide()
                    ? FootstepWire.permits(entity.level().dimension().location(), entity.getId())
                    : ServerFootsteps.replacesChallengeSteps(entity);
        }
        return entity.level().isClientSide() && (entity instanceof Player || entity instanceof Vindicator)
                && FootstepWire.permits(entity.level().dimension().location(), entity.getId());
    }
}
