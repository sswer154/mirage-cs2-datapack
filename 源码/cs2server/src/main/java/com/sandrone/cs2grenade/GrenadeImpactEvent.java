package com.sandrone.cs2grenade;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.Event;

/** A server-side grenade collision loud enough to play a sound. */
public final class GrenadeImpactEvent extends Event {
    public final ServerLevel level;
    public final LivingEntity thrower;
    public final Vec3 position;
    public final boolean heavy;

    public GrenadeImpactEvent(ServerLevel level, LivingEntity thrower, Vec3 position, boolean heavy) {
        this.level = level;
        this.thrower = thrower;
        this.position = position;
        this.heavy = heavy;
    }
}
