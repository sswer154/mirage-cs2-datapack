package com.sandrone.cs2grenade;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.Event;

public final class FlashAppliedEvent extends Event {
    private final ServerPlayer thrower;
    private final ServerPlayer target;
    private final ResourceLocation grenadeId;
    private final int durationTicks;

    FlashAppliedEvent(ServerPlayer thrower, ServerPlayer target, ResourceLocation grenadeId, int durationTicks) {
        this.thrower = thrower;
        this.target = target;
        this.grenadeId = grenadeId;
        this.durationTicks = durationTicks;
    }

    public ServerPlayer thrower() { return thrower; }
    public ServerPlayer target() { return target; }
    public ResourceLocation grenadeId() { return grenadeId; }
    public int durationTicks() { return durationTicks; }
}
