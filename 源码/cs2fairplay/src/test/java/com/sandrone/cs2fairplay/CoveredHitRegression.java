package com.sandrone.cs2fairplay;

import java.util.HashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

final class CoveredHitRegression {
    private static void check(boolean pass, String label) {
        if (!pass) throw new AssertionError(label);
    }

    static void verify() {
        BlockPos wall = new BlockPos(0, 1, 4);
        Vec3 eye = new Vec3(0.5, 1.6, 0.5);
        AABB body = new AABB(0.2, 0, 5.1, 0.8, 1.8625, 5.7);
        var cells = new HashSet<BlockPos>();
        check(CoveredHit.covers(eye, body, wall, Direction.NORTH, cells::add)
                && cells.equals(java.util.Set.of(wall, wall.below())), "solid two-block wall");
        check(!CoveredHit.covers(eye, body, wall, Direction.NORTH, wall::equals), "leg gap");
        check(!CoveredHit.covers(eye, body, wall, Direction.NORTH, wall.below()::equals), "head visible");
        check(!CoveredHit.covers(eye, body.move(0.6, 0, 0), wall, Direction.NORTH, cells::contains),
                "center behind cover but shoulder exposed");
        check(!CoveredHit.covers(eye, body.move(0, 0, -1.2), wall, Direction.NORTH, pos -> true),
                "current box crosses plane");
        check(!CoveredHit.covers(eye, body, wall, Direction.SOUTH, pos -> true), "wrong side of face");
        check(!CoveredHit.covers(eye, body.inflate(12, 0, 0), wall, Direction.NORTH, pos -> {
            throw new AssertionError("projection budget must be checked before block access");
        }), "bounded scan");
        for (var face : Direction.values()) {
            var block = new BlockPos(-7, -30, -11);
            var center = Vec3.atCenterOf(block);
            var from = center.relative(face, 8);
            var target = AABB.ofSize(center.relative(face.getOpposite(), 2), 0.6, 0.6, 0.6);
            check(CoveredHit.covers(from, target, block, face, block::equals), "negative coordinates " + face);
            check(!CoveredHit.covers(from, target, block, face, pos -> false), "pass-through " + face);
        }
    }
}
