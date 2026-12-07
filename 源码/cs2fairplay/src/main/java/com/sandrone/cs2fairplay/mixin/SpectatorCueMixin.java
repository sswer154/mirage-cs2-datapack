package com.sandrone.cs2fairplay.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.core.Holder;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ClientPacketListener.class)
abstract class SpectatorCueMixin {
    @WrapOperation(method = "handleSoundEntityEvent", at = @At(value = "INVOKE", target =
            "Lnet/minecraft/client/multiplayer/ClientLevel;playSeededSound(Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/entity/Entity;Lnet/minecraft/core/Holder;Lnet/minecraft/sounds/SoundSource;FFJ)V"))
    private void cs2fairplay$playCueAtListener(ClientLevel level, Player listener, Entity source, Holder<SoundEvent> sound,
                                              SoundSource category, float volume, float pitch, long seed,
                                              Operation<Void> original) {
        var game = Minecraft.getInstance();
        var cue = sound.value().getLocation();
        boolean customCue = cue.getNamespace().equals("cs2")
                && (cue.getPath().equals("c4.planted") || cue.getPath().equals("c4.defused"));
        boolean plantNotice = cue.equals(net.minecraft.sounds.SoundEvents.RESPAWN_ANCHOR_SET_SPAWN.getLocation())
                && category == SoundSource.PLAYERS;
        if (source == game.player && (customCue || plantNotice)) {
            game.getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(sound.value(), pitch, volume));
            return;
        }
        original.call(level, listener, source, sound, category, volume, pitch, seed);
    }
}
