package com.sandrone.cs2ai;

import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Choose a real waypoint only when a player can keep the unit active.
 * A signal may be many chunks away from the original staging point.
 */
record TerminalDeployment(BlockPos at, List<BlockPos> path) {
    static final int LOAD = 96, RETIRE = 112;

    static boolean pastSector(int sector, int playerSector, double distanceSquared) {
        return playerSector > sector && distanceSquared > 48 * 48;
    }

    static boolean nearby(BlockPos at, List<BlockPos> players, int radius) {
        return players.stream().anyMatch(p -> p.distSqr(at) <= radius * radius);
    }

    // Treat a 120-degree cone as the close foreground. Only raycast to
    // candidates already ticking and close enough to be seen popping in.
    static boolean foreground(Vec3 direction, Vec3 look) {
        double distance = direction.lengthSqr();
        double forward = direction.dot(look);
        return distance <= 24 * 24 && forward > 0 && 4 * forward * forward >= distance;
    }

    static boolean exposed(BlockPos at, ServerPlayer player) {
        var feet = Vec3.atBottomCenterOf(at);
        if (player.distanceToSqr(feet) <= 12 * 12) return true;
        var eye = player.getEyePosition();
        var target = feet.add(0, 1.5, 0);
        return foreground(target.subtract(eye), player.getLookAngle())
                && player.level().clip(new ClipContext(eye, target, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, player)).getType() == HitResult.Type.MISS;
    }

    // The edge of the simulation square can start ticking after the
    // approach road. Give it up to five seconds on the first dispatch,
    // without waiting indefinitely on servers that simulate a smaller area.
    private static final int ASSEMBLY_GRACE = 100;

    private static boolean inSimulation(BlockPos at, List<BlockPos> players, int radius) {
        for (var player : players) if (chunks(at, player) <= radius) return true;
        return false;
    }

    private static int chunks(BlockPos a, BlockPos b) {
        return Math.max(Math.abs((a.getX() >> 4) - (b.getX() >> 4)), Math.abs((a.getZ() >> 4) - (b.getZ() >> 4)));
    }

    // A retreating teammate can briefly tick a distant chunk, then
    // leave it before the column moves, consuming the slot's only return.
    // Prefer the player holding the pump, regardless of party order.
    private static BlockPos pumpAnchor(List<BlockPos> players, BlockPos end) {
        BlockPos best = null;
        for (var p : players) {
            if (p.distSqr(end) <= 26 * 26 && (best == null || p.distSqr(end) < best.distSqr(end))) best = p;
        }
        return best;
    }

    private static boolean stable(BlockPos point, BlockPos anchor, int simulationDistance) {
        if (anchor == null) return true;
        // Leave a one-chunk margin where possible. With a very small
        // simulation radius the 26-block exclusion also needs room.
        int radius = simulationDistance >= 4 ? simulationDistance - 1 : simulationDistance;
        return point.distSqr(anchor) <= 82 * 82 && (radius <= 0 || chunks(point, anchor) <= radius);
    }

    static TerminalDeployment choose(TerminalSite.Group group, int index, List<BlockPos> players,
                                     boolean moving, Set<BlockPos> taken) {
        return choose(group, index, players, moving, taken, p -> true, 0, false);
    }

    static TerminalDeployment choose(TerminalSite.Group group, int index, List<BlockPos> players,
                                     boolean moving, Set<BlockPos> taken, Predicate<BlockPos> ticking,
                                     int simulationDistance, boolean returning) {
        return choose(group, index, players, moving, taken, ticking, simulationDistance, returning, 0);
    }

    static TerminalDeployment choose(TerminalSite.Group group, int index, List<BlockPos> players,
                                     boolean moving, Set<BlockPos> taken, Predicate<BlockPos> ticking,
                                     int simulationDistance, boolean returning, int elapsed) {
        var at = group.spawn().get(index);
        var path = group.paths().get(index);
        boolean pier = group.id().equals("pier");
        boolean armory = group.id().equals("armory") || group.id().equals("armory_east");
        boolean assembling = armory && !returning && simulationDistance > 0 && elapsed < ASSEMBLY_GRACE;
        if (pier && !moving) path = path.subList(0, 1);
        // Never shorten the initial crossing if the tank origin is still active.
        var anchor = returning && group.id().equals("fuel") ? pumpAnchor(players, path.getLast()) : null;
        if (nearby(at, players, LOAD) && !(pier && moving) && stable(at, anchor, simulationDistance)) {
            if (ticking.test(at)) {
                if (nearby(at, players, 4) || !taken.add(at)) return null;
                return new TerminalDeployment(at, path);
            }
            // Inside the simulation area the origin can still be loading.
            // A fallback now would skip the entire wire stair even with a
            // teammate at its foot. Leave the slot pending until it ticks.
            if (inSimulation(at, players, assembling ? simulationDistance : simulationDistance - 1)) return null;
        }
        if (!armory && !group.id().equals("fuel") && !(pier && moving)) return null;
        // The rear assembly yard and the pipe bridge can both fall outside
        // simulation range. Prefer the first ticking point on this fighter's
        // approach, beyond immediate view. Only a pier transfer reverses the
        // search, retaining the same casualty slot at the far berth.
        for (int n = 0; n < path.size() - 1; n++) {
            int i = pier ? path.size() - 2 - n : n;
            var p = path.get(i);
            if (!pier && p.getY() != at.getY()) continue;
            if (!stable(p, anchor, simulationDistance)) continue;
            if (p.getY() != path.get(i + 1).getY() || i > 0 && p.getY() != path.get(i - 1).getY()
                    || !nearby(p, players, 82) || nearby(p, players, 26)
                    || taken.stream().anyMatch(other -> other.distSqr(p) < 9)) continue;
            if (!ticking.test(p)) {
                // With a shorter radius the origin is out of range. Wait for
                // the first eligible post in range, not a later one by A or C.
                if (assembling && inSimulation(p, players, simulationDistance)) return null;
                continue;
            }
            taken.add(p);
            return new TerminalDeployment(p, path.subList(i + 1, path.size()));
        }
        return null;
    }
}
