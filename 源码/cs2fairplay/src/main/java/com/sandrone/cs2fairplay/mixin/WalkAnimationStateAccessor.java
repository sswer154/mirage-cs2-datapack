package com.sandrone.cs2fairplay.mixin;

import net.minecraft.world.entity.WalkAnimationState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(WalkAnimationState.class)
public interface WalkAnimationStateAccessor {
    @Accessor("speedOld") float cs2fairplay$previousSpeed();
    @Accessor("speedOld") void cs2fairplay$previousSpeed(float speed);
    @Accessor("position") void cs2fairplay$position(float position);
}
