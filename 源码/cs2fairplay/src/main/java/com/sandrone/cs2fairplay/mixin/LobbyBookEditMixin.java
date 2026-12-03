package com.sandrone.cs2fairplay.mixin;

import com.sandrone.cs2fairplay.LobbyBookClient;
import net.minecraft.client.gui.screens.inventory.BookEditScreen;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

@Mixin(BookEditScreen.class)
abstract class LobbyBookEditMixin {
    @Shadow @Final private List<String> pages;

    @Inject(method = "saveChanges", at = @At("HEAD"), cancellable = true)
    private void cs2fairplay$saveLobbyPreset(boolean signing, CallbackInfo callback) {
        if (LobbyBookClient.finish((BookEditScreen) (Object) this, pages)) callback.cancel();
    }
}
