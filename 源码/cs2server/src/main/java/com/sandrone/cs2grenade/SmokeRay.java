package com.sandrone.cs2grenade;

import com.sandrone.cs2grenade.SmokeVolumePayload.Hole;
import java.util.Arrays;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/** All distances are in blocks. Subtract holes locally before taking the union across clouds. */
final class SmokeRay {
    private static final double EPS = 1e-8;
    private final Vec3 start, dir;
    private final double length;
    private double entry, exit, contact;
    private Spans smoke, cuts;

    SmokeRay(Vec3 from, Vec3 to) {
        start = from;
        Vec3 delta = to.subtract(from);
        length = delta.length();
        dir = length > EPS ? delta.scale(1 / length) : Vec3.ZERO;
    }

    Vec3 entryPoint() { return start.add(dir.scale(entry)); }
    Vec3 exitPoint() { return start.add(dir.scale(exit)); }

    // Midpoint of the first filled half-block crossed, distinct from the bounding box entry.
    Vec3 contact(SmokeVoxelVolume grid, int front) {
        return intersects(grid, front) ? start.add(dir.scale(contact)) : null;
    }

    private boolean slab(double p, double d, double low, double high) {
        if (Math.abs(d) < 1e-12) return p >= low && p < high;
        double a = (low - p) / d, b = (high - p) / d;
        entry = Math.max(entry, Math.min(a, b));
        exit = Math.min(exit, Math.max(a, b));
        return exit - entry > EPS;
    }

    private boolean clip(BlockPos a) {
        entry = 0;
        exit = length;
        return length > EPS && Double.isFinite(length)
                && slab(start.x, dir.x, a.getX() - 6, a.getX() + 7)
                && slab(start.y, dir.y, a.getY() - 4, a.getY() + 5)
                && slab(start.z, dir.z, a.getZ() - 6, a.getZ() + 7);
    }

    boolean intersects(SmokeVoxelVolume grid, int front) {
        return clip(grid.anchor) && walk(grid, front, true);
    }

    boolean obscured(SmokeVoxelVolume grid, int front, List<Hole> holes, int age) {
        return length >= .5 && traverse(grid, front, holes, age, false);
    }

    // Measure one bank, including short segments of slow rounds. Shot channels
    // affect vision, but a burst through its own pinhole still crossed the bank.
    // A grenade-cleared passage is a real opening for both purposes.
    double passage(SmokeVoxelVolume grid, int front, List<Hole> holes, int age) {
        if (smoke != null) smoke.clear();
        if (traverse(grid, front, holes, age, true)) return .5;
        return smoke == null ? 0 : smoke.length;
    }

    private boolean traverse(SmokeVoxelVolume grid, int front, List<Hole> holes, int age, boolean passage) {
        if (!clip(grid.anchor)) return false;
        if (cuts != null) cuts.clear();
        for (var hole : holes) {
            if (passage && hole.bullet()) continue;
            double radius = hole.radiusAt(age);
            if (radius > 0) cut(hole, radius);
        }
        return walk(grid, front, false);
    }

    private static double next(int cell, double p, double d) {
        return d == 0 ? Double.POSITIVE_INFINITY : ((cell + (d > 0 ? 1 : 0)) * .5 - p) / d;
    }

