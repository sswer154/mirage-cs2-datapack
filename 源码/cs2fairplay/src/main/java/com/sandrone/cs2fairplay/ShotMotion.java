package com.sandrone.cs2fairplay;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.Vec3;

/** Keep a player's ground strafe from adding a second, range-dependent sideways deflection. */
public final class ShotMotion {
    private static final double MAX_GROUND_SPEED_SQR = 0.5 * 0.5;

    private ShotMotion() {}

    public static Vec3 inherited(Projectile projectile, Entity owner, Vec3 motion) {
        if (!(projectile instanceof CoveredHit.Bullet bullet) || bullet.cs2fairplay$explosive()
                || !(owner instanceof ServerPlayer shooter) || !shooter.onGround() || shooter.isPassenger()
                || shooter.isSwimming() || shooter.isFallFlying() || projectile.getOwner() != shooter
                || !shooter.server.isSameThread() || motion.horizontalDistanceSqr() < 1.0E-10
                || !MatchFairPlay.liveCompetitor(shooter)) return motion;
        return alongShot(motion, projectile.getDeltaMovement());
    }

    static Vec3 alongShot(Vec3 motion, Vec3 fired) {
        // Use the actual shot AFTER spread, never the crosshair or a potential victim.
        // Keep the forward and vertical components. Leave launches and near-vertical shots alone.
        double lengthSqr = fired.horizontalDistanceSqr();
        if (motion.horizontalDistanceSqr() > MAX_GROUND_SPEED_SQR || !(lengthSqr > 1.0E-8)) return motion;
        double scale = (motion.x * fired.x + motion.z * fired.z) / lengthSqr;
        return new Vec3(fired.x * scale, motion.y, fired.z * scale);
    }
}
