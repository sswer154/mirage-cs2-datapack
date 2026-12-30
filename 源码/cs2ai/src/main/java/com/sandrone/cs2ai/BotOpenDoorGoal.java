package com.sandrone.cs2ai;

import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;

/** One-shot goal. Vanilla OpenDoorGoal.stop() closes the door even with closeDoor=false. */
final class BotOpenDoorGoal extends Goal {
    private static final double REACH = 2.35;
    private final TrainingBot bot;
    private BlockPos door;

    BotOpenDoorGoal(TrainingBot bot) {
        this.bot = bot;
    }

    @Override
    public boolean canUse() {
        if (!(bot.level() instanceof ServerLevel level) || !bot.isAlive() || bot.isNoAi()
                || !bot.getNavigation().getNodeEvaluator().canOpenDoors()) return false;
        int now = level.getServer().getTickCount();
        if (bot.raidMatch != null && bot.raidMatch.paused()) return false;
        Vec3 contact = bot.raid == null ? bot.brain.doorTarget(now) : bot.raid.doorTarget(now);
        door = findDoor(level, p -> !level.hasChunkAt(p) || RaidLoop.isGateBlock(level, p) || bot.brain.roamBlocksDoor(p),
                bot.position(), bot.getNavigation().getPath(), bot.getDeltaMovement(), contact);
        return door != null;
    }

    @Override public boolean canContinueToUse() { return false; }

    @Override public void start() { RaidDoors.openForBot(bot, door); }

    static BlockPos findDoor(BlockGetter world, Predicate<BlockPos> blocked, Vec3 feet,
                             Path path, Vec3 movement, Vec3 contact) {
        // If already standing inside a closed hand-openable doorway, open it immediately.
        BlockPos here = BlockPos.containing(feet);
        if (!blocked.test(here)) {
            var hereState = world.getBlockState(here);
            if (RaidDoors.handOpenable(hereState) && !hereState.getValue(DoorBlock.OPEN)) {
                BlockPos lower = RaidDoors.lowerPos(here, hereState);
                if (!blocked.test(lower) && !blocked.test(lower.above())) return lower;
            }
        }
        // Test only upcoming nodes. A completed node behind the bot is never a candidate.
        if (path != null && !path.isDone()) {
            int next = path.getNextNodeIndex();
            for (int i = next; i < Math.min(next + 3, path.getNodeCount()); i++) {
                BlockPos pos = path.getNodePos(i);
                Vec3 point = Vec3.atBottomCenterOf(pos);
                if (feet.distanceToSqr(point) > REACH * REACH) continue;
                if (blocked.test(pos)) return null;
                var state = world.getBlockState(pos);
                if (!(state.getBlock() instanceof DoorBlock)) continue;
                if (state.getValue(DoorBlock.OPEN) && RaidDoors.handOpenable(state)
                        && pos.equals(here)) continue;
                BlockPos hit = trace(world, blocked, feet, point);
                if (hit != null) return hit;
                // A closed door leaf may sit on the far edge of its block cell.
                if (RaidDoors.handOpenable(state) && !state.getValue(DoorBlock.OPEN)) {
                    BlockPos lower = RaidDoors.lowerPos(pos, state);
                    if (!blocked.test(lower) && !blocked.test(lower.above())
                            && feet.distanceToSqr(Vec3.atBottomCenterOf(lower)) <= REACH * REACH
                            && lineClearToDoor(world, blocked, feet, lower)) return lower;
                }
                return null;
            }
        }

        // RaidMovement can strafe or flank without a navigation path. Also allow
        // a stalled pursuer to open a door toward a recently observed contact.
        if (movement.horizontalDistanceSqr() > 1.0e-4) {
            Vec3 heading = movement.multiply(1, 0, 1).normalize();
            BlockPos moving = trace(world, blocked, feet, feet.add(heading.scale(REACH)));
            if (moving != null) return moving;
        }
        if (contact == null) return null;
        Vec3 offset = contact.subtract(feet);
        if (offset.horizontalDistanceSqr() < 1.0e-4) return null;
        Vec3 end = offset.lengthSqr() > REACH * REACH ? feet.add(offset.normalize().scale(REACH)) : contact;
        return trace(world, blocked, feet, end);
    }

    private static boolean lineClearToDoor(BlockGetter world, Predicate<BlockPos> blocked, Vec3 feet, BlockPos target) {
        Vec3 from = feet.add(0, .6, 0);
        Vec3 to = Vec3.atCenterOf(target);
        BlockPos obstacle = BlockGetter.traverseBlocks(from, to, world, (level, pos) -> {
            if (pos.equals(target) || pos.equals(target.above())) return null;
            if (blocked.test(pos)) return pos.immutable();
            var state = level.getBlockState(pos);
            if (state.getBlock() instanceof DoorBlock) {
                return RaidDoors.handOpenable(state) && state.getValue(DoorBlock.OPEN) ? null : pos.immutable();
            }
            return state.getCollisionShape(level, pos).clip(from, to, pos) == null ? null : pos.immutable();
        }, level -> null);
        return obstacle == null;
    }

    private static BlockPos trace(BlockGetter world, Predicate<BlockPos> blocked, Vec3 feet, Vec3 end) {
        Vec3 from = feet.add(0, .6, 0);
        Vec3 to = end.add(0, .5, 0);
        BlockPos start = BlockPos.containing(from);
        // Stop at the first doorway, including an open one until the bot enters it.
        // A closed door's panel may be on the far edge of its cell.
        BlockPos hit = BlockGetter.traverseBlocks(from, to, world, (level, pos) -> {
            if (blocked.test(pos)) return pos.immutable();
            var state = level.getBlockState(pos);
            if (state.getBlock() instanceof DoorBlock) {
                if (start.equals(pos) && RaidDoors.handOpenable(state) && state.getValue(DoorBlock.OPEN)) return null;
                return pos.immutable();
            }
            return state.getCollisionShape(level, pos).clip(from, to, pos) == null ? null : pos.immutable();
        }, level -> null);
        if (hit == null || blocked.test(hit)) return null;
        var state = world.getBlockState(hit);
        if (!RaidDoors.handOpenable(state) || state.getValue(DoorBlock.OPEN)) return null;
        BlockPos lower = RaidDoors.lowerPos(hit, state);
        if (blocked.test(lower) || blocked.test(lower.above())
                || feet.distanceToSqr(Vec3.atBottomCenterOf(lower)) > REACH * REACH) return null;
        return lower;
    }
}
