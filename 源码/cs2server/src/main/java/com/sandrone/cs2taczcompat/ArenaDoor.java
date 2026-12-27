package com.sandrone.cs2taczcompat;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

public record ArenaDoor(int x, int y, int z, String block, String facing, String hinge, boolean breakable) {
    static final double RADIUS = 2.5;
    // Commit both halves before notifying neighbours. The normal half update would drop an item.
    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;

    BlockPos lower() { return new BlockPos(x, y, z); }

    void validate() {
        var id = ResourceLocation.parse(block);
        var dir = Direction.byName(facing);
        if (!id.getNamespace().equals("minecraft") || !(BuiltInRegistries.BLOCK.get(id) instanceof DoorBlock)
                || dir == null || !dir.getAxis().isHorizontal()
                || !("left".equals(hinge) || "right".equals(hinge))
                || Math.abs((long) x) >= 30000000 || Math.abs((long) z) >= 30000000 || y < -64 || y >= 319)
            throw new IllegalArgumentException("Invalid arena door " + this);
    }

    private BlockState closed() {
        return BuiltInRegistries.BLOCK.get(ResourceLocation.parse(block)).defaultBlockState()
                .setValue(DoorBlock.FACING, Direction.byName(facing))
                .setValue(DoorBlock.HINGE, "left".equals(hinge) ? DoorHingeSide.LEFT : DoorHingeSide.RIGHT)
                .setValue(DoorBlock.OPEN, false).setValue(DoorBlock.POWERED, false)
                .setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER);
    }

    private boolean matches(BlockState state, DoubleBlockHalf half) {
        var expected = closed();
        return state.is(expected.getBlock()) && state.getValue(DoorBlock.HALF) == half
                && state.getValue(DoorBlock.FACING) == expected.getValue(DoorBlock.FACING)
                && state.getValue(DoorBlock.HINGE) == expected.getValue(DoorBlock.HINGE);
    }

    static Vec3 nearest(AABB box, Vec3 p) {
        return new Vec3(Mth.clamp(p.x, box.minX, box.maxX), Mth.clamp(p.y, box.minY, box.maxY),
                Mth.clamp(p.z, box.minZ, box.maxZ));
    }

    boolean exposed(ServerLevel level, Vec3 center) {
        var pos = lower();
        if (!breakable || !pos.closerToCenterThan(center, RADIUS + 2) || !level.hasChunkAt(pos)) return false;
        var low = level.getBlockState(pos);
        var high = level.getBlockState(pos.above());
        if (!matches(low, DoubleBlockHalf.LOWER) || !matches(high, DoubleBlockHalf.UPPER)
                || !low.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER).equals(high)) return false;
        for (var half : new BlockPos[]{pos, pos.above()}) {
            for (var shape : level.getBlockState(half).getCollisionShape(level, half).toAabbs()) {
                var nearest = nearest(shape.move(half), center);
                if (nearest.distanceToSqr(center) > RADIUS * RADIUS) continue;
                var hit = level.clip(new ClipContext(center, nearest, ClipContext.Block.COLLIDER,
                        ClipContext.Fluid.NONE, CollisionContext.empty()));
                if (hit.getType() == HitResult.Type.MISS || pos.equals(hit.getBlockPos())
                        || pos.above().equals(hit.getBlockPos())) return true;
            }
        }
        return false;
    }

    private boolean put(ServerLevel level, BlockState low, BlockState high) {
        var pos = lower();
        var before = level.getBlockState(pos);
        var above = level.getBlockState(pos.above());
        if (!before.equals(low)) level.setBlock(pos, low, FLAGS);
        if (!above.equals(high)) level.setBlock(pos.above(), high, FLAGS);
        if (!level.getBlockState(pos).equals(low) || !level.getBlockState(pos.above()).equals(high)) {
            level.setBlock(pos, before, FLAGS);
            level.setBlock(pos.above(), above, FLAGS);
            return false;
        }
        level.updateNeighborsAt(pos, before.getBlock());
        level.updateNeighborsAt(pos.above(), above.getBlock());
        return true;
    }

    boolean destroy(ServerLevel level) {
        var air = Blocks.AIR.defaultBlockState();
        var pos = lower();
        var state = level.getBlockState(pos);
        if (!matches(state, DoubleBlockHalf.LOWER)
                || !state.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER).equals(level.getBlockState(pos.above()))
                || !put(level, air, air)) return false;
        level.levelEvent(2001, pos, Block.getId(state));
        return true;
    }

    // false means retry after the chunk loads or the doorway clears. Never overwrite a new structure.
    boolean restore(ServerLevel level) {
        var pos = lower();
        if (!level.hasChunkAt(pos)) return false;
        var low = level.getBlockState(pos);
        var high = level.getBlockState(pos.above());
        var closed = closed();
        var top = closed.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER);
        if (closed.equals(low) && top.equals(high)) return true;
        if ((!low.isAir() && !matches(low, DoubleBlockHalf.LOWER))
                || (!high.isAir() && !matches(high, DoubleBlockHalf.UPPER))
                || !closed.canSurvive(level, pos)) return true;
        var box = closed.getCollisionShape(level, pos).bounds().move(pos).expandTowards(0, 1, 0);
        if (!level.getEntitiesOfClass(LivingEntity.class, box, e -> e.isAlive() && !e.isSpectator()).isEmpty())
            return false;
        return put(level, closed, top);
    }
}
