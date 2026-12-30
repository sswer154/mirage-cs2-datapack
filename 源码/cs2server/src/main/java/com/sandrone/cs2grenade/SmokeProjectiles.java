package com.sandrone.cs2grenade;

import java.util.IdentityHashMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.ProjectileImpactEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

/** Vanilla and modded projectiles (including bot rounds). Slow TaCZ rounds also record crossings. */
final class SmokeProjectiles {
    private static final IdentityHashMap<Projectile, Vec3> starts = new IdentityHashMap<>();

    static void start(EntityTickEvent.Pre event) {
        if (!GrenadeManager.trackingSmoke() || !(event.getEntity() instanceof Projectile p)
                || !(p.level() instanceof ServerLevel)) return;
        double speed2 = p.getDeltaMovement().lengthSqr();
        if (!track(speed2, p instanceof com.tacz.guns.entity.EntityKineticBullet)) return;
        starts.put(p, p.position());
    }

    static boolean track(double speed2, boolean round) {
        return Double.isFinite(speed2) && speed2 >= (round ? 1.e-8 : 3.24);
    }

    static void impact(ProjectileImpactEvent event) {
        if (starts.isEmpty() || !(event.getProjectile().level() instanceof ServerLevel level)) return;
        var from = starts.remove(event.getProjectile());
        if (from != null) GrenadeManager.traceSmoke(level, event.getProjectile(), from, event.getRayTraceResult().getLocation());
    }

    static void end(EntityTickEvent.Post event) {
        if (starts.isEmpty() || !(event.getEntity() instanceof Projectile p)) return;
        var from = starts.remove(p);
        if (from == null || !(p.level() instanceof ServerLevel level)) return;
        Vec3 to = p.position();
        double length = from.distanceToSqr(to);
        if (length < 1e-8 || length > 256 * 256) return;
        // Some custom rounds advance their last position past the block after discarding.
        if (p.isRemoved() && level.hasChunkAt(net.minecraft.core.BlockPos.containing(to))) {
            to = level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p)).getLocation();
        }
        GrenadeManager.traceSmoke(level, p, from, to);
    }

    static Vec3 segmentStart(Projectile round) {
        return starts.getOrDefault(round, round.position());
    }

    static void clear() { if (!starts.isEmpty()) starts.clear(); }
}
