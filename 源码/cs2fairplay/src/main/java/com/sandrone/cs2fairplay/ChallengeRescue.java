package com.sandrone.cs2fairplay;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.ToDoubleBiFunction;

final class ChallengeRescue {
    private ChallengeRescue() {}

    private record Candidate<P>(P target, P helper, double distance) {}

    // Match first. A rescue starting on the deadline must protect the patient on this very tick.
    static <P> Map<P, P> tick(Map<P, ChallengePerks> downed, List<P> online,
                              Function<P, UUID> id, ToDoubleBiFunction<P, P> eligibleDistanceSquared, int now) {
        var pairs = assign(downed, online, id, eligibleDistanceSquared);
        for (var target : pairs.keySet()) {
            var state = downed.get(target);
            state.until = Math.max(state.until + 1, now + 1);
            state.progress++;
        }
        return pairs;
    }

    // The squad has at most four players. Reserve every valid pair before matching any open slot.
    static <P> Map<P, P> assign(Map<P, ChallengePerks> downed, List<P> online,
                                Function<P, UUID> id, ToDoubleBiFunction<P, P> eligibleDistanceSquared) {
        if (downed.isEmpty()) return Map.of();
        var pairs = new HashMap<P, P>();
        downed.forEach((target, state) -> {
            if (state.helper == null) return;
            for (var candidate : online) {
                if (state.helper.equals(id.apply(candidate)) && !downed.containsKey(candidate) && !pairs.containsValue(candidate)
                        && Double.isFinite(eligibleDistanceSquared.applyAsDouble(target, candidate))) {
                    pairs.put(target, candidate);
                    return;
                }
            }
            state.resetHelp();
        });
        if (pairs.size() == downed.size()) return pairs;

        var candidates = new ArrayList<Candidate<P>>(4);
        for (var target : downed.keySet()) {
            if (pairs.containsKey(target)) continue;
            for (var helper : online) {
                if (downed.containsKey(helper) || pairs.containsValue(helper)) continue;
                double squared = eligibleDistanceSquared.applyAsDouble(target, helper);
                if (Double.isFinite(squared)) candidates.add(new Candidate<>(target, helper, Math.sqrt(squared)));
            }
        }
        if (candidates.isEmpty()) return pairs;
        // Four players allow at most two rescues. Prefer any disjoint pair over the closest single.
        var best = List.of(candidates.stream().min(Comparator.comparingDouble(Candidate::distance)).orElseThrow());
        double shortest = Double.POSITIVE_INFINITY;
        for (int i = 0; i < candidates.size(); i++) {
            var a = candidates.get(i);
            for (int j = i + 1; j < candidates.size(); j++) {
                var b = candidates.get(j);
                if (a.target().equals(b.target()) || a.helper().equals(b.helper())) continue;
                double sum = a.distance() + b.distance();
                if (sum < shortest) {
                    shortest = sum;
                    best = List.of(a, b);
                }
            }
        }
        for (var pair : best) {
            downed.get(pair.target()).helper = id.apply(pair.helper());
            pairs.put(pair.target(), pair.helper());
        }
        return pairs;
    }
}
