package com.sandrone.cs2footsteps.audio;

import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

public final class Acoustics {
    private record Key(BlockPos ear, BlockPos source) {}
    private record Result(long tick, double wall, double room) {}
    private static final Map<Key, Result> CACHE = new HashMap<>();
    private static ClientLevel world;
    private static long budgetTick = Long.MIN_VALUE;
    private static int budget;

    private Acoustics() {}

    public record Mix(double direct, double cutoff, double reflections) {}

    public static void clear() {
        CACHE.clear();
        world = null;
        budgetTick = Long.MIN_VALUE;
    }

    public static Mix mix(ClientLevel level, Camera camera, Vec3 pos) {
        long tick = level.getGameTime();
        if (world != level) {
            CACHE.clear();
            world = level;
            budgetTick = Long.MIN_VALUE;
        }
        if (budgetTick != tick) {
            budgetTick = tick;
            budget = 8;
            if (tick % 20 == 0) CACHE.entrySet().removeIf(row -> tick - row.getValue().tick > 12);
        }
        var ear = camera.getPosition();
        var source = BlockPos.containing(pos);
        var key = new Key(BlockPos.containing(ear), source);
        var cached = CACHE.get(key);
        if (cached == null || tick - cached.tick > 3) {
            double room = room(level, key.ear);
            if (budget > 0 && level.hasChunkAt(key.ear) && level.hasChunkAt(source)) {
                budget--;
                var hit = level.clip(new ClipContext(ear, pos.add(0, .05, 0), ClipContext.Block.COLLIDER,
                        ClipContext.Fluid.NONE, CollisionContext.empty()));
                double wall = 0;
                if (hit.getType() == HitResult.Type.BLOCK && hit.getLocation().distanceToSqr(pos) > .16) {
                    wall = level.getBlockState(hit.getBlockPos()).isSolidRender(level, hit.getBlockPos()) ? 1 : .4;
                }
                cached = new Result(tick, wall, room);
                if (CACHE.size() < 128 || CACHE.containsKey(key)) CACHE.put(key, cached);
            } else if (cached == null) cached = new Result(tick, 0, room);
        }
        return new Mix(1 - .43 * cached.wall, 20000 - 18500 * cached.wall, cached.room);
    }

    public static boolean nearHardSurface(ClientLevel level, Vec3 origin) {
        var center = BlockPos.containing(origin);
        for (var pos : BlockPos.betweenClosed(center.offset(-1, -1, -1), center.offset(1, 1, 1))) {
            if (!level.hasChunkAt(pos) || Vec3.atCenterOf(pos).distanceToSqr(origin) > 2.25) continue;
            var block = level.getBlockState(pos);
            if (!block.isSolidRender(level, pos)) continue;
            var sound = block.getSoundType();
            if (sound == net.minecraft.world.level.block.SoundType.STONE || sound == net.minecraft.world.level.block.SoundType.DEEPSLATE
                    || sound == net.minecraft.world.level.block.SoundType.TUFF) return true;
        }
        return false;
    }

    private static double room(ClientLevel level, BlockPos ear) {
        if (!level.hasChunkAt(ear) || level.canSeeSky(ear)) return 0;
        for (int h = 1; h <= 8; h++) {
            var above = ear.above(h);
            if (level.getBlockState(above).isSolidRender(level, above)) return h <= 3 ? .2 : .28;
        }
        return .08;
    }
}