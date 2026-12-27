package com.sandrone.cs2taczcompat;

import java.util.Optional;
import net.minecraft.world.phys.AABB;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/** Per projectile. TaCZ clips the whole tick before sorting the possible entity hits. */
public final class WoodPassage {
    private static final double EPS = 1e-7;
    private final WoodProfile profile;
    private BlockPos cell;
    private Vec3 entry, exit;
    private double travelled, enterAt, exitAt;
    private boolean entered, exited;

    public WoodPassage(WoodProfile profile) { this.profile = profile; }

    public Vec3 entry() { return entry; }
    public Vec3 exit() { return exit; }
    public float retained() { return profile.retained; }
    public boolean entered() { return entered; }
    public boolean exited() { return exited; }
    public boolean before(double distance) { return !entered && distance < enterAt - EPS; }
    public boolean past(double distance) { return exited || distance + EPS >= exitAt; }

    /** Use the infinite ray for the far face, but spend only this tick's distance. */
    public boolean traverse(BlockPos pos, Vec3 from, Vec3 to) {
        if (exited || (cell != null && !cell.equals(pos)) || profile == WoodProfile.STOP) return false;
        var delta = to.subtract(from);
        double length = delta.length();
        if (!(length > EPS)) return false;
        double near = 0, far = Double.POSITIVE_INFINITY;
        for (int axis = 0; axis < 3; axis++) {
            double origin = axis == 0 ? from.x - pos.getX() : axis == 1 ? from.y - pos.getY() : from.z - pos.getZ();
            double step = (axis == 0 ? delta.x : axis == 1 ? delta.y : delta.z) / length;
            if (Math.abs(step) < 1e-12) {
                if (origin < 0 || origin >= 1) return false;
                continue;
            }
            double a = -origin / step, b = (1 - origin) / step;
            near = Math.max(near, Math.min(a, b));
            far = Math.min(far, Math.max(a, b));
        }
        if (!(far > near + EPS && near < length) || travelled + far - near > profile.depth + EPS) return false;
        // An arbitrary muzzle inside a wall must not get a discount on the lost entry distance.
        if (cell == null && strictlyInside(from, pos)) return false;
        if (cell == null) {
            cell = pos.immutable();
            entry = from.add(delta.scale(near / length));
        }
        enterAt = near;
        exitAt = far;
        exit = from.add(delta.scale(far / length));
        travelled += Math.min(length, far) - near;
        return true;
    }

    private static boolean strictlyInside(Vec3 p, BlockPos cell) {
        return p.x > cell.getX() + EPS && p.x < cell.getX() + 1 - EPS
                && p.y > cell.getY() + EPS && p.y < cell.getY() + 1 - EPS
                && p.z > cell.getZ() + EPS && p.z < cell.getZ() + 1 - EPS;
    }

    public Optional<Vec3> currentHit(AABB box, Vec3 from, Vec3 to) {
        Optional<Vec3> hit = box.contains(from) ? Optional.of(from) : box.clip(from, to);
        return hit.filter(p -> past(from.distanceTo(p)));
    }

    public boolean reachEntry(double distance) {
        if (entered || before(distance)) return false;
        return entered = true;
    }

    public boolean reachExit(double distance) {
        if (exited || !past(distance)) return false;
        return exited = true;
    }
}
