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

        private static final double EPSILON = 1.0e-6;

        /** A severed cannon leaves a real gap. A cracked core remains a normal part. */
        private boolean isPresent() {
            return !(broken && def.id().equals("right_arm"));
        }

        private AABB localBox() {
            return new AABB(def.minX(), def.minY(), def.minZ(), def.maxX(), def.maxY(), def.maxZ());
        }

        private Vec3 local(Vec3 point, Vec3 origin, float yaw) {
            Vec3 v = point.subtract(origin);
            if (!def.rotateWithBody()) return v;
            double angle = Math.toRadians(yaw);
            double c = Math.cos(angle), s = Math.sin(angle);
            return new Vec3(c * v.x + s * v.z, v.y, -s * v.x + c * v.z);
        }

        /** Compute world AABB matching CoopHitboxResolver rotation convention (+Z forward, yaw deg). */
        public AABB worldBox(Vec3 origin, float bodyYawDeg) {
            double cx = (def.minX() + def.maxX()) * 0.5;
            double cz = (def.minZ() + def.maxZ()) * 0.5;
            double hx = Math.abs(def.maxX() - def.minX()) * 0.5;
            double hz = Math.abs(def.maxZ() - def.minZ()) * 0.5;
            double wx = cx;
            double wz = cz;
            if (def.rotateWithBody()) {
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

    public record Hit(PartState part, Vec3 point) {}

    /** Tracks all parts of one Boss plus projectile dual-channel deduplication. */
    public static final class Rig {
        private final List<PartState> parts = new ArrayList<>();
        private final Map<Object, Contact> contacts = new WeakHashMap<>();

        private record Contact(String firstPartId, float multiplier, Set<String> channels) {}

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

        public PartState pickPart(Vec3 origin, float yaw, Vec3 hitPos) {
            if (hitPos == null) return null;
            for (PartState part : parts) {
                if (part.isPresent() && part.localBox().inflate(PartState.EPSILON).contains(part.local(hitPos, origin, yaw))) {
                    return part;
                }
            }
            return null;
        }

        /** Clip in the actual oriented boxes, not the empty corners of their broad-phase AABBs. */
        public Hit trace(Vec3 origin, float yaw, Vec3 start, Vec3 end) {
            double nearest = Double.POSITIVE_INFINITY;
            Hit hit = null;
            Vec3 delta = end.subtract(start);
            for (PartState part : parts) {
                if (!part.isPresent()) continue;
                Vec3 from = part.local(start, origin, yaw);
                Vec3 to = part.local(end, origin, yaw);
                AABB box = part.localBox().inflate(PartState.EPSILON);
                if (box.contains(from)) return new Hit(part, start);
                var contact = box.clip(from, to);
                if (contact.isEmpty()) continue;
                double distance = contact.get().distanceToSqr(from);
                if (distance < nearest) {
                    nearest = distance;
                    double fraction = Math.sqrt(distance / delta.lengthSqr());
                    hit = new Hit(part, start.add(delta.scale(fraction)));
                }
            }
            return hit;
        }

        public HitOutcome applyHit(Object projectileKey, String damageChannel,
                                   Vec3 bossOrigin, float bodyYawDeg, Vec3 hitPos,
                                   float rawAmount, boolean vulnerableMark) {
            PartState part = pickPart(bossOrigin, bodyYawDeg, hitPos);
            if (part == null && !parts.isEmpty()) return HitOutcome.IGNORED;
            return applyContact(projectileKey, damageChannel, part, rawAmount, vulnerableMark);
        }

        public HitOutcome applyContact(Object projectileKey, String damageChannel, PartState part,
                                       float rawAmount, boolean vulnerableMark) {
            return applyContact(projectileKey, damageChannel, part, rawAmount, vulnerableMark, false);
        }

        public HitOutcome applyContact(Object projectileKey, String damageChannel, PartState part,
                                       float rawAmount, boolean vulnerableMark, boolean sniperWeakpointBonus) {
            if (rawAmount <= 0f || !Float.isFinite(rawAmount)) return HitOutcome.IGNORED;
            String partId = part == null ? "body" : part.def.id();
            float base = part == null || part.isBroken() ? 1.0f : part.def.damageMultiplier();
            float mult = base * (vulnerableMark ? 1.25f : 1f) * (sniperWeakpointBonus && base > 1.0f ? 1.25f : 1f);
            if (projectileKey != null && damageChannel != null) {
                // AP follows the ordinary hit even if it just broke the part or triggered a stun.
                final float initial = mult;
                Contact existing = contacts.computeIfAbsent(projectileKey, k -> new Contact(partId, initial, new HashSet<>()));
                if (!existing.firstPartId.equals(partId) || !existing.channels.add(damageChannel)) {
                    return HitOutcome.IGNORED;
                }
                mult = existing.multiplier;
            }
            float applied = rawAmount * mult;
            if (!Float.isFinite(applied)) return HitOutcome.IGNORED;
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
