package com.sandrone.cs2ai;

import java.util.Comparator;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

final class BotNavigation {
    private BotNavigation() {}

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
