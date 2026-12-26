package com.sandrone.cs2fairplay;

import com.tacz.guns.util.block.BlockRayTrace;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Direction.Axis;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

/** A conservative veto on historical-only TaCZ hits. Never create a hit or undo damage. */
public final class CoveredHit {
    private static final double EPS = 1.0E-6;
    private static final int MAX_FACE_CELLS = 16;

    /** Implemented only by TaCZ kinetic bullets. Explosive projectiles keep their own impact rules. */
    public interface Bullet {
        boolean cs2fairplay$explosive();
    }

    private CoveredHit() {}

    public static boolean reject(Projectile bullet, ServerPlayer target, Vec3 start, Vec3 end) {
        if (!(bullet instanceof Bullet shot) || shot.cs2fairplay$explosive()
                || !(bullet.getOwner() instanceof ServerPlayer shooter) || target.level() != bullet.level()
                || !target.server.isSameThread()) return false;

        // Keep TaCZ's standing head allowance. 'end' already stops at the first bullet-blocking surface.
        var body = target.getBoundingBox().expandTowards(0, target.isCrouching() ? 0 : 0.0625, 0);
        if (body.contains(start) || body.contains(end) || body.clip(start, end).isPresent()
                || !MatchFairPlay.competitiveOpponents(shooter, target)) return false;

        var center = body.getCenter();
        // Do not trace across teleports or exceptional, very long segments.
        if (start.distanceToSqr(center) > 128 * 128) return false;
        BlockHitResult wall = trace(bullet, start, center);
        if (wall == null || wall.getType() != HitResult.Type.BLOCK || wall.isInside()) return false;
        Direction face = wall.getDirection();
        return covers(start, body, wall.getBlockPos(), face, pos -> blocks(bullet, pos, face));
    }

    private static BlockHitResult trace(Projectile bullet, Vec3 from, Vec3 to) {
        return BlockRayTrace.rayTraceBlocks(bullet.level(),
                new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, bullet));
    }

    private static boolean blocks(Projectile bullet, BlockPos pos, Direction face) {
        var level = bullet.level();
        if (!level.hasChunkAt(pos)) return false;
        var shape = level.getBlockState(pos).getCollisionShape(level, pos, CollisionContext.of(bullet));
        if (!Block.isShapeFullBlock(shape)) return false;
        // A full cube can still be in TaCZ's pass-through list or bullet-ignore tag.
        var center = Vec3.atCenterOf(pos);
        var result = trace(bullet, center.relative(face, 0.501), center);
        return result != null && result.getType() == HitResult.Type.BLOCK && result.getBlockPos().equals(pos);
    }

    /**
     * Project the entire current box from this segment's origin onto the entrance face of the wall.
     * The extrema occur at the near/far corners. Require a solid tile at EVERY cell of the enclosing
     * rectangle, even at seams. A gap, grazing angle or uncertain contact leaves TaCZ's result intact.
     */
    static boolean covers(Vec3 origin, AABB body, BlockPos wall, Direction face, Predicate<BlockPos> solid) {
        Axis depth = face.getAxis();
        Axis u = depth == Axis.X ? Axis.Z : Axis.X;
        Axis v = depth == Axis.Y ? Axis.Z : Axis.Y;
        int sign = face.getAxisDirection().getStep();
        double plane = wall.get(depth) + (sign > 0 ? 1 : 0);
        double distance = (origin.get(depth) - plane) * sign;
        double near = (plane - (sign > 0 ? body.max(depth) : body.min(depth))) * sign;
        double far = (plane - (sign > 0 ? body.min(depth) : body.max(depth))) * sign;
        if (!(distance > EPS && near > EPS && far >= near)) return false;
        double a = distance / (distance + near), b = distance / (distance + far);
        int left = lower(origin.get(u), body.min(u), a, b);
        int right = upper(origin.get(u), body.max(u), a, b);
        int bottom = lower(origin.get(v), body.min(v), a, b);
        int top = upper(origin.get(v), body.max(v), a, b);
        if ((long) (right - left + 1) * (top - bottom + 1) > MAX_FACE_CELLS) return false;
        for (int i = left; i <= right; i++) {
            for (int j = bottom; j <= top; j++) {
                BlockPos tile = switch (depth) {
                    case X -> new BlockPos(wall.getX(), j, i);
                    case Y -> new BlockPos(i, wall.getY(), j);
                    case Z -> new BlockPos(i, j, wall.getZ());
                };
                if (!solid.test(tile)) return false;
            }
        }
        return true;
    }

    private static int lower(double from, double to, double a, double b) {
        return Mth.floor(from + Math.min((to - from) * a, (to - from) * b) - EPS);
    }

    private static int upper(double from, double to, double a, double b) {
        return Mth.floor(from + Math.max((to - from) * a, (to - from) * b) + EPS);
    }
}
