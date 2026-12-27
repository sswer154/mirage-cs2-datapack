package com.sandrone.cs2grenade;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.Event;

/** Detonation in the authoritative world, including when no player is flashed. */
public final class FlashDetonatedEvent extends Event {
    private final ServerLevel level;
    private final Vec3 position;
    private final double range;
    private final double holdSeconds;
    private final boolean raid;

    FlashDetonatedEvent(ServerLevel level, Vec3 position, double range, double holdSeconds) {
        this(level, position, range, holdSeconds, false);
    }

    FlashDetonatedEvent(ServerLevel level, Vec3 position, double range, double holdSeconds, boolean raid) {
        this.level = level;
        this.position = position;
        this.range = range;
        this.holdSeconds = holdSeconds;
        this.raid = raid;
    }

    public ServerLevel level() { return level; }
    public Vec3 position() { return position; }
    public double range() { return range; }
    public double holdSeconds() { return holdSeconds; }
    public boolean raid() { return raid; }
}
