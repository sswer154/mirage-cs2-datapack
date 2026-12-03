package com.sandrone.cs2fairplay;

import net.minecraft.client.resources.sounds.EntityBoundSoundInstance;
import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.client.sounds.WeighedSoundEvents;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;

/** Keeps the usual spatial audio and replaces the attenuation distance of the selected sample. */
public final class FootstepSound extends EntityBoundSoundInstance {
    private final FootstepWire.Kind kind;

    public FootstepSound(SoundEvent event, float volume, float pitch, Entity entity, long seed, FootstepWire.Kind kind) {
        super(event, SoundSource.PLAYERS, volume, pitch, entity, seed);
        this.kind = kind;
    }

    @Override
    public WeighedSoundEvents resolve(SoundManager manager) {
        var resolved = super.resolve(manager);
        int distance = FootstepWire.localDistance(kind);
        if (sound != SoundManager.EMPTY_SOUND && sound.getAttenuationDistance() != distance) {
            sound = new Sound(sound.getLocation(), sound.getVolume(), sound.getPitch(), sound.getWeight(),
                    sound.getType(), sound.shouldStream(), sound.shouldPreload(), distance);
        }
        return resolved;
    }
}
