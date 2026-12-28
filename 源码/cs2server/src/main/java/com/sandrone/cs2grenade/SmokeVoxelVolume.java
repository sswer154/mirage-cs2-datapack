package com.sandrone.cs2grenade;

import static com.sandrone.cs2grenade.SmokeVolumePayload.*;
import java.util.Arrays;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.phys.Vec3;

/** One bounded flood per ignition. Bits 0..7 describe open half-block octants (x,y,z). */
final class SmokeVoxelVolume {
    interface Space { int open(int x, int y, int z); }
    private static final int[] AXIS = {2, 1, 4, 1, 4, 2};
    private static final int[] SIGN = {-1, 1, 1, -1, -1, 1};
    private static final int[] LOW = {0, 0x55, 0x33, 0, 0x0f};
    final BlockPos anchor;
    final short[] cells;
    final byte[] masks;
    final int maxStep;
    private final byte[] occupied = new byte[SIZE], steps = new byte[SIZE];

    static SmokeVoxelVolume create(ServerLevel level, Vec3 origin, double radius, int budget) {
        Vec3 seed = origin.add(0, .015625, 0);
        BlockPos base = BlockPos.containing(seed);
        if ((openMask(level, base) & part(seed.x, seed.y, seed.z)) == 0) {
            Vec3 reachable = nearbySeed(level, seed);
            if (reachable == null) return new SmokeVoxelVolume(base, 0, radius, budget, (x, y, z) -> 0);
            seed = reachable;
        }
        BlockPos anchor = BlockPos.containing(seed);
        var pos = new BlockPos.MutableBlockPos();
        return new SmokeVoxelVolume(anchor, part(seed.x, seed.y, seed.z), radius, budget,
                (x, y, z) -> openMask(level, pos.setWithOffset(anchor, x, y, z)));
    }

    // A thin fence post or pane can overlap every half-cell while leaving room beside it.
    // Only seed free space reachable from the canister through the real collision shapes.
    private static Vec3 nearbySeed(ServerLevel level, Vec3 seed) {
        BlockPos origin = BlockPos.containing(seed);
        if (!level.hasChunkAt(origin) || level.isOutsideBuildHeight(origin)) return null;
        Vec3 best = null;
        double nearest = 1.5 * 1.5;
        for (BlockPos pos : BlockPos.betweenClosed(origin.offset(-1, -1, -1), origin.offset(1, 1, 1))) {
            int mask = openMask(level, pos);
            for (; mask != 0; mask &= mask - 1) {
                int bit = Integer.numberOfTrailingZeros(mask);
                Vec3 point = new Vec3(pos.getX() + ((bit & 1) == 0 ? .25 : .75),
                        pos.getY() + ((bit & 2) == 0 ? .25 : .75), pos.getZ() + ((bit & 4) == 0 ? .25 : .75));
                double d = point.distanceToSqr(seed);
                if (d >= nearest || GrenadeManager.clipSmoke(level, null, seed, point) != null) continue;
                nearest = d;
                best = point;
            }
        }
        return best;
    }

    private static int openMask(ServerLevel level, BlockPos pos) {
        if (level.isOutsideBuildHeight(pos) || !level.hasChunkAt(pos)) return 0;
        var state = level.getBlockState(pos);
        if (state.isAir()) return 255;
        if (state.getBlock() instanceof DoorBlock && !state.getValue(DoorBlock.OPEN)) return 0;
        var shape = state.getCollisionShape(level, pos);
        if (shape.isEmpty()) return 255;
        if (state.isCollisionShapeFullBlock(level, pos)) return 0;
        int mask = 255;
        for (var box : shape.toAabbs()) {
            int blocked = 255;
            if (box.maxX <= .5) blocked &= 0x55;
            if (box.minX >= .5) blocked &= 0xaa;
            if (box.maxY <= .5) blocked &= 0x33;
            if (box.minY >= .5) blocked &= 0xcc;
            if (box.maxZ <= .5) blocked &= 0x0f;
            if (box.minZ >= .5) blocked &= 0xf0;
            mask &= ~blocked;
        }
        return mask;
    }

    // Walk only across shared faces. Even within one partial cell two disconnected
    // cavities must not bridge an obstruction.
    private static int connected(int entry, int free) {
        if (free == 255 && entry != 0) return 255;
        int before, mask = entry & free;
        do {
            before = mask;
            mask |= free & ((mask & 0x55) << 1 | (mask & 0xaa) >> 1
                    | (mask & 0x33) << 2 | (mask & 0xcc) >> 2
                    | (mask & 0x0f) << 4 | (mask & 0xf0) >> 4);
        } while (mask != before);
        return mask;
    }

    SmokeVoxelVolume(BlockPos base, int seed, double radius, int budget, Space space) {
        anchor = base.immutable();
        int limit = Math.clamp(budget, 1, MAX_CELLS);
        int[] queue = new int[limit];
        short[] free = new short[SIZE];
        Arrays.fill(free, (short)-1);
        int root = index(0, 0, 0), count = 0, deepest = 0;
        int first = space.open(0, 0, 0);
        if ((first & seed) != 0) {
            occupied[root] = (byte)connected(seed, first);
            queue[count++] = root;
        }
        int pathLimit = (int)Math.ceil(Math.min(6, radius) * 1.6);
        for (int head = 0; head < count && count < limit; head++) {
            int i = queue[head], step = steps[i] + 1;
            if (step > pathLimit) continue;
            int mask = occupied[i] & 255;
            // Fill the lower neighbour first. Upward propagation costs more radius.
            for (int face = 0; face < 6 && count < limit; face++) {
                int axis = AXIS[face], sign = SIGN[face];
                int nx = x(i) + (axis == 1 ? sign : 0), ny = y(i) + (axis == 2 ? sign : 0);
                int nz = z(i) + (axis == 4 ? sign : 0);
                int next = index(nx, ny, nz);
                if (next < 0 || occupied[next] != 0 || nx * nx + nz * nz
                        + ny * ny * (ny > 0 ? 2.25 : 1.25) > radius * radius) continue;
                int faceBits = sign > 0 ? (mask & ~LOW[axis]) >> axis : (mask & LOW[axis]) << axis;
                if (faceBits == 0) continue;
                if (free[next] < 0) free[next] = (short)space.open(nx, ny, nz);
                int reachable = connected(faceBits, free[next]);
                if (reachable == 0) continue;
                queue[count++] = next;
                occupied[next] = (byte)reachable;
                steps[next] = (byte)step;
                deepest = step;
            }
        }
        maxStep = deepest;
        cells = new short[count];
        masks = new byte[count];
        for (int n = 0; n < count; n++) {
            int i = queue[n];
            cells[n] = (short)(i | steps[i] << 11);
            masks[n] = occupied[i];
        }
    }

    boolean filled(int hx, int hy, int hz, int front) {
        int i = index((hx >> 1) - anchor.getX(), (hy >> 1) - anchor.getY(), (hz >> 1) - anchor.getZ());
        int bit = (hx & 1) | ((hy & 1) << 1) | ((hz & 1) << 2);
        return i >= 0 && steps[i] <= front && (occupied[i] & 1 << bit) != 0;
    }

    boolean contains(Vec3 p, int front) {
        return filled((int)Math.floor(p.x * 2), (int)Math.floor(p.y * 2), (int)Math.floor(p.z * 2), front);
    }
}
