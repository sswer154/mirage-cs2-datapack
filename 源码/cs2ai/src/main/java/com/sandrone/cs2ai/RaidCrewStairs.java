package com.sandrone.cs2ai;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** V3 crew stairwell. Spawn, patrol and zone-enter events stay on the upper deck. */
record RaidCrewStairs(AABB flight, AABB landing, Vec3 post, boolean eastTop) {
    static RaidCrewStairs at(BlockGetter level, BlockPos offset, AABB zone, int slot) {
        if (offset == null || !zone.equals(AABB.encapsulatingFullBlocks(
                offset.offset(-21, 96, 32), offset.offset(21, 99, 78)))) return null;
        // The rebuilt ship climbs east over eight half steps. On the original ship
        // the top is west, behind the railing of the rebuilt one. Check both ends
        // in several lanes before changing the authorized lower landing.
        int reversed = 0;
        for (int z = 65; z <= 67; z++) {
            if (lowerSlab(level, offset.offset(-3, 92, z)) && lowerSlab(level, offset.offset(3, 95, z))) reversed++;
        }
        if (reversed >= 2) {
            var flight = AABB.encapsulatingFullBlocks(offset.offset(-4, 92, 65), offset.offset(4, 95, 67));
            var landing = AABB.encapsulatingFullBlocks(offset.offset(-8, 92, 63), offset.offset(-4, 93, 68));
            var post = Vec3.atBottomCenterOf(offset.offset(6 + slot / 3, 96, 65 + slot % 3));
            return new RaidCrewStairs(flight, landing, post, true);
        }
        // Original west-facing staircase.
        var flight = AABB.encapsulatingFullBlocks(offset.offset(-4, 92, 65), offset.offset(7, 95, 67));
        var landing = AABB.encapsulatingFullBlocks(offset.offset(1, 92, 63), offset.offset(7, 93, 68));
        // Leave more than the navigation arrival tolerance from the top half-slab.
        // Otherwise returning bots stop a half block below the deck.
        var post = Vec3.atBottomCenterOf(offset.offset(-6 - slot / 3 * 2, 96, 65 + slot % 3));
        return new RaidCrewStairs(flight, landing, post, false);
    }

    private static boolean lowerSlab(BlockGetter level, BlockPos pos) {
        var state = level.getBlockState(pos);
        return state.getBlock() instanceof SlabBlock && state.getValue(SlabBlock.TYPE) == SlabType.BOTTOM;
    }

    boolean contains(double x, double y, double z) {
        return flight.contains(x, y, z) || landing.contains(x, y, z);
    }

    boolean contains(Vec3 p) {
        return p != null && contains(p.x, p.y, p.z);
    }

    // Brake before the top lip, including patrols crossing the corridor behind the railing.
    boolean slowApproach(Vec3 feet) {
        return feet.y < flight.maxY || feet.x >= flight.minX - (eastTop ? 1 : 2.5)
                && feet.x <= flight.maxX + (eastTop ? 2.5 : 1)
                && feet.z >= flight.minZ - 1.5 && feet.z <= flight.maxZ + 1.5;
    }

    boolean pursue(boolean opened, boolean awake, RaidPairs.Duty duty, Vec3 evidence) {
        return opened && awake && duty == RaidPairs.Duty.SEARCH && contains(evidence);
    }

    // Pick separate upper approaches before committing to a lane. Once on the stairs,
    // keep the actual observation, never the projection through the railing above it.
    Vec3 waypoint(Vec3 feet, Vec3 goal) {
        if (!contains(goal) || feet.y < post.y || feet.distanceToSqr(post) < 3) return goal;
        boolean committed = eastTop ? feet.x <= post.x + 1 && feet.x >= flight.maxX - 2
                : feet.x >= post.x - 1 && feet.x <= flight.minX + 2;
        if (committed && feet.z >= flight.minZ - .75 && feet.z < flight.maxZ + .75) return goal;
        return post;
    }
}
