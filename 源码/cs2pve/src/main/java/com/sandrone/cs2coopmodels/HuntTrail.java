package com.sandrone.cs2coopmodels;

import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** A short, entity-owned record of completed server movement. Never extrapolate from velocity. */
public final class HuntTrail {
    // TaCZ 1.1.8 compensates walkers by 4.5 ticks. The fifth sample supplies the half tick.
    private static final int LENGTH = 5;
    private static final double MAX_REWIND = 1.8, MAX_STEP = .60, MAX_RISE = .35;
    private static final double EPS = 1e-7; // Floating point error at translated world coordinates.
    private final Vec3[] positions = new Vec3[LENGTH];
    private final float[] yaws = new float[LENGTH];
    private Vec3 lastEnd;
    private long lastTick;
    private double lastDx, lastDz;
    private int cursor, count;

    public record Contact(Vec3 point, Vec3 shift, AABB headLocal) {}

    public void clear() {
        count = 0;
        lastEnd = null;
        lastDx = lastDz = 0;
    }

    public void record(long tick, Vec3 from, Vec3 to, float yaw) {
        if (tick != lastTick + 1 || !from.equals(lastEnd)) clear();
        if (!(from.distanceToSqr(to) <= MAX_STEP * MAX_STEP + EPS)
                || Math.abs(from.y - to.y) > MAX_RISE + EPS || !Float.isFinite(yaw)) {
            clear();
            return;
        }
        double dx = to.x - from.x, dz = to.z - from.z;
        // A one-tick stop before a reversal must not keep the old leg either.
        if (dx * lastDx + dz * lastDz < -1e-6) clear();
        if (dx * dx + dz * dz > 1e-10) {
            lastDx = dx;
            lastDz = dz;
        }
        positions[cursor] = from;
        yaws[cursor] = yaw;
        cursor = (cursor + 1) % LENGTH;
        count = Math.min(count + 1, LENGTH);
        lastTick = tick;
        lastEnd = to;
    }

    /** Only run after the current pose missed. Each sample uses its own head, never a swept box. */
    public Contact clip(long tick, Vec3 feet, CoopProfile profile, float scale, AABB body, Vec3 start, Vec3 end) {
        if (count == 0 || (tick != lastTick && tick != lastTick + 1) || !feet.equals(lastEnd)) return null;
        // Discard distant samples before allocating boxes. The head can be offset and rotated.
        double radius = Math.max(body.getXsize() * .5, Math.max(.1, scale)
                * (Math.max(Math.abs(profile.headMinX()), Math.abs(profile.headMaxX()))
                + Math.max(Math.abs(profile.headMinZ()), Math.abs(profile.headMaxZ()))));
        double minX = Math.min(start.x, end.x) - radius, maxX = Math.max(start.x, end.x) + radius;
        double minZ = Math.min(start.z, end.z) - radius, maxZ = Math.max(start.z, end.z) + radius;
        Vec3 newer = feet;
        float newerYaw = yaws[(cursor + LENGTH - 1) % LENGTH];
        for (int age = 1; age <= count; ++age) {
            int i = (cursor + LENGTH - age) % LENGTH;
            Vec3 old = positions[i];
            float yaw = yaws[i];
            // At high speed adjacent heads can be disjoint. Check a midpoint on the
            // actual segment, never the rectangle enclosing a turn or an entire tick of extrapolation.
            boolean half = age == LENGTH;
            int first = half || old.distanceToSqr(newer) > .40 * .40 ? 1 : 2;
            for (int step = first; step <= (half ? 1 : 2); ++step) {
                double x = step == 1 ? (old.x + newer.x) * .5 : old.x;
                double z = step == 1 ? (old.z + newer.z) * .5 : old.z;
                double y = step == 1 ? (old.y + newer.y) * .5 : old.y;
                double dx = x - feet.x, dz = z - feet.z, dist = dx * dx + dz * dz;
                if (Math.abs(y - feet.y) > MAX_RISE + EPS || dist > MAX_REWIND * MAX_REWIND + EPS) return null;
                if (dist < 1e-10 || x < minX || x > maxX || z < minZ || z > maxZ) continue;
                // The hit boxes and the return projection for the cover check share one pose.
                Vec3 shift = new Vec3(dx, y - feet.y, dz);
                float angle = step == 1 ? Mth.rotLerp(.5f, newerYaw, yaw) : yaw;
                AABB local = CoopHitboxResolver.headAt(profile, scale, angle).move(shift);
                var point = CoopHitboxResolver.clip(body.move(shift), local.move(feet), start, end);
                if (point.isPresent()) return new Contact(point.get(), shift, local);
            }
            newer = old;
            newerYaw = yaw;
        }
        return null;
    }
}
