package com.sandrone.cs2fairplay.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;

/** Keep NEB's release, tick and early flush from consuming the same FIFO concurrently. */
@Pseudo
@Mixin(targets = "cn.ussshenzhou.notenoughbandwidth.network.aggressive.AggressiveBuffer", remap = false)
abstract class NebBufferFlushMixin {
    @WrapMethod(method = "flush()V", require = 0)
    private void cs2fairplay$orderedFlush(Operation<Void> original) {
        synchronized (this) {
            original.call();
        }
    }
}
