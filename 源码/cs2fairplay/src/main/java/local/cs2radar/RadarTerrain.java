package local.cs2radar;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;

/**
 * CS2-style floor-adaptive tactical terrain slicer + smooth rotated circular rasterizer.
 * Correctly distinguishes stairs/ramps, doorways, walkable floors, lower decks, and solid walls
 * with crisp CS2-style wall edge outlines.
 */
final class RadarTerrain {
    /** World sampling half-extent (blocks). Slightly wider than display radius so rotation never clips. */
    static final int SAMPLE_RANGE = 48;
    static final int SAMPLE_SIZE = 2 * SAMPLE_RANGE + 1;

    static final byte UNKNOWN = -10;
    static final byte WALL = -9;
    static final byte VOID = -8;
    static final byte LOWER = -7;
    static final byte DOOR = -6;
    static final byte RAMP = -5;
    // Walkable floor offsets stored as [-2..+2].

    private static final int[] OFFSETS = {0, 1, -1, 2, -2};
    private static final int ROWS = 11;
    private static final int BANDS = (SAMPLE_SIZE + ROWS - 1) / ROWS;
    private final Schedule schedule = new Schedule();
    private byte[] cells = new byte[SAMPLE_SIZE * SAMPLE_SIZE];
    private byte[] scratch = new byte[cells.length];
    private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
    private int originX, originZ;

    /** One center-out band per game tick. Idle maps are checked every two seconds. */
    static final class Schedule {
        int x, y, z, first, end;
        boolean reset;
        private boolean valid;
        private int lastTick, startTick, band;

        boolean advance(int now, boolean levelChanged, int cx, int cy, int cz) {
            if (valid && !levelChanged && now == lastTick) return false;
            reset = !valid || levelChanged || now < lastTick || cy != y;
            valid = true;
            lastTick = now;
            int moved = Math.max(Math.abs(cx - x), Math.abs(cz - z));
            if (reset || moved >= 5 || band == BANDS && (moved >= 3 || now - startTick >= 40)) {
                x = cx;
                y = cy;
                z = cz;
                startTick = now;
                band = 0;
            }
            if (band == BANDS) return false;
            int distance = (band + 1) / 2;
            first = (BANDS / 2 + (band % 2 == 0 ? distance : -distance)) * ROWS;
            end = Math.min(first + ROWS, SAMPLE_SIZE);
            band++;
            return true;
        }
    }

    private void recenter(int x, int z, boolean reset) {
        java.util.Arrays.fill(scratch, UNKNOWN);
        int dx = x - originX, dz = z - originZ;
        int width = SAMPLE_SIZE - Math.abs(dx);
        if (!reset && width > 0) {
            for (int row = Math.max(0, -dz); row < Math.min(SAMPLE_SIZE, SAMPLE_SIZE - dz); row++) {
                System.arraycopy(cells, (row + dz) * SAMPLE_SIZE + Math.max(0, dx),
                        scratch, row * SAMPLE_SIZE + Math.max(0, -dx), width);
            }
        }
        var previous = cells;
        cells = scratch;
        scratch = previous;
        originX = x;
        originZ = z;
    }

    /** ClientLevel access stays on the client thread and never requests missing chunks. */
    boolean scan(ClientLevel level, int cx, int cy, int cz, int now, boolean levelChanged) {
        if (!schedule.advance(now, levelChanged, cx, cy, cz)) return false;
        boolean changed = schedule.reset || schedule.x != originX || schedule.z != originZ;
        if (changed) recenter(schedule.x, schedule.z, schedule.reset);
        int left = originX - SAMPLE_RANGE;
        int top = originZ - SAMPLE_RANGE;
        int first = top + schedule.first;
        int end = top + schedule.end;
        for (int czChunk = first >> 4; czChunk <= (end - 1) >> 4; czChunk++) {
            for (int cxChunk = left >> 4; cxChunk <= (left + SAMPLE_SIZE - 1) >> 4; cxChunk++) {
                LevelChunk chunk = level.getChunkSource().getChunk(cxChunk, czChunk, ChunkStatus.FULL, false);
                int startX = Math.max(left, cxChunk * 16);
                int endX = Math.min(left + SAMPLE_SIZE, cxChunk * 16 + 16);
                int startZ = Math.max(first, czChunk * 16);
                int endZ = Math.min(end, czChunk * 16 + 16);
                for (int z = startZ; z < endZ; z++) {
                    int rowOffset = (z - top) * SAMPLE_SIZE - left;
                    for (int x = startX; x < endX; x++) {
                        byte next = chunk == null ? UNKNOWN : sample(chunk, level, x, schedule.y, z);
                        if (cells[rowOffset + x] != next) {
                            cells[rowOffset + x] = next;
                            changed = true;
                        }
                    }
                }
            }
        }
        return changed;
    }

