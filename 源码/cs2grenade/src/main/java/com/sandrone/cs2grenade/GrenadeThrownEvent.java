package com.sandrone.cs2grenade;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.Event;

/** Fired once on the server for a successfully launched grenade. */
public final class GrenadeThrownEvent extends Event {
    private final ServerPlayer player;
    private final ResourceLocation grenadeId;
    private final boolean flash;

    GrenadeThrownEvent(ServerPlayer player, ResourceLocation grenadeId, boolean flash) {
        this.player = player;
        this.grenadeId = grenadeId;
        this.flash = flash;
    }

    public ServerPlayer player() {
        return player;
    }

    public ResourceLocation grenadeId() {
        return grenadeId;
    }

    public boolean isFlash() {
        return flash;
    }
}
