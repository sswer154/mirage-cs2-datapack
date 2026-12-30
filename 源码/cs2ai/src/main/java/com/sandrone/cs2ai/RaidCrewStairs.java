package com.sandrone.cs2ai;

import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** V3 crew stairwell. Spawn, patrol and zone-enter events stay on the upper deck. */
record RaidCrewStairs(AABB flight, AABB landing, Vec3 post) {
    static RaidCrewStairs at(BlockPos offset, AABB zone, int slot) {
        if (offset == null || !zone.equals(AABB.encapsulatingFullBlocks(
                offset.offset(-21, 96, 32), offset.offset(21, 99, 78)))) return null;
        // Three lanes. Leave room for both the original steps and the longer half-slab run.
        var flight = AABB.encapsulatingFullBlocks(offset.offset(-4, 92, 65), offset.offset(7, 95, 67));
        var landing = AABB.encapsulatingFullBlocks(offset.offset(1, 92, 63), offset.offset(7, 93, 68));
        // Leave more than the navigation arrival tolerance from the top half-slab.
        // Otherwise returning bots stop a half block below the deck.
        var post = Vec3.atBottomCenterOf(offset.offset(-6 - slot / 3 * 2, 96, 65 + slot % 3));
        return new RaidCrewStairs(flight, landing, post);
    }

    boolean contains(double x, double y, double z) {
        return flight.contains(x, y, z) || landing.contains(x, y, z);
    }

    boolean contains(Vec3 p) {
        return p != null && contains(p.x, p.y, p.z);
    }

    // Brake before the top lip, including patrols crossing the corridor behind the railing.
    boolean slowApproach(Vec3 feet) {
        return feet.y < flight.maxY || feet.x >= flight.minX - 2.5 && feet.x <= flight.maxX + 1
                && feet.z >= flight.minZ - 1.5 && feet.z <= flight.maxZ + 1.5;
    }

    boolean pursue(boolean opened, boolean awake, RaidPairs.Duty duty, Vec3 evidence) {
        return opened && awake && duty == RaidPairs.Duty.SEARCH && contains(evidence);
    }

    // Pick separate upper approaches before committing to a lane. Once on the stairs,
    // keep the actual observation, never the projection through the railing above it.
    Vec3 waypoint(Vec3 feet, Vec3 goal) {
        if (!contains(goal) || feet.y < post.y || feet.distanceToSqr(post) < 3
                || feet.x >= post.x - 1 && feet.x <= flight.minX + 2
                && feet.z >= flight.minZ - .75 && feet.z < flight.maxZ + .75) return goal;
        return post;
    }
}
