package com.sandrone.cs2ai.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.gen.Accessor;

@Pseudo
@Mixin(targets = "com.sandrone.cs2grenade.GrenadeAudioConfig$Profile", remap = false)
public interface GrenadeProfileAccess {
    @Accessor("range") float cs2ai$range();
    @Accessor("gain") float cs2ai$gain();
}
