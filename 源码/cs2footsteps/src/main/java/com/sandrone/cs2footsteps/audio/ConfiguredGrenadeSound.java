package com.sandrone.cs2footsteps.audio;

import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;

public final class ConfiguredGrenadeSound extends SimpleSoundInstance {
    public final long seed;
    public final float range;
    public final float near;
    public final float far;
    public final float nearTransition;
    public final float farTransition;
    public final boolean stone;

    public ConfiguredGrenadeSound(ResourceLocation event, Vec3 position, float volume, float pitch, long seed,
                                  float range, float near, float far, float nearTransition, float farTransition, boolean stone) {
        super(event, SoundSource.PLAYERS, volume, pitch, RandomSource.create(seed), false, 0, Attenuation.NONE,
                position.x, position.y, position.z, false);
        this.seed = seed;
        this.range = range;
        this.near = near;
        this.far = far;
        this.nearTransition = nearTransition;
        this.farTransition = farTransition;
        this.stone = stone;
    }
}
