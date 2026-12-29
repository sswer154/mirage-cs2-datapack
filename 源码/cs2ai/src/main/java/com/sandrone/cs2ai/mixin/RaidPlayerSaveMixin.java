package com.sandrone.cs2ai.mixin;

import com.sandrone.cs2ai.RaidReturn;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Use the normal single-player save path, including the platform's save events. */
@Mixin(PlayerList.class)
public abstract class RaidPlayerSaveMixin implements RaidReturn.Saver {
    @Shadow protected abstract void save(ServerPlayer player);

    @Override public void cs2ai$saveReturningPlayer(ServerPlayer player) {
        save(player);
    }

    @Inject(method = "save", at = @At("HEAD"))
    private void cs2ai$rememberMenu(ServerPlayer player, CallbackInfo ci) {
        RaidReturn.beforeSave(player);
    }
}
