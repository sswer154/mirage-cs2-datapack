package com.sandrone.cs2ai;

import java.util.Comparator;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.pathfinder.PathFinder;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.level.pathfinder.PathfindingContext;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

final class BotNavigation {
    private BotNavigation() {}

    // null delegates ordinary terrain to the vanilla evaluator. Vanilla DOOR_OPEN
    // alone loses the distinction between a hand-openable door and an iron one.
    static PathType doorType(BlockState state, boolean gate, boolean canOpen) {
        if (gate) return PathType.BLOCKED;
        if (!(state.getBlock() instanceof DoorBlock)) return null;
        if (!RaidDoors.handOpenable(state)) return PathType.BLOCKED;
        if (state.getValue(DoorBlock.OPEN)) return PathType.DOOR_OPEN;
        return canOpen ? PathType.WALKABLE_DOOR : PathType.BLOCKED;
    }

    static PathType doorType(Level level, BlockPos pos, BlockState state, boolean canOpen) {
        boolean gate = RaidLoop.isGateBlock(level, pos);
        if (!gate && RaidDoors.handOpenable(state)) {
            gate = RaidLoop.reservedDoor(level, RaidDoors.lowerPos(pos, state));
        }
        return doorType(state, gate, canOpen);
    }

    // Short combat strafes and early waypoint advances can bypass the node evaluator.
    private static boolean blockedDoor(Level level, BlockPos pos) {
        return doorType(level, pos, level.getBlockState(pos), true) == PathType.BLOCKED;
    }

    static boolean arrived(Vec3 feet, Vec3 goal, double horizontalSqr) {
        double dx = feet.x - goal.x;
        double dz = feet.z - goal.z;
        return dx * dx + dz * dz <= horizontalSqr && Math.abs(feet.y - goal.y) <= .55;
    }

    static boolean canAdvance(double dx, double dy, double dz, boolean last, boolean clearAhead) {
        if (dy > .55) return false;
        double radius = last ? .55 : clearAhead ? .68 : .16;
        return dx <= radius && dz <= radius;
    }

    static final class Ground extends GroundPathNavigation {
        private boolean lowClearance;

        private final boolean measuring;

        Ground(Mob mob, Level level) {
            this(mob, level, false);
        }

        private Ground(Mob mob, Level level, boolean measuring) {
            super(mob, level);
            this.measuring = measuring;
        }

        static Path supportPath(Mob from, BlockPos destination) {
            var probe = new Ground(from, from.level(), true);
            probe.setCanOpenDoors(true);
            return probe.createPath(destination, 1);
        }

        @Override
        protected boolean canUpdatePath() {
            // Newly placed bots have not had a physics tick to set onGround yet.
            return super.canUpdatePath() || (measuring && hasFooting(level, mob.position()));
        }

        @Override
        protected PathFinder createPathFinder(int limit) {
            nodeEvaluator = new WalkNodeEvaluator() {
                private final BlockPos.MutableBlockPos probe = new BlockPos.MutableBlockPos();

                @Override
                public void prepare(PathNavigationRegion region, Mob mob) {
                    super.prepare(region, mob);
                    // Path planning must not change the entity's live collision box.
                    entityHeight = lowClearance ? 1 : 2;
                }

                @Override
                public PathType getPathTypeOfMob(PathfindingContext context, int x, int y, int z, Mob mob) {
                    // Zone bounds describe feet, not the headroom sampled by getPathTypeWithinMobBB.
                    if (mob instanceof TrainingBot unit && unit.mode == TrainingBot.Mode.EXPEDITION
                            && !unit.brain.insideRaidNode(x, y, z)) return PathType.BLOCKED;
                    return super.getPathTypeOfMob(context, x, y, z, mob);
                }

                @Override
                public PathType getPathType(PathfindingContext context, int x, int y, int z) {
                    probe.set(x, y, z);
                    PathType door = doorType(Ground.this.level, probe, context.getBlockState(probe),
                            canOpenDoors() && canPassDoors());
                    return door == null ? super.getPathType(context, x, y, z) : door;
                }
            };
            nodeEvaluator.setCanPassDoors(true);
            return new PathFinder(nodeEvaluator, limit);
        }

