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
    private record Room(double amount, double size) {}
    private record Result(long tick, double wall, double room, double roomSize) {}
    private static final Map<Key, Result> CACHE = new HashMap<>();
    private static ClientLevel world;
    private static long budgetTick = Long.MIN_VALUE;
    private static int budget;

    private Acoustics() {}

    public record Mix(double direct, double cutoff, double reflections, double roomSize) {
        public Mix(double direct, double cutoff, double reflections) {
            this(direct, cutoff, reflections, reflections > 0 ? 0.55 : 0.0);
        }
    }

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
            // The source supplies the main reflections. Outdoor sources stay dry (#1016 / #1070).
            Room sourceRoom = roomProfile(level, source);
            double room = sourceRoom.amount();
            double roomSize = sourceRoom.size();
            if (room > 0 && !source.equals(key.ear)) {
                Room earRoom = roomProfile(level, key.ear);
                room += LISTENER_SHARE * (earRoom.amount() - room);
                if (earRoom.size() > 0) roomSize += LISTENER_SHARE * (earRoom.size() - roomSize);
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
                cached = new Result(tick, wall, room, roomSize);
                if (CACHE.size() < 128 || CACHE.containsKey(key)) CACHE.put(key, cached);
            } else {
                // Reuse only the last wall estimate. Retry the rays on the next tick.
                cached = new Result(tick, cached == null ? 0 : cached.wall, room, roomSize);
            }
        }
        // 部分遮挡只做轻微低通与音量损失，完全遮挡才接近隔墙；同室无遮挡即保留清晰房间感，室外保持干燥。
        double reflections = cached.room * (.68 + .32 * cached.wall);
        return new Mix(1 - .3 * cached.wall, 20000 - 14000 * cached.wall * cached.wall, reflections, cached.roomSize);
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

    private static Room roomProfile(ClientLevel level, BlockPos position) {
        if (!level.hasChunkAt(position) || level.canSeeSky(position)) return new Room(0, 0);
        int ceiling = 0;
        for (int h = 1; h <= 8; h++) {
            var above = position.above(h);
            if (level.getBlockState(above).isSolidRender(level, above)) {
                ceiling = h;
                break;
            }
        }
        if (ceiling == 0) return new Room(.14, .30);
        BlockPos probe = position.above();
        int n = wallDistance(level, probe, 0, -1);
        int s = wallDistance(level, probe, 0, 1);
        int e = wallDistance(level, probe, 1, 0);
        int w = wallDistance(level, probe, -1, 0);
        int closed = (n > 0 ? 1 : 0) + (s > 0 ? 1 : 0) + (e > 0 ? 1 : 0) + (w > 0 ? 1 : 0);
        boolean corridor = (n > 0 && s > 0 && n + s <= 5 && (e == 0 || w == 0 || e + w >= 8))
                || (e > 0 && w > 0 && e + w <= 5 && (n == 0 || s == 0 || n + s >= 8));
        double avgDist = closed == 0 ? 6.0
                : ((n > 0 ? n : 0) + (s > 0 ? s : 0) + (e > 0 ? e : 0) + (w > 0 ? w : 0)) / (double) closed;
        if (ceiling >= 4) {
            double amount = closed >= 2 ? .46 : .40;
            double size = Math.clamp(.68 + (ceiling - 4) * .06 + (avgDist >= 4 ? .08 : 0), .68, 1.0);
            return new Room(amount, size);
        }
        if (corridor) return new Room(.36, .52);
        if (closed >= 3 && avgDist <= 3.5) return new Room(.30, .32);
        return new Room(.34, .44);
    }

    private static int wallDistance(ClientLevel level, BlockPos origin, int dx, int dz) {
        for (int step = 1; step <= 6; step++) {
            var pos = origin.offset(dx * step, 0, dz * step);
            if (!level.hasChunkAt(pos)) return 0;
            if (level.getBlockState(pos).isSolidRender(level, pos)) return step;
        }
        return 0;
    }
}