package com.sandrone.cs2footsteps;

import static com.sandrone.cs2footsteps.SmokeVolumePayload.*;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/** Client geometry cache. Age advances locally between edits, without a server animation stream. */
final class SmokeCloud {
    interface Scene {
        int tint(BlockPos pos);
        boolean solid(BlockPos pos);
    }

    static final class Puff {
        final double x, y, z;
        final float size, half;
        final int clip, tint, seed;
        double distance;
        float opacity;

        Puff(double x, double y, double z, float size, float half, int clip, int tint, int seed) {
            this.x = x; this.y = y; this.z = z;
            this.size = size; this.half = half;
            this.clip = clip; this.tint = tint; this.seed = seed;
        }
    }

    final SmokeVolumePayload volume;
    final List<Puff> shell = new ArrayList<>();
    private final List<Hole> holes = new ArrayList<>();
    private final double[] radii = new double[MAX_BULLETS + MAX_BLASTS];
    private final byte[] fill = new byte[SIZE];
    private final int[] colors = new int[SIZE], walls = new int[SIZE];
    private final int maxStep;
    private long born;
    private int cachedFront = -1, previousAge = -1, lightingAt = -1;
    private boolean dirty = true;
    private static final int[] NEIGHBOURS = {-1, 1, -LAYER, LAYER, -WIDTH, WIDTH};

    SmokeCloud(SmokeVolumePayload p, long tick) {
        volume = p;
        int max = 0;
        for (short cell : p.cells()) max = Math.max(max, cell >> 11);
        maxStep = max;
        apply(p, tick);
    }

    void apply(SmokeVolumePayload p, long tick) {
        born = tick - p.age();
        holes.removeIf(h -> h.expired(p.age()));
        for (var h : p.holes()) append(holes, h, volume.tunnels());
        dirty = true;
    }

    int age(long tick) { return (int)Math.max(0, tick - born); }
    boolean expired(long tick) { return age(tick) >= volume.life(); }
    float fade(double age) { return (float)Math.clamp((volume.life() - age) / volume.fade(), 0, 1); }

    private int cell(double x, double y, double z) {
        return index((int)Math.floor(x) - volume.anchor().getX(), (int)Math.floor(y) - volume.anchor().getY(),
                (int)Math.floor(z) - volume.anchor().getZ());
    }

    private boolean inside(double x, double y, double z, double age) {
        int i = cell(x, y, z);
        if (i < 0 || (fill[i] & part(x, y, z)) == 0) return false;
        for (var h : holes) if (h.clears(x, y, z, age)) return false;
        return true;
    }

    float immersion(Vec3 p, double age) {
        if (!inside(p.x, p.y, p.z, age)) return 0;
        int near = 0;
        for (int i = -1; i <= 1; i += 2) {
            double d = i * .32;
            if (inside(p.x + d, p.y, p.z, age)) near++;
            if (inside(p.x, p.y + d, p.z, age)) near++;
            if (inside(p.x, p.y, p.z + d, age)) near++;
        }
        return (.32f + near * .68f / 6) * fade(age);
    }

    private boolean surface(int i) {
        if (Math.abs(x(i)) == 6 || Math.abs(y(i)) == 4 || Math.abs(z(i)) == 6) return true;
        for (int d : NEIGHBOURS) if (fill[i+d] != -1) return true;
        return false;
    }

    // Signed distance to the closest cut. Cull fully empty cells and split only the rim.
    private double clearance(double x, double y, double z) {
        double gap = Double.MAX_VALUE;
        for (int i = 0; i < holes.size(); i++) {
            double distance = holes.get(i).distanceSqr(x, y, z);
            double range = radii[i] + 1.1;
            if (distance < range * range) gap = Math.min(gap, Math.sqrt(distance) - radii[i]);
            if (gap <= -.867) break;
        }
        return gap;
    }

    void update(int age, Scene scene) {
        if (age == previousAge && !dirty) return;
        previousAge = age;
        int step = front(age, volume.spread(), maxStep);
        boolean relight = age >= lightingAt || age < lightingAt - 5;
        if (holes.removeIf(h -> h.expired(age))) dirty = true;
        for (var h : holes) if (age >= h.born() + h.hold()) dirty = true;
        if (!dirty && step == cachedFront && !relight) return;
        if (step != cachedFront || relight) {
            for (int j = 0; j < volume.cells().length; j++) {
                int packed = volume.cells()[j], i = packed & 2047;
                fill[i] = (packed >> 11) <= step ? volume.masks()[j] : 0;
            }
        }
        if (relight) lightingAt = age + 5;
        cachedFront = step;
        dirty = false;
        for (int i = 0; i < holes.size(); i++) radii[i] = holes.get(i).radiusAt(age);
        shell.clear();
        for (var packed : volume.cells()) {
            int i = packed & 2047, mask = fill[i] & 255;
            if (mask == 0) continue;
            double cx = volume.anchor().getX() + x(i) + .5;
            double cy = volume.anchor().getY() + y(i) + .5;
            double cz = volume.anchor().getZ() + z(i) + .5;
            double gap = holes.isEmpty() ? Double.MAX_VALUE : clearance(cx, cy, cz);
            if (gap <= -.867) continue;
            boolean cut = gap < .867;
            if (mask == 255 && !cut && !surface(i)) continue;
            if (relight || colors[i] == 0) {
                BlockPos pos = BlockPos.containing(cx, cy, cz);
                colors[i] = scene.tint(pos);
                walls[i] = (scene.solid(pos.west()) ? 1 : 0) | (scene.solid(pos.east()) ? 2 : 0)
                        | (scene.solid(pos.below()) ? 4 : 0) | (scene.solid(pos.above()) ? 8 : 0)
                        | (scene.solid(pos.north()) ? 16 : 0) | (scene.solid(pos.south()) ? 32 : 0);
            }
            int seed = (i * 0x45d9f3b) ^ (volume.id() * 0x37a49b);
            if (mask == 255 && !cut) {
                float size = .94f + .14f * ((seed >> 8) & 15) / 15;
                shell.add(new Puff(cx, cy, cz, Math.min(size, (float)gap), .5f,
                        walls[i], colors[i], seed));
                continue;
            }
            // Split only partial cells and the rim of a hole. Do not bridge a clear firing corridor
            // with an oversized billboard from the neighbouring cell.
            for (int k = 0; k < 8; k++) {
                if ((mask & 1 << k) == 0) continue;
                double x = cx + ((k & 1) == 0 ? -.25 : .25);
                double y = cy + ((k & 2) == 0 ? -.25 : .25);
                double z = cz + ((k & 4) == 0 ? -.25 : .25);
                float size = holes.isEmpty() ? .53f : Math.min(.53f, (float)clearance(x, y, z));
                if (size >= .04) shell.add(new Puff(x, y, z, size, .25f, mask == 255 ? walls[i] : 63,
                        colors[i], seed + k * 137));
            }
        }
    }
}
