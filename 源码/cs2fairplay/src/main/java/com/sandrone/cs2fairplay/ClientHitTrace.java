package com.sandrone.cs2fairplay;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

final class ClientHitTrace {
    private ClientHitTrace() {}

    static boolean report(Projectile shot) {
        var mc = Minecraft.getInstance();
        if (mc.player == null || shot.getOwner() != mc.player || mc.getConnection() == null
                || !NetworkRegistry.hasChannel(mc.getConnection(), HitClaim.TYPE.id())) return false;
        var claim = trace(shot);
        if (claim == null) return false;
        PacketDistributor.sendToServer(claim);
        return true;
    }

    static HitClaim trace(Projectile shot) {
        Vec3 start = shot.position(), end = start.add(shot.getDeltaMovement());
        if (start.distanceToSqr(end) > 256 * 256) return null;
        end = shot.level().clip(new ClipContext(start, end, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, shot)).getLocation();
        HitClaim nearest = null;
        for (Entity entity : shot.level().getEntities(shot, new AABB(start, end).inflate(.01))) {
            // TrainingBot is sent as a vanilla vindicator. Only the server can identify it.
            if (entity == shot.getOwner() || !entity.isAlive() || !entity.isPickable() || entity.isSpectator()
                    || !(entity instanceof Player || entity.getType() == EntityType.VINDICATOR
                    || LagCompensation.isPracticeTarget(entity))) continue;
            Vec3 hit = entity.getBoundingBox().clip(start, end).orElse(null);
            if (hit == null) continue;
            nearest = new HitClaim(shot.getId(), entity.getId(), hit, entity.position(),
                    Math.abs(hit.y - entity.getEyeY()) < .25);
            end = hit;
        }
        return nearest;
    }
}
