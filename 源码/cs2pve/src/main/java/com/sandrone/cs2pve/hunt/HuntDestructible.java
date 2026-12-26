package com.sandrone.cs2pve.hunt;

import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Pure-Java DestructibleObjective core with TaCZ 1.1.8 dual-channel per-projectile deduplication.
 * One component powers barricades, spawn nests, boss interrupt pillars, explosive barrels & cryo canisters.
 */
public final class HuntDestructible {
    public enum Kind {
        BARRICADE,
        NEST,
        BOSS_PILLAR,
        EXPLOSIVE_BARREL,
        CRYO_CANISTER;

        public boolean usesStructureBonus() {
            return this == BARRICADE || this == NEST;
        }

        public static Kind parse(String raw) {
            if (raw == null) return BARRICADE;
            try {
                return valueOf(raw.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ignored) {
                return BARRICADE;
            }
        }
    }

    public record HitResult(boolean accepted, float appliedDamage, boolean destroyed, float remainingHp) {
        public static final HitResult IGNORED = new HitResult(false, 0f, false, 0f);
    }

    /**
     * Stateful HP + dual-channel dedup tracker. TaCZ 1.1.8 splits each bullet hit into an ordinary
     * damage event and an armor-ignoring damage event; allow each channel key at most once per projectile.
     */
    public static final class DamageState {
        public final String id;
        public final Kind kind;
        public final float maxHp;
        private float hp;
        private boolean vulnerable;
        private boolean destroyed;
        private final Map<Object, Set<String>> projectileChannels = new WeakHashMap<>();

        public DamageState(String id, Kind kind, float maxHp, boolean initiallyVulnerable) {
            this.id = id;
            this.kind = kind;
            this.maxHp = Math.max(1f, maxHp);
            this.hp = this.maxHp;
            this.vulnerable = initiallyVulnerable;
        }

        public float hp() { return hp; }
        public float ratio() { return maxHp <= 0f ? 0f : Math.clamp(hp / maxHp, 0f, 1f); }
        public boolean isDestroyed() { return destroyed; }
        public boolean isVulnerable() { return vulnerable; }
        public void setVulnerable(boolean vulnerable) { this.vulnerable = vulnerable; }

        public void reset(boolean vulnerable) {
            this.hp = this.maxHp;
            this.destroyed = false;
            this.vulnerable = vulnerable;
            this.projectileChannels.clear();
        }

        public HitResult applyDamage(Object projectileKey, String damageChannel,
                                     float rawAmount, HuntConfig.WeaponCategory category,
                                     boolean isExplosive) {
            if (destroyed || !vulnerable || rawAmount <= 0f || !Float.isFinite(rawAmount)) {
                return HitResult.IGNORED;
            }
            if (projectileKey != null && damageChannel != null) {
                Set<String> seen = projectileChannels.computeIfAbsent(projectileKey, k -> new HashSet<>());
                if (!seen.add(damageChannel)) {
                    return new HitResult(false, 0f, false, hp);
                }
            }
            float mult = weaponMultiplier(kind, category, isExplosive);
            float applied = rawAmount * mult;
            hp = Math.max(0f, hp - applied);
            if (hp <= 0.001f) {
                hp = 0f;
                destroyed = true;
                return new HitResult(true, applied, true, 0f);
            }
            return new HitResult(true, applied, false, hp);
        }
    }

    public static float weaponMultiplier(Kind kind, HuntConfig.WeaponCategory category, boolean isExplosive) {
        if (kind.usesStructureBonus() && (isExplosive || (category != null && category.bonusAgainstStructures()))) {
            return 1.5f;
        }
        return 1.0f;
    }

    private HuntDestructible() {}
}
