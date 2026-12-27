package com.sandrone.cs2pve.hunt;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.Set;

/** Keep optional reinforcements separate. A side nest can neither lock the direct route nor farm money. */
final class HuntWaves {
    record Spawn(String kind, String nest, boolean regular) {
        boolean accepts(HuntMapDef.PortalDef portal, boolean hasDedicatedRoute) {
            return (hasDedicatedRoute ? nest : "").equals(portal.requiresNest());
        }
    }

    private final Deque<Spawn> main = new ArrayDeque<>();
    private final Deque<Spawn> extra = new ArrayDeque<>();
    private final Set<String> destroyed = new HashSet<>();

    void load(int budget) {
        main.clear();
        extra.clear();
        destroyed.clear();
        for (int i = 0; i < budget; i++) main.addLast(new Spawn("", "", true));
    }

    void enqueue(String kind, String nest, int count) {
        if (destroyed.contains(nest)) return;
        // A blocked portal or a long hold must not create an unbounded backlog.
        for (int i = 0; i < count && extra.size() < 36; i++) extra.addLast(new Spawn(kind, nest, false));
    }

    void stop(String nest) {
        destroyed.add(nest);
        extra.removeIf(s -> s.nest().equals(nest));
    }

    Spawn poll(boolean preferExtra) {
        return main.isEmpty() || (preferExtra && !extra.isEmpty()) ? extra.pollFirst() : main.pollFirst();
    }

    void defer(Spawn spawn) {
        if (destroyed.contains(spawn.nest())) return;
        if (spawn.regular()) main.addLast(spawn);
        else if (extra.size() < 36) extra.addLast(spawn);
    }

    int regularCount() { return main.size(); }
    int size() { return main.size() + extra.size(); }
}