    /**
     * Render a smooth, player-heading-up circular CS2 tactical map directly into the NativeImage.
     * Forward is always straight UP (-py); Right is always straight RIGHT (+px).
     */
    void renderRotated(NativeImage image, int radius, double scale, double viewX, double viewZ, float yawRad) {
        int size = 2 * radius + 1;
        double sin = Math.sin(yawRad);
        double cos = Math.cos(yawRad);
        // Forward F = (-sin, +cos), Right R = (-cos, -sin)
        double r2Outer = (radius + 0.35) * (radius + 0.35);
        double r2Ring = (radius - 1.25) * (radius - 1.25);
        double r2InnerRing = (radius - 2.2) * (radius - 2.2);
        double fovMaxR2 = (radius * 0.72) * (radius * 0.72);
        double fovCosHalf = RadarSight.MIN_LOOK_DOT; // same half-angle as server spotting

        for (int py = 0; py < size; py++) {
            double dyScreen = radius - py; // positive = UP (forward)
            for (int px = 0; px < size; px++) {
                double dxScreen = px - radius; // positive = RIGHT
                double d2 = dxScreen * dxScreen + dyScreen * dyScreen;
                int argb;
                if (d2 > r2Outer) {
                    argb = 0x00000000;
                } else if (d2 >= r2Ring) {
                    argb = 0xd80b1016; // crisp dark outer rim
                } else if (d2 >= r2InnerRing) {
                    argb = 0xe69eb4c4; // clean CS2 metallic inner rim
                } else {
                    double rightBlocks = dxScreen / scale;
                    double fwdBlocks = dyScreen / scale;
                    double wx = viewX + rightBlocks * (-cos) + fwdBlocks * (-sin);
                    double wz = viewZ + rightBlocks * (-sin) + fwdBlocks * (cos);
                    int gx = Mth.floor(wx) - (originX - SAMPLE_RANGE);
                    int gz = Mth.floor(wz) - (originZ - SAMPLE_RANGE);
                    argb = colorAtCell(gx, gz, Mth.floor(wx), Mth.floor(wz));

                    // Subtle CS2 translucent FOV cone pointing straight up from center.
                    if (dyScreen > 2.0 && d2 < fovMaxR2) {
                        double dist = Math.sqrt(d2);
                        if (dyScreen / dist >= fovCosHalf) {
                            double fade = 1.0 - dist / (radius * 0.72);
                            argb = blendWhite(argb, (float) (0.20 * fade));
                        }
                    }
                }
                // NativeImage uses ABGR byte order.
                image.setPixelRGBA(px, py, toAbgr(argb));
            }
        }
    }

    private int colorAtCell(int gx, int gz, int worldX, int worldZ) {
        if (gx < 1 || gx >= SAMPLE_SIZE - 1 || gz < 1 || gz >= SAMPLE_SIZE - 1) {
            return 0xd8121820;
        }
        int idx = gz * SAMPLE_SIZE + gx;
        byte cell = cells[idx];
        if (cell == UNKNOWN || cell == VOID) return 0xd8121820;
        if (cell == WALL) {
            // Paint crisp CS2 wall outline on wall cells directly bordering any walkable cell.
            if (isWalkable(cells[idx - 1]) || isWalkable(cells[idx + 1])
                    || isWalkable(cells[idx - SAMPLE_SIZE]) || isWalkable(cells[idx + SAMPLE_SIZE])) {
                return 0xf2d2dfe8;
            }
            return 0xe21c242d;
        }
        if (cell == LOWER) {
            // Subtle dark diagonal pattern to separate drop-offs / lower levels from solid walls.
            return ((worldX + worldZ) & 1) == 0 ? 0xd2232f3a : 0xd21d2730;
        }
        if (cell == DOOR) {
            return 0xeb8da4b4;
        }
        if (cell == RAMP) {
            // Warm bright stair/ramp tint with subtle step highlight.
            return ((worldX ^ worldZ) & 1) == 0 ? 0xee7c8f9c : 0xee6d808d;
        }
        // Walkable floor: clean high-contrast CS2 tactical slate, slightly shaded by local +/-2 elevation.
        int shade = (cell + 2) * 7; // 0..28
        int r = Math.min(255, 0x4b + shade);
        int g = Math.min(255, 0x5b + shade);
        int b = Math.min(255, 0x68 + shade);
        // Subtle step border where floor elevation jumps sharply (>= 2 blocks) next to drop/lower.
        if (isDropEdge(cell, cells[idx - 1]) || isDropEdge(cell, cells[idx + 1])
                || isDropEdge(cell, cells[idx - SAMPLE_SIZE]) || isDropEdge(cell, cells[idx + SAMPLE_SIZE])) {
            return 0xeaa2b3bf;
        }
        return 0xe8000000 | (r << 16) | (g << 8) | b;
    }

    static boolean isWalkable(byte cell) {
        return cell >= -2 || cell == RAMP || cell == DOOR;
    }

