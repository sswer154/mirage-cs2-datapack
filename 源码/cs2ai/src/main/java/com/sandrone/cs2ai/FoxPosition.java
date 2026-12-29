package com.sandrone.cs2ai;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.phys.Vec3;

/** Short checked moves. All points come from impact direction, a casualty or an existing observation. */
final class FoxPosition {
    private FoxPosition() {}

    private static boolean safe(TrainingBot bot, Vec3 point, int now) {
        return bot.brain.withinExpeditionBounds(point) && !bot.brain.blocksRaidApproach(point)
                && !bot.brain.wasRejected(point, now) && !bot.raid.dangerous(point, now)
                && RaidMovement.clear(bot, point);
    }

    static boolean safeLane(TrainingBot bot, Vec3 end, int now) {
        var start = bot.position();
        if (!safe(bot, end, now) || !RaidMovement.lane(bot, start, end)) return false;
        int n = (int) Math.ceil(start.distanceTo(end) / .5);
        for (int i = 1; i < n; ++i)
            if (bot.raid.dangerous(start.lerp(end, i / (double) n), now)) return false;
        return true;
    }

    static Vec3 shelter(TrainingBot bot, Vec3 source, int now) {
        var start = bot.position();
        if (safe(bot, start, now) && RaidMovement.concealed(bot, start, source)) return start;
        var back = RaidMovement.horizontal(start.subtract(source));
        var squad = bot.raidMatch.squads.get(bot.raid.zoneId);
        for (double radius : new double[]{1, 2, 3, 4}) {
            for (float angle : new float[]{1.571f, -1.571f, .785f, -.785f, 0}) {
                var end = start.add(back.yRot(angle).scale(radius));
                if (squad != null && squad.occupied(bot.getUUID(), end)) continue;
                if (safe(bot, end, now) && RaidMovement.concealed(bot, end, source)
                        && safeLane(bot, end, now)) return end;
            }
        }
        return null;
    }

    static Vec3 inspect(TrainingBot bot, Vec3 loss, int now) {
        var feet = bot.position();
        if (!RaidMovement.sameFloor(feet, loss) || bot.brain.blocksRaidApproach(loss)
                || feet.distanceToSqr(loss) > 14 * 14) return null;
        var end = feet.distanceToSqr(loss) <= 2.25 ? feet
                : new Vec3(loss.x, feet.y, loss.z).add(RaidMovement.horizontal(feet.subtract(loss)).scale(1.4));
        return safeLane(bot, end, now) && bot.brain.blocksClear(end.add(0, 1.35, 0), loss.add(0, .4, 0)) ? end : null;
    }

    record Door(Vec3 post, Vec3 opening) {}

    private static boolean solid(TrainingBot bot, BlockPos pos) {
        var level = bot.level();
        return level.hasChunkAt(pos) && !level.getBlockState(pos).getCollisionShape(level, pos).isEmpty();
    }

    static Door doorway(TrainingBot bot, Vec3 clue, int now) {
        var feet = bot.position();
        if (!RaidMovement.sameFloor(feet, clue) || feet.distanceToSqr(clue) < 6.25) return null;
        var delta = RaidMovement.horizontal(clue.subtract(feet));
        var along = Direction.getNearest(delta.x, 0, delta.z);
        var side = along.getClockWise();
        var level = bot.level();
        // Only an actual, roofed opening on the observed floor, never a player lookup or a path request.
        for (int n = 2; n <= 7 && n * n <= feet.distanceToSqr(clue); ++n) {
            var gate = BlockPos.containing(feet.add(delta.scale(n)));
            if (!level.hasChunkAt(gate)) return null;
            if (!(level.getBlockState(gate).getBlock() instanceof DoorBlock)
                    && !(solid(bot, gate.relative(side).above()) && solid(bot, gate.relative(side, -1).above())
                    && !solid(bot, gate) && !solid(bot, gate.above()))) continue;
            if (!solid(bot, gate.above(2)) && !solid(bot, gate.above(3)) && !solid(bot, gate.above(4))) continue;
            var mouth = new Vec3(gate.getX() + .5, feet.y, gate.getZ() + .5);
            if (!bot.brain.inArea(mouth) || bot.raid.dangerous(mouth, now)) continue;
            var post = mouth.subtract(delta.scale(1.75));
            if (safeLane(bot, post, now) && bot.brain.blocksClear(bot.getEyePosition(),
                    post.add(0, bot.getEyeHeight(), 0))) return new Door(post, mouth);
        }
        return null;
    }

    static boolean rear(Vec3 point, Vec3 observation, Vec3 facing) {
        return facing != null && point.subtract(observation).multiply(1, 0, 1).dot(facing) <= 0;
    }

    static Vec3 sideRoute(TrainingBot bot, RaidSquad squad, Vec3 observation, Vec3 facing, int now) {
        var start = bot.position();
        if (facing == null || !RaidMovement.sameFloor(start, observation)
                || start.distanceToSqr(observation) > 10 * 10 || start.distanceToSqr(observation) < 16) return null;
        Vec3 side = RaidMovement.side(facing);
        if (side.dot(start.subtract(observation)) < 0) side = side.scale(-1);
        var center = new Vec3(observation.x, start.y, observation.z);
        for (int sign : new int[]{1, -1}) {
            var point = center.add(side.scale(sign * 4.5)).subtract(facing.scale(1.5));
            if (squad.occupied(bot.getUUID(), point) || point.distanceToSqr(start) > 9 * 9
                    || point.distanceToSqr(start) < 4 || net.minecraft.world.phys.AABB.ofSize(
                            center, 5, 3, 5).clip(start, point).isPresent()) continue;
            if (safeLane(bot, point, now)) return point;
        }
        return null;
    }
}
