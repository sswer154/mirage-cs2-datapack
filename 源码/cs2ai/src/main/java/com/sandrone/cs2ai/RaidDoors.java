package com.sandrone.cs2ai;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.Vec3;

/** Ordinary doors share one geometry and write path for players and bots. */
final class RaidDoors {
    private RaidDoors() {}

    static boolean handOpenable(BlockState state) {
        return state.getBlock() instanceof DoorBlock door && door.type().canOpenByHand();
    }

    static String lockedMessage(BlockState state) {
        return state.is(Blocks.IRON_DOOR) ? "§7该刷卡门已锁定（暂未开放）" : null;
    }

    static BlockPos lowerPos(BlockPos pos, BlockState state) {
        return state.getValue(DoorBlock.HALF) == DoubleBlockHalf.UPPER ? pos.below() : pos.immutable();
    }

    static BlockPos findPartner(Level level, BlockPos lowerPos, BlockState lowerState) {
        return findPartner((BlockGetter) level, lowerPos, lowerState);
    }

    static BlockPos findPartner(BlockGetter level, BlockPos pos, BlockState state) {
        if (!handOpenable(state)) return null;
        var linked = linkedLeaf(level, pos, state);
        return linked != null && handOpenable(level.getBlockState(linked)) ? linked : null;
    }

    // Authored gates may explicitly operate iron double doors. Never extend manual access to iron.
    static BlockPos linkedLeaf(BlockGetter level, BlockPos pos, BlockState state) {
        if (!(state.getBlock() instanceof DoorBlock)) return null;
        var lower = lowerPos(pos, state);
        var first = level.getBlockState(lower);
        if (!first.is(state.getBlock()) || first.getValue(DoorBlock.HALF) != DoubleBlockHalf.LOWER) return null;
        var facing = first.getValue(DoorBlock.FACING);
        var hinge = first.getValue(DoorBlock.HINGE);
        // DoorBlock.getHinge places a LEFT hinge when a door is on the placer's right.
        var other = lower.relative(hinge == DoorHingeSide.LEFT ? facing.getClockWise() : facing.getCounterClockWise());
        var second = level.getBlockState(other);
        return second.getBlock() instanceof DoorBlock && second.getValue(DoorBlock.HALF) == DoubleBlockHalf.LOWER
                && handOpenable(first) == handOpenable(second)
                && second.getValue(DoorBlock.FACING) == facing && second.getValue(DoorBlock.HINGE) != hinge
                ? other : null;
    }

    record Action(BlockPos pos, boolean targetOpen, int ticks) {
        String label() { return targetOpen ? "开启舱门" : "关闭舱门"; }

        boolean valid(BlockState state, Vec3 from, double reach) {
            return handOpenable(state) && state.getValue(DoorBlock.HALF) == DoubleBlockHalf.LOWER
                    && state.getValue(DoorBlock.OPEN) != targetOpen
                    && from.distanceToSqr(Vec3.atCenterOf(pos)) <= reach * reach;
        }
    }

    static void openForBot(TrainingBot bot, BlockPos pos) {
        if (!(bot.level() instanceof ServerLevel level)) return;
        var state = level.getBlockState(pos);
        if (!handOpenable(state)) return;
        setOpen(level, lowerPos(pos, state), true,
                (lower, initial) -> RaidLoop.onBotDoorOpened(level, lower, initial));
    }

    static void setOpen(ServerLevel level, BlockPos lower, boolean open, BiConsumer<BlockPos, Boolean> record) {
        var state = level.getBlockState(lower);
        if (!handOpenable(state) || state.getValue(DoorBlock.HALF) != DoubleBlockHalf.LOWER
                || RaidLoop.reservedDoor(level, lower)) return;
        var partner = findPartner(level, lower, state);
        if (partner != null && RaidLoop.reservedDoor(level, partner)) partner = null;
        var changes = prepare(level, lower, partner, open, record);
        // Vanilla propagates OPEN to the upper half. Broadcast one sound, including to the initiator.
        for (int i = 0; i < changes.size(); i++) {
            var leaf = changes.get(i);
            if (i == 0) {
                ((DoorBlock) leaf.state.getBlock()).setOpen(null, level, leaf.state, leaf.pos, open);
            } else if (!level.setBlock(leaf.pos, leaf.state.setValue(DoorBlock.OPEN, open),
                    Block.UPDATE_CLIENTS | Block.UPDATE_IMMEDIATE)) {
                throw new IllegalStateException("Could not update paired door " + leaf.pos);
            }
        }
    }

    record Leaf(BlockPos pos, BlockState state) {}

    // Journal every change before writing either leaf. Repeating the same request is a no-op.
    static List<Leaf> prepare(BlockGetter level, BlockPos lower, BlockPos partner, boolean open,
                              BiConsumer<BlockPos, Boolean> record) {
        var changes = new ArrayList<Leaf>(2);
        for (var pos : partner == null ? List.of(lower) : List.of(lower, partner)) {
            var state = level.getBlockState(pos);
            if (!handOpenable(state) || state.getValue(DoorBlock.OPEN) == open) continue;
            record.accept(pos, state.getValue(DoorBlock.OPEN));
            changes.add(new Leaf(pos, state));
        }
        return changes;
    }
}