    private static boolean isDropEdge(byte floor, byte neighbour) {
        return neighbour == LOWER || neighbour == VOID || (neighbour >= -2 && Math.abs(floor - neighbour) >= 2);
    }

    private static int blendWhite(int argb, float amount) {
        int a = (argb >>> 24) & 0xff;
        int r = (argb >>> 16) & 0xff;
        int g = (argb >>> 8) & 0xff;
        int b = argb & 0xff;
        r = Math.min(255, r + Math.round((255 - r) * amount));
        g = Math.min(255, g + Math.round((255 - g) * amount));
        b = Math.min(255, b + Math.round((255 - b) * amount));
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    private static int toAbgr(int argb) {
        return (argb & 0xff00ff00) | ((argb >>> 16) & 0xff) | ((argb & 0xff) << 16);
    }

    /**
     * Pure classification helper so offline unit tests can assert stair/ramp/door/wall semantics.
     *
     * @param dyRelative elevation offset of the walkable feet block relative to viewer Y (-2..+2)
     * @param isRampBlock whether the feet or floor block is a stair/slab/ramp
     * @param isDoorBlock whether the feet block is a doorway/trapdoor
     */
    static byte classifyColumn(boolean hasFloorInRange, int dyRelative, boolean isRampBlock,
                               boolean isDoorBlock, boolean hasLowerFloor) {
        if (hasFloorInRange) {
            if (isDoorBlock) return DOOR;
            if (isRampBlock || Math.abs(dyRelative) >= 1) return RAMP;
            return (byte) Mth.clamp(dyRelative, -2, 2);
        }
        return hasLowerFloor ? LOWER : WALL;
    }

    /**
     * Floor-adaptive column sampler around viewer eye/feet Y.
     * Searches dy in {0, +1, -1, +2, -2} for a valid 2-block-tall standable space so stairs,
     * slabs, elevated ledges, and doorways render as passable routes instead of false walls.
     */
    private byte sample(LevelChunk chunk, ClientLevel level, int x, int y, int z) {
        // Order prioritizes same level, then gentle step up/down (stairs/ramps), then +/-2 ledges.
        for (int dy : OFFSETS) {
            int feetY = y + dy;
            BlockState below = stateAt(chunk, x, feetY - 1, z);
            BlockState feet = stateAt(chunk, x, feetY, z);
            BlockState head = stateAt(chunk, x, feetY + 1, z);

            boolean door = isDoorLike(feet) || isDoorLike(head);
            boolean ramp = isRampLike(feet) || isRampLike(below);
            boolean feetPassable = door || ramp || !isOpaqueBlocker(feet, level, x, feetY, z);
            boolean headPassable = door || !isOpaqueBlocker(head, level, x, feetY + 1, z);
            boolean hasSupport = ramp || isSupportFloor(below, level, x, feetY - 1, z);

            if (hasSupport && feetPassable && headPassable) {
                if (door) return DOOR;
                if (ramp) return RAMP;
                return (byte) Mth.clamp(dy, -2, 2);
            }
        }

        // Check if there is a solid wall blocking head/chest at current floor.
        boolean bodyBlocked = isOpaqueBlocker(stateAt(chunk, x, y, z), level, x, y, z)
                || isOpaqueBlocker(stateAt(chunk, x, y + 1, z), level, x, y + 1, z);
        if (bodyBlocked) return WALL;

        // Open air at current level: check if there's a lower floor 3..6 blocks below.
        for (int dy = -3; dy >= -6; dy--) {
            if (isSupportFloor(stateAt(chunk, x, y + dy, z), level, x, y + dy, z)) {
                return LOWER;
            }
        }
        return VOID;
    }

    private BlockState stateAt(LevelChunk chunk, int x, int y, int z) {
        pos.set(x, y, z);
        return chunk.getBlockState(pos);
    }

    private static boolean isDoorLike(BlockState state) {
        return state.getBlock() instanceof DoorBlock || state.getBlock() instanceof TrapDoorBlock
                || state.is(BlockTags.DOORS);
    }

    private static boolean isRampLike(BlockState state) {
        return state.getBlock() instanceof StairBlock || state.getBlock() instanceof SlabBlock
                || state.is(BlockTags.STAIRS) || state.is(BlockTags.SLABS);
    }

    private boolean isSupportFloor(BlockState state, ClientLevel level, int x, int y, int z) {
        if (state.isAir()) return false;
        pos.set(x, y, z);
        return !state.getCollisionShape(level, pos).isEmpty();
    }

    private boolean isOpaqueBlocker(BlockState state, ClientLevel level, int x, int y, int z) {
        if (state.isAir() || isDoorLike(state) || isRampLike(state)) return false;
        pos.set(x, y, z);
        var shape = state.getCollisionShape(level, pos);
        if (shape.isEmpty()) return false;
        // Thin carpets / pressure plates / low decorative trim (< 0.45 block tall) do not block passage.
        return shape.max(net.minecraft.core.Direction.Axis.Y) >= 0.45;
    }
}
