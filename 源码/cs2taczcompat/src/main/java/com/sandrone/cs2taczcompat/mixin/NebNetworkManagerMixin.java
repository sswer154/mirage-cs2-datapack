package com.sandrone.cs2taczcompat.mixin;

import com.sandrone.cs2taczcompat.network.NetworkBypassRegistry;
import com.sandrone.cs2taczcompat.network.adapter.NebAdapter;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Optional adapter for NotEnoughBandwidth 0.3.18+prototype+teacon (#603).
 * Returning false from NetworkManager.onSendPacket bypasses NEB aggregation so Connection.send
 * transmits the packet via the vanilla path.
 */
@Pseudo
@Mixin(targets = NebAdapter.TARGET_CLASS, remap = false)
abstract class NebNetworkManagerMixin {
    @Inject(method = "onSendPacket", at = @At("HEAD"), cancellable = true, require = 0)
    private static void cs2taczcompat$bypassExcludedChannels(Connection connection, Packet<?> packet,
                                                             CallbackInfoReturnable<Boolean> cir) {
        if (NetworkBypassRegistry.shouldBypass(packet)) {
            cir.setReturnValue(false);
        }
    }
}