    private boolean walk(SmokeVoxelVolume grid, int front, boolean impact) {
        double t = entry, inside = t + EPS * .5;
        int x = (int)Math.floor((start.x + dir.x * inside) * 2);
        int y = (int)Math.floor((start.y + dir.y * inside) * 2);
        int z = (int)Math.floor((start.z + dir.z * inside) * 2);
        double tx = next(x, start.x, dir.x), ty = next(y, start.y, dir.y), tz = next(z, start.z, dir.z);
        double dx = .5 / Math.abs(dir.x), dy = .5 / Math.abs(dir.y), dz = .5 / Math.abs(dir.z);
        // A clipped ray crosses at most 26 + 18 + 26 half-block boundaries.
        for (int n = 0; n < 72 && t < exit; n++) {
            double until = Math.min(exit, Math.min(tx, Math.min(ty, tz)));
            if (until > t && grid.filled(x, y, z, front) && (impact || addSmoke(t, until))) {
                if (impact) contact = (t + until) * .5;
                return true;
            }
            if (tx <= until + EPS) { x += dir.x > 0 ? 1 : -1; tx += dx; }
            if (ty <= until + EPS) { y += dir.y > 0 ? 1 : -1; ty += dy; }
            if (tz <= until + EPS) { z += dir.z > 0 ? 1 : -1; tz += dz; }
            t = until;
        }
        return false;
    }

    private boolean addSmoke(double a, double b) {
        if (cuts != null) {
            for (int i = 0; i < cuts.size; i += 2) {
                if (cuts.v[i] >= b) break;
                if (cuts.v[i + 1] <= a) continue;
                if (a < cuts.v[i] && include(a, cuts.v[i])) return true;
                a = cuts.v[i + 1];
                if (a >= b) return false;
            }
        }
        return include(a, b);
    }

    private boolean include(double a, double b) {
        if (b - a >= .5 - EPS) return true;
        if (smoke == null) smoke = new Spans();
        smoke.add(a, b);
        return smoke.length >= .5 - EPS;
    }

    private void remove(double a, double b) {
        a = Math.max(a, entry);
        b = Math.min(b, exit);
        if (a >= b) return;
        if (cuts == null) cuts = new Spans();
        cuts.add(a, b);
    }

    private void sphere(Vec3 center, double r) {
        Vec3 offset = center.subtract(start);
        double t = offset.dot(dir);
        double d = r * r - offset.cross(dir).lengthSqr();
        if (d <= 0) return;
        double half = Math.sqrt(d);
        remove(t - half, t + half);
    }

    // A bullet tunnel is a finite cylinder plus two hemispherical end caps.
    private void cut(Hole h, double r) {
        sphere(h.a(), r);
        if (!h.bullet()) return;
        sphere(h.b(), r);
        Vec3 axis = h.b().subtract(h.a());
        double extent = axis.length();
        if (extent < EPS) return;
        axis = axis.scale(1 / extent);
        Vec3 offset = start.subtract(h.a());
        double along = axis.dot(dir), initial = axis.dot(offset);
        double low = entry, high = exit;
        if (Math.abs(along) < 1e-12) {
            if (initial < 0 || initial > extent) return;
        } else {
            double a = -initial / along, b = (extent - initial) / along;
            low = Math.max(low, Math.min(a, b));
            high = Math.min(high, Math.max(a, b));
        }
        if (high <= low) return;
        Vec3 u = dir.cross(axis), v = offset.cross(axis);
        double a = u.lengthSqr(), b = u.dot(v), c = v.lengthSqr() - r * r;
        if (a < 1e-14) {
            if (c < 0) remove(low, high);
            return;
        }
        double disc = b * b - a * c;
        if (disc <= 0) return;
        double root = Math.sqrt(disc);
        remove(Math.max(low, (-b - root) / a), Math.min(high, (-b + root) / a));
    }

    private static final class Spans {
        double[] v = new double[8];
        int size;
        double length;
        void clear() { size = 0; length = 0; }
        void add(double a, double b) {
            int i = 0;
            while (i < size && v[i + 1] < a) i += 2;
            int j = i;
            while (j < size && v[j] <= b) {
                a = Math.min(a, v[j]);
                b = Math.max(b, v[j + 1]);
                length -= v[j + 1] - v[j];
                j += 2;
            }
            if (size + 2 > v.length) v = Arrays.copyOf(v, v.length * 2);
            System.arraycopy(v, j, v, i + 2, size - j);
            size += 2 - (j - i);
            v[i] = a;
            v[i + 1] = b;
            length += b - a;
        }
    }
}
