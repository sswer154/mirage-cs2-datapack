package com.sandrone.cs2fairplay;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.ToDoubleBiFunction;

/** Count only uninterrupted ticks at one objective, including when its radius overlaps another. */
final class CampaignProgress<P, U> {
    static final int RELAY_TICKS = 60;
    static final int EXIT_TICKS = 100;

    record Progress<P>(P point, int ticks) {}
    private record Contact<P, U>(P point, U player) {}

    private final ToDoubleBiFunction<P, U> distanceSquared;
    private Map<Contact<P, U>, Integer> relays = Map.of();
    private Map<P, Integer> exits = Map.of();
    private Set<U> team = Set.of();
    private int lastTick;

    CampaignProgress(ToDoubleBiFunction<P, U> distanceSquared) {
        this.distanceSquared = distanceSquared;
    }

    void reset() {
        relays = Map.of();
        exits = Map.of();
        team = Set.of();
    }

    Progress<P> relay(int now, List<P> points, List<U> alive) {
        if (now != lastTick + 1) reset();
        lastTick = now;
        var current = new HashMap<Contact<P, U>, Integer>();
        P target = null;
        double nearest = Double.POSITIVE_INFINITY;
        int longest = 0;
        for (P point : points) for (U player : alive) {
            double distance = distanceSquared.applyAsDouble(point, player);
            int ticks = 0;
            if (distance <= 2.5 * 2.5) {
                var contact = new Contact<>(point, player);
                ticks = relays.getOrDefault(contact, 0) + 1;
                current.put(contact, ticks);
            }
            if (ticks > longest || ticks == longest && distance < nearest) {
                target = point;
                nearest = distance;
                longest = ticks;
            }
        }
        relays = current;
        return new Progress<>(target, longest);
    }

    Progress<P> evacuate(int now, List<P> points, List<U> alive, long survivors) {
        var present = Set.copyOf(alive);
        if (now != lastTick + 1 || !team.equals(present)) reset();
        lastTick = now;
        team = present;
        var current = new HashMap<P, Integer>();
        P target = null;
        int longest = 0;
        // A disconnected survivor must not make the remaining team eligible to evacuate.
        if (!team.isEmpty() && team.size() == survivors) {
            for (P point : points) {
                if (!team.stream().allMatch(player -> distanceSquared.applyAsDouble(point, player) <= 4 * 4)) continue;
                int ticks = exits.getOrDefault(point, 0) + 1;
                current.put(point, ticks);
                if (ticks > longest) {
                    target = point;
                    longest = ticks;
                }
            }
        }
        exits = current;
        return new Progress<>(target, longest);
    }
}
