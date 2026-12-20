package com.sandrone.scorchwing;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Server-side movement for the winch and hunter on the Rainport roof. */
final class PortMovement {
    private PortMovement() {}

    // Test the whole swept volume. A clear endpoint alone can miss thin railings.
    private static boolean clear(ServerLevel level, Entity entity, Vec3 next) {
        return PortField.inside(level,next) && level.noCollision(entity,
            entity.getBoundingBox().expandTowards(next.subtract(entity.position())));
    }

    static boolean pull(ServerLevel level, PortMob caster, ServerPlayer target) {
        if (target.level() != level || caster.level() != level || !PortField.player(target)
                || target.isPassenger() || target.isSleeping() || !caster.hasLineOfSight(target)) return false;
        Vec3 toward = caster.position().subtract(target.position());
        double distance = toward.horizontalDistance();
        if (distance <= 1.6) return false;
        Vec3 next = target.position().add(Arena.planar(toward).scale(Math.min(.25, distance - 1.6)));
        if (!clear(level, target, next)) return false;
        // Require support near the centre of the feet, not just a toe over a ledge.
        AABB feet = new AABB(next.x-.1, next.y-.08, next.z-.1, next.x+.1, next.y, next.z+.1);
        if (level.noBlockCollision(target, feet) || level.containsAnyLiquid(feet)
                || PortHazards.danger(level, next)) return false;
        for (PortMob other : level.getEntitiesOfClass(PortMob.class, target.getBoundingBox().inflate(7))) {
            if (other != caster && other.fuseDanger(next)) return false;
        }
        target.setDeltaMovement(Vec3.ZERO);
        // ServerPlayer sends an absolute position correction while preserving the player's aim.
        target.teleportTo(next.x, next.y, next.z);
        return true;
    }

    static boolean leap(ServerLevel level, PortMob hunter, Vec3 origin, Vec3 dest, int age) {
        if (age < 1 || age > 11 || !PortField.inside(level,origin) || !PortField.inside(level,dest)) return false;
        // Integer samples at ticks 5 and 6 both reach 1.3 blocks above the chord.
        double lift = 1.3 * age * (11 - age) / 30.0;
        Vec3 next = age == 11 ? dest : origin.lerp(dest, age / 11.0).add(0, lift, 0);
        if (!clear(level, hunter, next)) return false;
        hunter.setPos(next);
        return true;
    }

    static void flank(ServerLevel level, PortMob hunter, ServerPlayer target) {
        Vec3 forward = Vec3.directionFromRotation(0, target.getYRot());
        Vec3 rear = target.position().subtract(forward.scale(3));
        // Stable preference across replans, with a mirrored route if a pillar blocks the flank.
        Vec3 side = new Vec3(-forward.z, 0, forward.x).scale((hunter.getId() & 1) == 0 ? 4 : -4);
        if (approach(level, hunter, target, rear.add(side))
                || approach(level, hunter, target, rear.subtract(side))) return;
        // At the rim both rear options may be outside. Close on the target until a flank opens.
        var navigation = hunter.getNavigation();
        Path direct = navigation.createPath(target, 1);
        if (inside(hunter, direct)) navigation.moveTo(direct, 1.1);
        else navigation.stop();
    }

    private static boolean approach(ServerLevel level, PortMob hunter, ServerPlayer target, Vec3 point) {
        Vec3 feet = new Vec3(point.x, target.getY(), point.z);
        if (!PortField.inside(level,feet) || !level.noCollision(hunter,
                hunter.getBoundingBox().move(feet.subtract(hunter.position())))) return false;
        Vec3 eye = feet.add(0, hunter.getEyeHeight(), 0);
        if (level.clip(new ClipContext(eye, target.getEyePosition(), ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, hunter)).getType() != HitResult.Type.MISS) return false;
        var navigation = hunter.getNavigation();
        Path path = navigation.createPath(BlockPos.containing(feet), 0);
        return inside(hunter, path) && path.canReach() && navigation.moveTo(path, 1.1);
    }

    private static boolean inside(PortMob hunter, Path path) {
        if (path == null || path.isDone()) return false;
        for (int i = path.getNextNodeIndex(); i < path.getNodeCount(); i++) {
            if (!PortField.inside((ServerLevel)hunter.level(),path.getEntityPosAtNode(hunter, i))) return false;
        }
        return true;
    }
}
