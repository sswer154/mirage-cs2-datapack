package com.sandrone.cs2ai;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Server ticks only. Forty units per visible tick, one quarter credit behind cover. */
final class AimEscalation {
    enum Stage { ACQUIRING, AIR, LIMB, CHEST, HEAD }

    private int readyAt;
    private int lastTick;
    private int progress;
    private Stage stage = Stage.ACQUIRING;
    private Object tracking;

    void reset() {
        tracking = null;
        progress = 0;
        stage = Stage.ACQUIRING;
    }

    Stage stage() { return stage; }
    int progress() { return progress; }

    void tick(Object target, int now, boolean visible, boolean fast, int delay) {
        if (target == null) {
            reset();
            return;
        }
        if (tracking != target) {
            reset();
            // An ally's report or a sound cannot pay the initial visual acquisition cost.
            if (!visible) return;
            tracking = target;
            lastTick = now;
            readyAt = now + Math.clamp(delay, 5, 8);
            return;
        }
        if (now <= lastTick) return;
        lastTick = now;
        if (now < readyAt) return;
        if (stage != Stage.ACQUIRING) {
            int step = fast ? 76 : 40;
            progress = Math.min(46 * 40, progress + (visible ? step : step / 4));
        }
        stage = progress < 9 * 40 ? Stage.AIR
                : progress < 24 * 40 ? Stage.LIMB
                : progress < 46 * 40 ? Stage.CHEST : Stage.HEAD;
    }

    Vec3 point(Vec3 origin, AABB box, double eyeY, int side, double offset) {
        Vec3 center = box.getCenter();
        double dx = center.x - origin.x, dz = center.z - origin.z;
        double length = Math.hypot(dx, dz);
        double x = length < 1e-6 ? 1 : -dz / length;
        double z = length < 1e-6 ? 0 : dx / length;
        double halfX = box.getXsize() * .5, halfZ = box.getZsize() * .5;
        double height = box.getYsize();
        // Width projected onto the screen horizontal. Also works for diagonal sightlines.
        double extent = Math.abs(x) * halfX + Math.abs(z) * halfZ;
        double shift = switch (stage) {
            case AIR -> extent + Math.clamp(offset, .55, .95);
            case LIMB -> .92 * Math.min(halfX / Math.max(1e-6, Math.abs(x)), halfZ / Math.max(1e-6, Math.abs(z)));
            default -> 0;
        };
        double y = switch (stage) {
            case HEAD -> Math.clamp(eyeY, box.minY + height * .80, box.maxY - .02);
            case LIMB -> box.minY + height * .20;
            case AIR -> box.minY + height * .81;
            default -> box.minY + height * .61;
        };
        return new Vec3(center.x + side * x * shift, y, center.z + side * z * shift);
    }
}