        @Override
        protected void followThePath() {
            Vec3 mobPos = getTempMobPos();
            maxDistanceToWaypoint = mob.getBbWidth() > 0.75F ? mob.getBbWidth() / 2.0F : 0.75F - mob.getBbWidth() / 2.0F;
            BlockPos next = path.getNextNodePos();
            double half = ((int) (mob.getBbWidth() + 1)) / 2.0;
            double dx = Math.abs(mob.getX() - (next.getX() + half));
            boolean expedition = mob instanceof TrainingBot bot && bot.mode == TrainingBot.Mode.EXPEDITION;
            // Use the same landing height as PathNavigation.tick / MoveControl, including lower slabs.
            double height = expedition ? getGroundY(Vec3.atBottomCenterOf(next)) : next.getY();
            double dy = Math.abs(mob.getY() - height);
            double dz = Math.abs(mob.getZ() - (next.getZ() + half));
            boolean hasFollowing = path.getNextNodeIndex() + 1 < path.getNodeCount();
            if (expedition) {
                // Do not skip the ascent/descent node while still on the previous deck. The vanilla
                // move controller must retain the node long enough to jump or walk over the edge.
                boolean skip = false;
                if (hasFollowing && dx <= .68 && dz <= .68 && dy <= .55) {
                    var after = Vec3.atBottomCenterOf(path.getNodePos(path.getNextNodeIndex() + 1));
                    double afterY = getGroundY(after);
                    skip = Math.abs(afterY - height) <= .55
                            && segmentClear(mob.position(), new Vec3(after.x, afterY, after.z));
                }
                if (canAdvance(dx, dy, dz, !hasFollowing, skip)) path.advance();
            } else if (!hasFollowing) {
                if (dx <= 0.55 && dz <= 0.55 && dy < 1.25) {
                    path.advance();
                }
            } else {
                // Only advance early when the direct sweep to the following node clears door frames and wall corners.
                Vec3 after = Vec3.atBottomCenterOf(path.getNodePos(path.getNextNodeIndex() + 1));
                boolean centered = dx <= 0.16 && dz <= 0.16 && dy < 1.0;
                boolean withinReach = dx <= 0.68 && dz <= 0.68 && dy < 1.25;
                if (centered || (withinReach && segmentClear(mob.position(), after))) {
                    path.advance();
                }
            }
            doStuckDetection(mobPos);
        }

        private boolean segmentClear(Vec3 from, Vec3 to) {
            if (!(level instanceof ServerLevel serverLevel)) return true;
            var dimensions = mob.getDimensions(mob.getPose());
            double dy = to.y - from.y;
            boolean flat = Math.abs(dy) <= 0.05;
            for (int step = 1; step <= 5; step++) {
                double t = step / 5.0;
                double x = from.x + (to.x - from.x) * t;
                double z = from.z + (to.z - from.z) * t;
                if (flat) {
                    if (!boxClear(serverLevel, dimensions, x, from.y, z)) return false;
                } else if (dy > 0) {
                    double primaryY = t < 0.45 ? from.y : to.y;
                    boolean ok = boxClear(serverLevel, dimensions, x, primaryY, z);
                    if (!ok && dy <= 1.05 && t >= 0.35 && t <= 0.65) {
                        ok = boxClear(serverLevel, dimensions, x, to.y, z);
                    }
                    if (!ok) return false;
                } else {
                    double primaryY = t > 0.55 ? to.y : from.y;
                    if (!boxClear(serverLevel, dimensions, x, primaryY, z)) return false;
                }
            }
            return true;
        }

