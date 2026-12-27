package com.sandrone.cs2pve.hunt;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Pure-Java multi-part boss hitbox & breakable-limb evaluator with TaCZ 1.1.8 dual-channel dedup.
 * Rotates local part boxes using the exact Minecraft body-yaw basis as CoopHitboxResolver.
 */
public final class HuntBossPart {
    public record HitOutcome(boolean accepted, String partId, float appliedDamage,
                             boolean partBroken, String disabledSkill, float multiplier) {
        public static final HitOutcome IGNORED = new HitOutcome(false, "", 0f, false, "", 1f);
    }

    public static final class PartState {
        public final HuntBossDef.PartDef def;
        private final float maxBreakHp;
        private float breakHp;
        private boolean broken;

        public PartState(HuntBossDef.PartDef def, float hpScale) {
            this.def = def;
            this.maxBreakHp = def.breakHp() > 0f ? def.breakHp() * hpScale : 0f;
            this.breakHp = this.maxBreakHp;
        }

        public boolean breakable() { return maxBreakHp > 0f; }
        public boolean isBroken() { return broken; }
        public float breakRatio() { return maxBreakHp <= 0f ? 0f : Math.clamp(breakHp / maxBreakHp, 0f, 1f); }
        public void reset() {
            this.breakHp = this.maxBreakHp;
            this.broken = false;
        }

        /** Compute world AABB matching CoopHitboxResolver rotation convention (+Z forward, yaw deg). */
        public AABB worldBox(Vec3 origin, float bodyYawDeg) {
            double cx = (def.minX() + def.maxX()) * 0.5;
            double cz = (def.minZ() + def.maxZ()) * 0.5;
            double hx = Math.abs(def.maxX() - def.minX()) * 0.5;
            double hz = Math.abs(def.maxZ() - def.minZ()) * 0.5;
            double wx = cx;
            double wz = cz;
            if (def.rotateWithBody() && (Math.abs(cx) > 1e-6 || Math.abs(cz) > 1e-6)) {
                double rad = Math.toRadians(bodyYawDeg);
                double sin = Math.sin(rad);
                double cos = Math.cos(rad);
                wx = cx * cos - cz * sin;
                wz = cx * sin + cz * cos;
                double rHx = hx * Math.abs(cos) + hz * Math.abs(sin);
                double rHz = hx * Math.abs(sin) + hz * Math.abs(cos);
                hx = rHx;
                hz = rHz;
            }
            return new AABB(
                    origin.x + wx - hx, origin.y + def.minY(), origin.z + wz - hz,
                    origin.x + wx + hx, origin.y + def.maxY(), origin.z + wz + hz);
        }
    }

    /** Tracks all parts of one Boss plus projectile dual-channel deduplication. */
    public static final class Rig {
        private final List<PartState> parts = new ArrayList<>();
        private final Map<Object, Contact> contacts = new WeakHashMap<>();

        private record Contact(String firstPartId, Set<String> channels) {}

        public Rig(List<HuntBossDef.PartDef> defs, float hpScale) {
            for (HuntBossDef.PartDef def : defs) {
                parts.add(new PartState(def, hpScale));
            }
        }

        public List<PartState> parts() { return parts; }

        public void reset() {
            contacts.clear();
            for (PartState p : parts) p.reset();
        }

        public PartState pickPart(Vec3 bossOrigin, float bodyYawDeg, Vec3 hitPos) {
            if (parts.isEmpty() || hitPos == null) return null;
            PartState best = null;
            double bestScore = Double.POSITIVE_INFINITY;
            for (PartState part : parts) {
                AABB box = part.worldBox(bossOrigin, bodyYawDeg);
                if (box.inflate(0.18).contains(hitPos)) {
                    double dist = box.getCenter().distanceToSqr(hitPos);
                    if (dist < bestScore) {
                        bestScore = dist;
                        best = part;
                    }
                }
            }
            if (best != null) return best;
            // Fallback to nearest part center if impact clipped outside rotated bounds
            for (PartState part : parts) {
                double dist = part.worldBox(bossOrigin, bodyYawDeg).getCenter().distanceToSqr(hitPos);
                if (dist < bestScore) {
                    bestScore = dist;
                    best = part;
                }
            }
            return best;
        }

        public HitOutcome applyHit(Object projectileKey, String damageChannel,
                                   Vec3 bossOrigin, float bodyYawDeg, Vec3 hitPos,
                                   float rawAmount, boolean vulnerableMark) {
            if (rawAmount <= 0f || !Float.isFinite(rawAmount)) return HitOutcome.IGNORED;
            PartState part = pickPart(bossOrigin, bodyYawDeg, hitPos);
            String partId = part == null ? "body" : part.def.id();
            if (projectileKey != null && damageChannel != null) {
                final String hitPartId = partId;
                Contact existing = contacts.computeIfAbsent(projectileKey, k -> new Contact(hitPartId, new HashSet<>()));
                if (!existing.firstPartId.equals(hitPartId) || !existing.channels.add(damageChannel)) {
                    return HitOutcome.IGNORED;
                }
                partId = existing.firstPartId;
            }
            float mult = part == null ? 1.0f : (part.isBroken() ? Math.max(1.0f, part.def.damageMultiplier()) : part.def.damageMultiplier());
            if (vulnerableMark) mult *= 1.25f;
            float applied = rawAmount * mult;
            boolean justBroken = false;
            String disabledSkill = "";
            if (part != null && part.breakable() && !part.broken) {
                part.breakHp = Math.max(0f, part.breakHp - applied);
                if (part.breakHp <= 0.001f) {
                    part.breakHp = 0f;
                    part.broken = true;
                    justBroken = true;
                    disabledSkill = part.def.disablesSkill();
                }
            }
            return new HitOutcome(true, partId, applied, justBroken, disabledSkill, mult);
        }
    }

    private HuntBossPart() {}
}
