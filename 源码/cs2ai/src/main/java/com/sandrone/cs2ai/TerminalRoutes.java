package com.sandrone.cs2ai;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Navigation limits are separate from the firing and perception ranges. */
final class TerminalRoutes {
    private TerminalRoutes() {}

    static boolean authored(String id) {
        return switch (id) {
            case "armory", "armory_east", "screening", "fuel", "north", "sheds", "pier" -> true;
            default -> false;
        };
    }

    static AABB bounds(TerminalSite site, TerminalSite.Group group) {
        return switch (group.id()) {
            case "screening" -> site.bounds(765, 64, 182, 792, 74, 199);
            case "armory", "armory_east" -> site.bounds(707, 64, 202, 793, 74, 299);
            case "fuel" -> site.bounds(258, 63, 139, 426, 77, 276);
            case "north" -> site.bounds(55, 63, 330, 128, 79, 510);
            case "sheds" -> site.bounds(55, 63, 422, 193, 79, 549);
            case "pier" -> site.bounds(67, 63, 554, 290, 74, 660);
            default -> new AABB(group.center()).inflate(Math.max(68, group.radius()), 13,
                    Math.max(68, group.radius()));
        };
    }

    // A squad's target memory can extend through an entrance. Nodes, direct
    // strafes, cover, idle search and emergency movement all use this post.
    record Post(AABB movement, AABB sight, BlockPos pumpGate, Vec3 cover) {
        // The two pump walls move one block west every three or four rows.
        // Test the whole building, including the lower wet floor, without
        // closing the narrow road around its southeast corner.
        private boolean insidePump(double x, double z) {
            if (pumpGate == null) return false;
            int row = (int) Math.floor(z) - pumpGate.getZ();
            if (row < 0 || row > 43) return false;
            long left = pumpGate.getX() - 19L + Math.round((40 - row) * .268);
            return x >= left && x < left + 14;
        }

        // The sloping bank beyond the fence has no return to the road.
        // Its crest runs parallel to the toe (z = 138 + .268x), nine
        // blocks inland. Stop at the west rail of the three-lane bridge.
        private double bank(double x) {
            if (pumpGate == null) return Double.POSITIVE_INFINITY;
            double column = Math.floor(x) - pumpGate.getX() + 267;
            if (column >= 365) return Double.POSITIVE_INFINITY;
            return pumpGate.getZ() - 20 + Math.floor(.268 * column);
        }

        private boolean offRoad(double x, double z) {
            return insidePump(x, z) || z >= bank(x);
        }

        boolean blocks(double x, double y, double z) {
            return !movement.contains(x, y, z) || offRoad(x, z);
        }

        // Navigation validates nodes. A final sprint, side step or shove
        // can still carry feet past the last node, especially on stairs.
        // Clip just the outward component, leaving gravity and sliding intact.
        Vec3 limit(Vec3 feet, Vec3 step) {
            if (step.x == 0 && step.z == 0) return step;
            double dx = edgeStep(feet.x, step.x, movement.minX, movement.maxX);
            double dz = edgeStep(feet.z, step.z, movement.minZ, movement.maxZ);
            if (pumpGate != null && !offRoad(feet.x, feet.z)) {
                if (offRoad(feet.x + dx, feet.z)) dx = 0;
                if (offRoad(feet.x, feet.z + dz) || offRoad(feet.x + dx, feet.z + dz)) dz = 0;
            }
            return dx == step.x && dz == step.z ? step : new Vec3(dx, step.y, dz);
        }

        private static double edgeStep(double from, double step, double min, double max) {
            if (step > 0) return Math.min(step, Math.max(0, max - .31 - from));
            if (step < 0) return Math.max(step, Math.min(0, min + .31 - from));
            return 0;
        }

        // One fox may reach the entrance while its partner is still on
        // the tank stairs. A radio contact there cannot be covered from
        // the far side of the tanks. Finish the approach to the outside
        // post, without using an unseen player's current coordinates.
        boolean approachPump(Vec3 feet, Vec3 report) {
            // The corner still blocks sight six blocks from the post.
            if (pumpGate == null || report == null || RaidInvestigation.arrived(feet, cover)
                    || feet.distanceToSqr(report) <= 4 * 4) return false;
            return insidePump(report.x, report.z)
                    || pumpGate.getBottomCenter().distanceToSqr(report) <= 10 * 10;
        }

        // An investigation can reach the pump before the initial patrol.
        // Rejoin the last stretch only if the next assigned leg is already
        // far behind. The parallel ramps and pipe crossing stay outside it.
        int resumePumpRoute(Vec3 feet, List<Vec3> path, int next) {
            if (pumpGate == null || next >= path.size() || feet.distanceToSqr(path.get(next)) <= 12 * 12
                    || pumpGate.getBottomCenter().distanceToSqr(feet) > 20 * 20) return next;
            // The authored posts are up to six walking steps apart.
            for (int i = path.size() - 1; i > next; i--) {
                var post = path.get(i);
                if (RaidMovement.sameFloor(feet, post) && feet.distanceToSqr(post) <= 4 * 4) return i;
            }
            return next;
        }

        Vec3 pursuit(Vec3 from, Vec3 target) {
            if (target == null || !blocks(target.x, target.y, target.z)) return target;
            if (insidePump(target.x, target.z)) return cover;
            Vec3 edge = RaidCombat.edge(movement, from, target);
            if (insidePump(edge.x, edge.z)) return cover;
            double crest = bank(edge.x);
            return edge.z < crest ? edge : new Vec3(edge.x, edge.y, crest - 1.5);
        }
    }

    static Post post(TerminalSite site, TerminalSite.Group group, BlockPos last) {
        AABB move = bounds(site, group);
        Vec3 cover = last.getBottomCenter();
        return switch (group.id()) {
            case "screening" -> new Post(move, site.bounds(743, 60, 156, 815, 90, 242), null, cover);
            case "fuel" -> new Post(move, move, site.point("pump_gate"), cover);
            default -> null;
        };
    }
}
