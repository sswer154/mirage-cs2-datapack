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
    private static final double LISTENER_SHARE = .15;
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
            // The source supplies the main reflections. Only a small part belongs to the camera's room.
            double room = room(level, source);
            if (!source.equals(key.ear)) {
                room += LISTENER_SHARE * (room(level, key.ear) - room);
            }
            if (budget > 0 && level.hasChunkAt(key.ear) && level.hasChunkAt(source)) {
                budget--;
                var direction = pos.subtract(ear);
                double wall = 0;
                if (direction.lengthSqr() > 1e-6) {
                    var unit = direction.normalize();
                    var right = unit.cross(new Vec3(0, 1, 0));
                    if (right.lengthSqr() < 1e-6) right = unit.cross(new Vec3(1, 0, 0));
                    right = right.normalize();
                    var up = right.cross(unit).normalize();
                    int blocked = 0;
                    for (int i = 0; i < 5; i++) {
                        double side = switch (i) { case 1 -> .35; case 2 -> -.35; default -> 0; };
                        double rise = switch (i) { case 3 -> .35; case 4 -> -.35; default -> 0; };
                        var end = pos.add(right.scale(side)).add(up.scale(rise)).add(0, .05, 0);
                        var hit = level.clip(new ClipContext(ear, end, ClipContext.Block.COLLIDER,
                                ClipContext.Fluid.NONE, CollisionContext.empty()));
                        if (hit.getType() == HitResult.Type.BLOCK && hit.getLocation().distanceToSqr(end) > .16
                                && level.getBlockState(hit.getBlockPos()).isSolidRender(level, hit.getBlockPos())) blocked++;
                    }
                    wall = blocked / 5.0;
                }
                cached = new Result(tick, wall, room);
                if (CACHE.size() < 128 || CACHE.containsKey(key)) CACHE.put(key, cached);
            } else {
                // Reuse only the last wall estimate. Retry the rays on the next tick.
                cached = new Result(tick, cached == null ? 0 : cached.wall, room);
            }
        }
        // 部分遮挡只做轻微低通与音量损失，完全遮挡才接近隔墙；室内混响按遮挡比例叠加。
        return new Mix(1 - .3 * cached.wall, 20000 - 14000 * cached.wall * cached.wall, cached.room * (.3 + .7 * cached.wall));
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

    private static double room(ClientLevel level, BlockPos position) {
        if (!level.hasChunkAt(position) || level.canSeeSky(position)) return 0;
        for (int h = 1; h <= 8; h++) {
            var above = position.above(h);
            if (level.getBlockState(above).isSolidRender(level, above)) return h <= 3 ? .2 : .28;
        }
        return .08;
    }
}