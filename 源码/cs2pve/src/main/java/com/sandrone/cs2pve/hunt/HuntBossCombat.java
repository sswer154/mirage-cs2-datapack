package com.sandrone.cs2pve.hunt;

import java.util.List;
import java.util.function.DoublePredicate;
import java.util.function.Predicate;

/** Shared deterministic rules for attack selection and bounded dash travel. */
final class HuntBossCombat {
    static List<String> pillars(List<String> ids, Predicate<String> available) {
        return ids.stream().filter(available).distinct().toList();
    }

    static boolean canReach(HuntBossDef.SkillDef skill, double distance, boolean availablePillar) {
        return switch (skill.type()) {
            case PILLAR_ULTIMATE -> availablePillar && distance <= skill.radius();
            case CONE_SWEEP, SHOCKWAVE_RING -> distance <= skill.radius();
            case CHARGE_WALL -> distance <= skill.length();
            case SUMMON_MINIONS -> true;
        };
    }

    /** Sweep the full body in small intervals, then find the last free position at the first wall. */
    static double sweep(double maxDistance, DoublePredicate clearAt) {
        double free = 0;
        while (free < maxDistance) {
            double next = Math.min(maxDistance, free + 0.25);
            if (!clearAt.test(next)) {
                for (int i = 0; i < 10; i++) {
                    double mid = (free + next) * 0.5;
                    if (clearAt.test(mid)) free = mid;
                    else next = mid;
                }
                return free;
            }
            free = next;
        }
        return free;
    }

    static boolean crossed(HuntTelegraph path, double x, double z, double previous, double current) {
        double along = path.forwardDistance(x, z);
        return path.covers(x, z) && along >= previous - 1e-5 && along <= current + 1e-5;
    }

    private HuntBossCombat() {}
}
