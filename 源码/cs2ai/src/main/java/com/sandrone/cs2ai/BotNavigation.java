package com.sandrone.cs2ai;

import com.sandrone.cs2grenade.GrenadeManager;
import java.util.Comparator;
import java.util.Set;
import java.util.function.Function;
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
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.pathfinder.Node;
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
                private Predicate<Vec3> smoke;

                @Override
                public void prepare(PathNavigationRegion region, Mob mob) {
                    super.prepare(region, mob);
                    // Path planning must not change the entity's live collision box.
                    entityHeight = lowClearance ? 1 : 2;
                    smoke = mob instanceof TrainingBot unit && activeSmoke(unit)
                            ? feet -> smokeDanger((ServerLevel) unit.level(), feet) : null;
                }

                @Override
                public int getNeighbors(Node[] edges, Node from) {
                    int count = super.getNeighbors(edges, from);
                    if (smoke == null || count == 0) return count;
                    // Reject edges while expanding A*, so a longer clear route can still win.
                    // Marking a smoke block as solid would let the evaluator step on top of it.
                    Vec3 start = landing(from.asBlockPos());
                    int keep = 0;
                    for (int i = 0; i < count; i++) {
                        Node next = edges[i];
                        if (smokeStep(smoke, start, landing(next.asBlockPos()))) edges[keep++] = next;
                    }
                    return keep;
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
            return new PathFinder(nodeEvaluator, limit) {
                @Override
                public Path findPath(PathNavigationRegion region, Mob mob, Set<BlockPos> goals, float range,
                                     int accuracy, float multiplier) {
                    // The walk around a smoke-filled deck can exceed FOLLOW_RANGE even when the
                    // target is nearby. Keep the original region, node budget and target radius.
                    if (mob instanceof TrainingBot unit && goals.size() == 1 && activeSmoke(unit)) {
                        var goal = goals.iterator().next().getBottomCenter();
                        range = smokeWalkLimit(p -> smokeDanger((ServerLevel) unit.level(), p),
                                unit.position(), goal, range);
                    }
                    return super.findPath(region, mob, goals, range, accuracy, multiplier);
                }
            };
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
            double height = expedition ? landing(next).y : next.getY();
            double dy = Math.abs(mob.getY() - height);
            double dz = Math.abs(mob.getZ() - (next.getZ() + half));
            boolean hasFollowing = path.getNextNodeIndex() + 1 < path.getNodeCount();
            if (expedition) {
                // Do not skip the ascent/descent node while still on the previous deck. The vanilla
                // move controller must retain the node long enough to jump or walk over the edge.
                boolean skip = false;
                if (hasFollowing && dx <= .68 && dz <= .68 && dy <= .55) {
                    var after = landing(path.getNodePos(path.getNextNodeIndex() + 1));
                    skip = Math.abs(after.y - height) <= .55 && segmentClear(mob.position(), after);
                }
                // Stopping .55 blocks short of the last node can leave the bot just inside the cloud.
                if (canAdvance(dx, dy, dz, !hasFollowing, skip)
                        && (hasFollowing || !smoky((TrainingBot) mob, mob.position()))) path.advance();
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
            if (mob instanceof TrainingBot unit && !smokeStep(unit, from, to)) return false;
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

        private Vec3 landing(BlockPos pos) {
            return BotNavigation.landing(level, pos);
        }

        boolean smokeSafe(Path path) {
            if (!(mob instanceof TrainingBot unit) || !activeSmoke(unit)) return true;
            return smokeSafePath(p -> smokeDanger((ServerLevel) level, p), unit.position(), path, this::landing);
        }

        boolean safeLandings(Predicate<Vec3> safe) {
            if (isDone()) return true;
            for (int i = path.getNextNodeIndex(); i < path.getNodeCount(); i++) {
                if (!safe.test(landing(path.getNodePos(i)))) return false;
            }
            return true;
        }

        Path smokeExit(TrainingBot unit, int now, boolean compact, Predicate<Vec3> safe) {
            if (!canUpdatePath()) return null;
            var server = (ServerLevel) level;
            var pos = unit.blockPosition();
            var region = new PathNavigationRegion(level, pos.offset(-14, -14, -14), pos.offset(14, 14, 14));
            lowClearance = compact || unit.isProne();
            nodeEvaluator.prepare(region, unit);
            try {
                return FoxSmokeEscape.nearest(nodeEvaluator.getStart(), nodeEvaluator::getNeighbors,
                        node -> {
                            var point = landing(node.asBlockPos());
                            return point.distanceToSqr(unit.position()) <= 12 * 12
                                    && unit.brain.insideRaidNode(node.x, node.y, node.z)
                                    && !fireDanger(server, point) && safe.test(point);
                        }, node -> {
                            var point = landing(node.asBlockPos());
                            return unit.brain.inArea(point) && !unit.raid.dangerous(point, now)
                                    && hasFooting(level, point) && clearance(unit, point) != null;
                        });
            } finally {
                nodeEvaluator.done();
                lowClearance = false;
            }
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

    static boolean activeSmoke(TrainingBot bot) {
        return bot.raidMatch != null && bot.raid != null && bot.raid.role.blackFox()
                && bot.level() instanceof ServerLevel level && GrenadeManager.hasActiveSmoke(level);
    }

    static boolean smoky(TrainingBot bot, Vec3 point) {
        return point != null && activeSmoke(bot) && smokeDanger((ServerLevel) bot.level(), point);
    }

    // The authoritative field uses half-block cells. Sample the entire upright column,
    // including a low bank on stairs. Bullet holes do not change walkable space.
    static boolean smokeDanger(ServerLevel level, Vec3 feet) {
        for (int i = 0; i < 4; i++)
            if (GrenadeManager.insideSmoke(level, feet.add(0, .125 + .5 * i, 0))) return true;
        return false;
    }

    static boolean smokeStep(TrainingBot bot, Vec3 from, Vec3 to) {
        return !activeSmoke(bot) || smokeStep(p -> smokeDanger((ServerLevel) bot.level(), p), from, to);
    }

    private static double firstFace(double coordinate, double delta) {
        if (delta == 0) return Double.POSITIVE_INFINITY;
        return (Math.floor(coordinate) + (delta > 0 ? 1 : 0) - coordinate) / delta;
    }

    // Sweep every crossed half-cell, including arbitrarily short diagonal intersections.
    // All four sample heights cross a horizontal face at the same fraction of the step.
    static boolean smokeStep(Predicate<Vec3> cloud, Vec3 from, Vec3 to) {
        if (!Double.isFinite(from.distanceToSqr(to))) return false;
        boolean inside = cloud.test(from);
        boolean finish = cloud.test(to);
        if (!inside && finish) return false;
        double dx = (to.x - from.x) * 2, dy = (to.y - from.y) * 2, dz = (to.z - from.z) * 2;
        double x = firstFace(from.x * 2, dx), y = firstFace((from.y + .125) * 2, dy);
        double z = firstFace(from.z * 2, dz);
        double t = 0;
        while (t < 1) {
            double next = Math.min(1, Math.min(x, Math.min(y, z)));
            if (next > t) {
                boolean covered = cloud.test(from.lerp(to, (t + next) * .5));
                if (covered && !inside) return false;
                inside = covered;
            }
            if (x == next) x += 1 / Math.abs(dx);
            if (y == next) y += 1 / Math.abs(dy);
            if (z == next) z += 1 / Math.abs(dz);
            t = next;
        }
        return inside || !finish;
    }

    static float smokeWalkLimit(Predicate<Vec3> cloud, Vec3 from, Vec3 goal, float range) {
        if (from.distanceToSqr(goal) >= range * range || cloud.test(goal) || smokeStep(cloud, from, goal)) return range;
        return range + Math.min(20, range);
    }

    static boolean smokeSafePath(Predicate<Vec3> cloud, Vec3 start, Path path, Function<BlockPos, Vec3> landing) {
        if (path == null || path.isDone()) return false;
        Vec3 from = start;
        for (int i = path.getNextNodeIndex(); i < path.getNodeCount(); i++) {
            var to = landing.apply(path.getNodePos(i));
            if (!smokeStep(cloud, from, to)) return false;
            from = to;
        }
        return !cloud.test(from);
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
            return !fireDanger(level, landing(level, path.getEndNode().asBlockPos()));
        }
        for (int i = path.getNextNodeIndex(); i < path.getNodeCount(); i++) {
            if (fireDanger(level, landing(level, path.getNode(i).asBlockPos()))) return false;
        }
        return true;
    }

    static boolean roamSafePath(BlockGetter level, Predicate<Vec3> excluded, Vec3 start, Path path, boolean requireExit) {
        if (path == null || path.getNodeCount() == 0) return false;
        boolean outside = !excluded.test(start);
        int from = Math.max(0, path.getNextNodeIndex());
        for (int i = from; i < path.getNodeCount(); i++) {
            boolean blocked = excluded.test(landing(level, path.getNode(i).asBlockPos()));
            if (outside && blocked) return false;
            if (!blocked) outside = true;
        }
        return !requireExit || !excluded.test(landing(level, path.getEndNode().asBlockPos()));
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

    // Match PathNavigation.getGroundY. A node over a lower slab is stored half a
    // block above the feet. Fire, smoke, exclusion areas and pose need the same Y.
    static Vec3 landing(BlockGetter level, BlockPos node) {
        double y = level.getBlockState(node.below()).isAir() ? node.getY()
                : WalkNodeEvaluator.getFloorLevel(level, node);
        return new Vec3(node.getX() + .5, y, node.getZ() + .5);
    }

    static final double STEP = .5625;

    // Direct strafes have no path nodes. Require support in the centre column,
    // then account for a raised tread under the leading or trailing edge of the
    // footprint. The caller tests the complete entity box at the resulting height.
    static Vec3 stepSurface(BlockGetter level, Vec3 aim) {
        int cx = (int) Math.floor(aim.x), cz = (int) Math.floor(aim.z);
        double top = tread(level, aim, cx, cz);
        if (!Double.isFinite(top)) return null;
        int x0 = (int) Math.floor(aim.x - .2999999), x1 = (int) Math.floor(aim.x + .2999999);
        int z0 = (int) Math.floor(aim.z - .2999999), z1 = (int) Math.floor(aim.z + .2999999);
        for (int x = x0; x <= x1; x++) {
            for (int z = z0; z <= z1; z++) {
                if (x != cx || z != cz) top = Math.max(top, tread(level, aim, x, z));
            }
        }
        return new Vec3(aim.x, top, aim.z);
    }

    private static double tread(BlockGetter level, Vec3 aim, int x, int z) {
        int low = (int) Math.floor(aim.y - STEP - 1.0e-6);
        for (int y = (int) Math.floor(aim.y + STEP - 1.0e-6); y >= low; y--) {
            var pos = new BlockPos(x, y, z);
            if (level instanceof Level world && !world.hasChunkAt(pos)) break;
            var state = level.getBlockState(pos);
            if (state.isAir()) continue;
            double height = y + 1;
            if (state.getBlock() instanceof StairBlock || state.getBlock() instanceof SlabBlock) {
                height = Double.NEGATIVE_INFINITY;
                for (var box : state.getCollisionShape(level, pos).toAabbs()) {
                    if (x + box.maxX > aim.x - .2999999 && x + box.minX < aim.x + .2999999
                            && z + box.maxZ > aim.z - .2999999 && z + box.minZ < aim.z + .2999999) {
                        height = Math.max(height, y + box.maxY);
                    }
                }
            } else if (!state.isFaceSturdy(level, pos, Direction.UP)) continue;
            if (Math.abs(height - aim.y) <= STEP) return height;
        }
        return Double.NEGATIVE_INFINITY;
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
        return fits.test(requested) || nearbySpawn(level, requested, null, fits) != null;
    }

    private static boolean vacant(TrainingBot bot, Vec3 point) {
        return standable(bot, point) && bot.level().getEntitiesOfClass(
                LivingEntity.class, bot.getBoundingBox().move(point.subtract(bot.position())).inflate(.01),
                entity -> entity != bot && entity.isAlive() && !entity.isSpectator()).isEmpty();
    }

    static Vec3 spawnPosition(TrainingBot bot, Vec3 requested) {
        return spawnPosition(bot, requested, null);
    }

    static Vec3 spawnPosition(TrainingBot bot, Vec3 requested, AABB bounds) {
        if ((bounds == null || bounds.contains(requested)) && vacant(bot, requested)) return requested;
        return nearbySpawn(bot.level(), requested, bounds, p -> vacant(bot, p));
    }

    // A lower slab occupies the feet cell. Resolve its surface before checking
    // distance, zone and occupancy. Never synthesize a half-height point in air.
    private static Vec3 spawnCell(BlockGetter level, BlockPos cell) {
        if (level instanceof Level world && !world.hasChunkAt(cell)) return null;
        var point = Vec3.atBottomCenterOf(cell);
        var state = level.getBlockState(cell);
        return state.getBlock() instanceof SlabBlock && state.getValue(SlabBlock.TYPE) == SlabType.BOTTOM
                ? point.add(0, .5, 0) : point;
    }

    static Vec3 nearbySpawn(BlockGetter level, Vec3 point, AABB bounds, Predicate<Vec3> allowed) {
        return nearby(point, cell -> spawnCell(level, cell), candidate ->
                candidate.y <= point.y + 1 && (bounds == null || bounds.contains(candidate)) && allowed.test(candidate));
    }

    static Vec3 bendSpawn(TrainingBot bot, Vec3 requested, AABB bounds) {
        if (vacant(bot, requested)) return requested;
        return bendFallback(bot.level(), requested, bounds, p -> blockStandable(bot, p), p -> vacant(bot, p));
    }

    // Only walk cardinal edges on the same deck. A radial search can cross a bulkhead or take a stair.
    static Vec3 bendFallback(BlockGetter level, Vec3 requested, AABB bounds,
                             Predicate<Vec3> passable, Predicate<Vec3> free) {
        var origin = BlockPos.containing(requested);
        var start = spawnCell(level, origin);
        if (start == null) return null;
        var queue = new java.util.ArrayDeque<BlockPos>();
        var seen = new java.util.HashSet<BlockPos>();
        queue.add(origin);
        seen.add(origin);
        while (!queue.isEmpty()) {
            var here = queue.removeFirst();
            for (var dir : Direction.Plane.HORIZONTAL) {
                var next = here.relative(dir);
                if (!seen.add(next)) continue;
                var point = spawnCell(level, next);
                if (point == null || point.y != start.y || point.distanceToSqr(requested) > 6.25
                        || !bounds.contains(point) || !passable.test(point)) continue;
                if (free.test(point)) return point;
                queue.addLast(next);
            }
        }
        return null;
    }

    static Vec3 nearby(Vec3 point, Predicate<Vec3> allowed) {
        return nearby(point, Vec3::atBottomCenterOf, allowed);
    }

    private static Vec3 nearby(Vec3 point, Function<BlockPos, Vec3> surface, Predicate<Vec3> allowed) {
        var centre = BlockPos.containing(point);
        return BlockPos.betweenClosedStream(centre.offset(-2, -1, -2), centre.offset(2, 1, 2))
                .map(surface)
                .filter(candidate -> candidate != null && candidate.distanceToSqr(point) <= 6.25)
                .sorted(Comparator.comparingDouble(candidate -> candidate.distanceToSqr(point)))
                .filter(allowed).findFirst().orElse(null);
    }
}
