package com.sandrone.cs2ai;

import com.sandrone.cs2grenade.GrenadeManager;
import java.util.ArrayList;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

/** Per-observer snapshot. Environmental hazards affect either team. */
final class DangerZone {
    enum Kind { FIRE, SMOKE, BLAST }
    record Area(Kind kind, Vec3 center, double radius, int expires) {
        double cost(Vec3 start, Vec3 end, int now) {
            if (now >= expires || radius <= 0) return 0;
            Vec3 segment = end.subtract(start);
            double t = Math.clamp(center.subtract(start).dot(segment) / Math.max(.001, segment.lengthSqr()), 0, 1);
            double depth = radius - start.add(segment.scale(t)).distanceTo(center);
            if (depth <= 0) return 0;
            if (start.distanceToSqr(center) <= radius * radius && end.distanceToSqr(center) > radius * radius && t == 0) return 0;
            return (kind == Kind.SMOKE ? 3 : 18) * depth / radius;
        }
    }
    private final ArrayList<Area> smoke = new ArrayList<>();
    private int refresh;
    private Area blast, fire;
    void observe(ServerLevel level, Vec3 feet, int now) {
        if (now < refresh) {
            if (!smoke.isEmpty() && !GrenadeManager.hasActiveSmoke(level)) {
                smoke.clear();
                refresh = now;
            }
            return;
        }
        refresh = now + 5;
        smoke.clear();
        for (var s : GrenadeManager.activeSmokeVolumes(level)) {
            Vec3 center = new Vec3(s.x(), s.y(), s.z());
            // activeSmokeVolumes already applies the configured fade. This is only a soft route cost.
            if (s.remainingTicks() > 0 && feet.distanceToSqr(center) < 64 * 64)
                smoke.add(new Area(Kind.SMOKE, center, s.radius(), Math.min(refresh, now + s.remainingTicks())));
        }
    }
    void burning(Vec3 feet, int now) { fire = new Area(Kind.FIRE, feet, 1.5, now + 10); }
    void threat(GrenadeManager.BotThreat seen, int now) {
        blast = seen == null || seen.flash() ? null :
                new Area(Kind.BLAST, seen.position(), seen.radius(), now + Math.max(1, seen.ticks()));
    }
    double cost(Vec3 start, Vec3 end, int now) {
        return cost(start, end, now, false);
    }
    double cost(Vec3 start, Vec3 end, int now, boolean smokeAlreadyAvoided) {
        double sum = blast == null ? 0 : blast.cost(start, end, now);
        if (fire != null) sum += fire.cost(start, end, now);
        if (smokeAlreadyAvoided) return sum;
        for (var zone : smoke) sum += zone.cost(start, end, now);
        return sum;
    }
    void clear() { smoke.clear(); refresh = 0; blast = fire = null; }
}
