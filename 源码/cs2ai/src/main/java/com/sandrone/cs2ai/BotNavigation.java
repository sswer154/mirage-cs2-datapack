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
import net.minecraft.world.level.Level;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.pathfinder.PathFinder;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;
import net.minecraft.world.phys.Vec3;

final class BotNavigation {
    private BotNavigation() {}

    static final class Ground extends GroundPathNavigation {
        private boolean lowClearance;

        Ground(Mob mob, Level level) {
            super(mob, level);
        }

        @Override
        protected PathFinder createPathFinder(int limit) {
            nodeEvaluator = new WalkNodeEvaluator() {
                @Override
                public void prepare(PathNavigationRegion region, Mob mob) {
                    super.prepare(region, mob);
                    // Path planning must not change the entity's live collision box.
                    entityHeight = lowClearance ? 1 : 2;
                }
            };
            nodeEvaluator.setCanPassDoors(true);
            return new PathFinder(nodeEvaluator, limit);
        }

        @Override
        protected void followThePath() {
            super.followThePath();
            if (path == null || path.isDone()) return;
            var next = path.getNextNodePos();
            double half = ((int) (mob.getBbWidth() + 1)) / 2.0;
            double dx = Math.abs(mob.getX() - (next.getX() + half));
            double dy = Math.abs(mob.getY() - next.getY());
            double dz = Math.abs(mob.getZ() - (next.getZ() + half));
            double reach = path.getNextNodeIndex() + 1 < path.getNodeCount() ? 0.68 : 0.55;
            if (dx <= reach && dz <= reach && dy < 1.25) {
                path.advance();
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
        return level.hasChunkAt(BlockPos.containing(feet)) && level.getWorldBorder().isWithinBounds(box)
                && !level.getBlockCollisions(bot, box).iterator().hasNext();
    }

    static Pose clearance(TrainingBot bot, Vec3 feet) {
        if (clears(bot, Pose.STANDING, feet)) return Pose.STANDING;
        if (clears(bot, Pose.CROUCHING, feet)) return Pose.CROUCHING;
        return Pose.SWIMMING;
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
        var ground = feet.below();
        return level.hasChunkAt(feet) && level.getWorldBorder().isWithinBounds(feet)
                && level.getBlockState(ground).isFaceSturdy(level, ground, Direction.UP)
                && level.getFluidState(feet).isEmpty();
    }

    static boolean hasSpawnGround(TrainingBot bot, Vec3 requested) {
        var level = (ServerLevel) bot.level();
        Predicate<Vec3> fits = point -> supported(level, point)
                && level.getWorldBorder().isWithinBounds(bot.getBoundingBox().move(point.subtract(bot.position())))
                && !level.getBlockCollisions(bot, bot.getBoundingBox().move(point.subtract(bot.position()))).iterator().hasNext();
        return fits.test(requested) || nearby(requested, fits) != null;
    }

    static Vec3 spawnPosition(TrainingBot bot, Vec3 requested) {
        var level = (ServerLevel) bot.level();
        Predicate<Vec3> clear = point -> standable(bot, point) && level.getEntitiesOfClass(
                LivingEntity.class, bot.getBoundingBox().move(point.subtract(bot.position())).inflate(.01),
                entity -> entity != bot && entity.isAlive() && !entity.isSpectator()).isEmpty();
        return clear.test(requested) ? requested : nearby(requested, clear);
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