        private boolean boxClear(ServerLevel serverLevel, net.minecraft.world.entity.EntityDimensions dimensions,
                                 double x, double y, double z) {
            BlockPos pos = BlockPos.containing(x, y, z);
            if (!serverLevel.hasChunkAt(pos) || blockedDoor(serverLevel, pos)) return false;
            if (mob instanceof TrainingBot unit && unit.mode == TrainingBot.Mode.EXPEDITION
                    && !unit.brain.insideRaidNode(pos.getX(), pos.getY(), pos.getZ())) return false;
            if (doorType(serverLevel, pos, serverLevel.getBlockState(pos), false) == PathType.BLOCKED) return false;
            var box = dimensions.makeBoundingBox(x, y, z).deflate(0.01, 0.0, 0.01);
            return serverLevel.getWorldBorder().isWithinBounds(box)
                    && !serverLevel.getBlockCollisions(mob, box).iterator().hasNext();
        }

        Path compactPath(BlockPos target) {
            lowClearance = true;
            try {
                return createPath(target, 0);
            } finally {
                lowClearance = false;
            }
        }
    }

    static boolean clears(TrainingBot bot, Pose pose, Vec3 feet) {
        var level = (ServerLevel) bot.level();
        var box = bot.getDimensions(pose).makeBoundingBox(feet);
        var pos = BlockPos.containing(feet);
        return level.hasChunkAt(pos) && !blockedDoor(level, pos) && level.getWorldBorder().isWithinBounds(box)
                && !level.getBlockCollisions(bot, box).iterator().hasNext();
    }

    static Pose clearance(TrainingBot bot, Vec3 feet) {
        if (clears(bot, Pose.STANDING, feet)) return Pose.STANDING;
        if (clears(bot, Pose.CROUCHING, feet)) return Pose.CROUCHING;
        if (clears(bot, Pose.SWIMMING, feet)) return Pose.SWIMMING;
        return null;
    }

    static boolean fireDanger(ServerLevel level, Vec3 point) {
        var block = BlockPos.containing(point);
        return level.hasChunkAt(block) && (level.getBlockState(block).is(net.minecraft.tags.BlockTags.FIRE)
                || com.sandrone.cs2grenade.GrenadeManager.botFireAt(level, point));
    }

    static boolean fireSafePath(ServerLevel level, Vec3 start, net.minecraft.world.level.pathfinder.Path path) {
        if (path.getNodeCount() == 0) return false;
        if (fireDanger(level, start)) {
            // A bot already inside needs a path that ends outside, even if it crosses
            // more than one disconnected patch while getting out.
            return !fireDanger(level, Vec3.atBottomCenterOf(path.getEndNode().asBlockPos()));
        }
        for (int i = path.getNextNodeIndex(); i < path.getNodeCount(); i++) {
            if (fireDanger(level, Vec3.atBottomCenterOf(path.getNode(i).asBlockPos()))) return false;
        }
        return true;
    }

    static boolean roamSafePath(Predicate<Vec3> excluded, Vec3 start, Path path, boolean requireExit) {
        if (path == null || path.getNodeCount() == 0) return false;
        boolean outside = !excluded.test(start);
        int from = Math.max(0, path.getNextNodeIndex());
        for (int i = from; i < path.getNodeCount(); i++) {
            boolean blocked = excluded.test(Vec3.atBottomCenterOf(path.getNode(i).asBlockPos()));
            if (outside && blocked) return false;
            if (!blocked) outside = true;
        }
        return !requireExit || !excluded.test(Vec3.atBottomCenterOf(path.getEndNode().asBlockPos()));
    }

    static boolean standable(TrainingBot bot, Vec3 point) {
        var level = (ServerLevel) bot.level();
        return supported(level, point) && level.noCollision(bot, bot.getBoundingBox().move(point.subtract(bot.position())));
    }

    static boolean blockStandable(TrainingBot bot, Vec3 point) {
        var level = (ServerLevel) bot.level();
        return supported(level, point) && clears(bot, Pose.STANDING, point);
    }

    private static boolean supported(ServerLevel level, Vec3 point) {
        var feet = BlockPos.containing(point);
        return level.hasChunkAt(feet) && level.getWorldBorder().isWithinBounds(feet)
                && doorType(level, feet, level.getBlockState(feet), true) != PathType.BLOCKED
                && level.getFluidState(feet).isEmpty() && hasFooting(level, point);
    }

