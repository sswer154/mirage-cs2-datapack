package com.sandrone.cs2fairplay.mixin;

import com.sandrone.cs2fairplay.Cs2FairPlay;
import com.sandrone.cs2fairplay.FairPlayClient;
import com.sandrone.cs2fairplay.TaCZClientBoltState;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.Util;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "com.tacz.guns.client.gameplay.LocalPlayerBolt", remap = false)
abstract class TaCZBoltRecoveryMixin {
    @Shadow @Final private LocalPlayer player;
    @Unique private ItemStack cs2fairplay$pendingBoltGun = ItemStack.EMPTY;
    @Unique private long cs2fairplay$unacknowledgedSince;
    @Unique private boolean cs2fairplay$retriedBolt;

    @Inject(method = "tickAutoBolt", at = @At("HEAD"), require = 0)
    private void cs2fairplay$recoverUnacknowledgedBolt(CallbackInfo ci) {
        if (!FairPlayClient.logsTaCZRecovery() || cs2fairplay$retriedBolt) return;
        try {
            var holder = TaCZClientBoltState.HOLDER.invoke(player);
            if (!TaCZClientBoltState.BOLTING.getBoolean(holder)
                    || TaCZClientBoltState.STATE_LOCK.getBoolean(holder)
                    || (boolean) TaCZClientBoltState.SERVER_BOLTING.invoke(player)) {
                cs2fairplay$pendingBoltGun = ItemStack.EMPTY;
                return;
            }

            var held = player.getMainHandItem();
            long now = Util.getMillis();
            if (cs2fairplay$pendingBoltGun != held) {
                cs2fairplay$pendingBoltGun = held;
                cs2fairplay$unacknowledgedSince = now;
                return;
            }
            // TaCZ has released its state lock, but the server never acknowledged this attempt.
            // Clear only the local pending flag so the native auto-bolt can retry once.
            if (!held.isEmpty() && now - cs2fairplay$unacknowledgedSince >= 750) {
                cs2fairplay$retriedBolt = true;
                TaCZClientBoltState.BOLTING.setBoolean(holder, false);
                Cs2FairPlay.LOGGER.debug("[shoot-recovery] Retrying unacknowledged TaCZ bolt");
            }
        } catch (ReflectiveOperationException | LinkageError error) {
            cs2fairplay$retriedBolt = true;
            Cs2FairPlay.LOGGER.debug("TaCZ bolt recovery unavailable", error);
        }
    }
}
