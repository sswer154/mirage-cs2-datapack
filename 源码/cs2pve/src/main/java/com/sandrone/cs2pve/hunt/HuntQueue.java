package com.sandrone.cs2pve.hunt;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** One roster for commands and lobby. Assembly inside the map has its own ready state. */
final class HuntQueue {
    final List<UUID> members = new ArrayList<>();
    final Map<UUID, HuntFrenzySpec> specs = new LinkedHashMap<>();
    private final Set<UUID> ready = new HashSet<>();
    private boolean gated;

    boolean join(UUID id, boolean fromMenu) {
        if (!members.contains(id)) {
            if (members.size() >= 4) return false;
            members.add(id);
        }
        specs.putIfAbsent(id, HuntFrenzySpec.FIREPOWER);
        gated |= fromMenu;
        return true;
    }

    void choose(UUID id, HuntFrenzySpec spec) {
        if (specs.put(id, spec) != spec) ready.remove(id);
    }

    void leave(UUID id) {
        members.remove(id);
        specs.remove(id);
        ready.remove(id);
        if (members.isEmpty()) gated = false;
    }

    void clear() {
        members.clear();
        specs.clear();
        ready.clear();
        gated = false;
    }

    boolean isReady(UUID id) { return ready.contains(id); }
    boolean requiresReady() { return gated; }
    boolean canStart() { return !members.isEmpty() && (!gated || ready.containsAll(members)); }

    boolean toggle(UUID id) {
        if (!members.contains(id)) return false;
        gated = true;
        if (ready.remove(id)) return false;
        ready.add(id);
        return true;
    }
}