    static boolean hasFooting(BlockGetter level, Vec3 point) {
        // The lower half of a stair/slab can share the bot's feet block. Test the exact shape
        // under its 0.6-wide footprint rather than assuming the block below has a solid top.
        var floor = BlockPos.containing(point.x, point.y - 1.0e-4, point.z);
        var state = level.getBlockState(floor);
        if (!(state.getBlock() instanceof StairBlock || state.getBlock() instanceof SlabBlock)) {
            // Explicit spawns and authored points can carry a small offset above a solid deck.
            var below = BlockPos.containing(point).below();
            return level.getBlockState(below).isFaceSturdy(level, below, Direction.UP);
        }
        double x = point.x - floor.getX(), y = point.y - floor.getY(), z = point.z - floor.getZ();
        for (var box : state.getCollisionShape(level, floor).toAabbs()) {
            if (Math.abs(box.maxY - y) < .001 && box.maxX > x - .3 && box.minX < x + .3
                    && box.maxZ > z - .3 && box.minZ < z + .3) return true;
        }
        return false;
    }

    /** Probe a bounded side-step column. The caller still requires a complete, fire-safe path. */
    static Vec3 detourLanding(Vec3 desired, Predicate<Vec3> acceptable) {
        for (double dy : new double[]{0, .5, -.5, 1, -1, -1.5, -2}) {
            Vec3 point = desired.add(0, dy, 0);
            if (acceptable.test(point)) return point;
        }
        return null;
    }

    static boolean hasSpawnGround(TrainingBot bot, Vec3 requested) {
        var level = (ServerLevel) bot.level();
        Predicate<Vec3> fits = point -> supported(level, point)
                && level.getWorldBorder().isWithinBounds(bot.getBoundingBox().move(point.subtract(bot.position())))
                && !level.getBlockCollisions(bot, bot.getBoundingBox().move(point.subtract(bot.position()))).iterator().hasNext();
        return fits.test(requested) || nearby(requested, fits) != null;
    }

    private static boolean vacant(TrainingBot bot, Vec3 point) {
        return standable(bot, point) && bot.level().getEntitiesOfClass(
                LivingEntity.class, bot.getBoundingBox().move(point.subtract(bot.position())).inflate(.01),
                entity -> entity != bot && entity.isAlive() && !entity.isSpectator()).isEmpty();
    }

    static Vec3 spawnPosition(TrainingBot bot, Vec3 requested) {
        return vacant(bot, requested) ? requested : nearby(requested, p -> vacant(bot, p));
    }

    static Vec3 bendSpawn(TrainingBot bot, Vec3 requested, AABB bounds) {
        if (vacant(bot, requested)) return requested;
        return bendFallback(requested, bounds, p -> blockStandable(bot, p), p -> vacant(bot, p));
    }

    // Only walk cardinal edges on the same deck. A radial search can cross a bulkhead or take a stair.
    static Vec3 bendFallback(Vec3 requested, AABB bounds, Predicate<Vec3> passable, Predicate<Vec3> free) {
        var origin = BlockPos.containing(requested);
        var queue = new java.util.ArrayDeque<BlockPos>();
        var seen = new java.util.HashSet<BlockPos>();
        queue.add(origin);
        seen.add(origin);
        while (!queue.isEmpty()) {
            var here = queue.removeFirst();
            for (var dir : Direction.Plane.HORIZONTAL) {
                var next = here.relative(dir);
                if (!seen.add(next)) continue;
                var point = Vec3.atBottomCenterOf(next);
                if (point.distanceToSqr(requested) > 6.25 || !bounds.contains(point) || !passable.test(point)) continue;
                if (free.test(point)) return point;
                queue.addLast(next);
            }
        }
        return null;
    }

    static Vec3 nearby(Vec3 point, Predicate<Vec3> allowed) {
        var centre = BlockPos.containing(point);
        return BlockPos.betweenClosedStream(centre.offset(-2, -1, -2), centre.offset(2, 1, 2))
                .map(Vec3::atBottomCenterOf)
                .filter(candidate -> candidate.distanceToSqr(point) <= 6.25)
                .sorted(Comparator.comparingDouble(candidate -> candidate.distanceToSqr(point)))
                .filter(allowed).findFirst().orElse(null);
    }
}
