package com.sandrone.cs2fairplay;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** Server-owned, one ballot per rest. Both the menu and clickable chat carry the rest identity. */
final class ChallengeReady {
    static final int FINAL_TICKS = 60;
    private final Set<UUID> voters = new HashSet<>();
    private final HashMap<UUID, Integer> changes = new HashMap<>();
    private Set<UUID> active = Set.of();
    private int session, upcoming;
    private boolean locked;

    void open(int session, int upcoming) {
        clear();
        this.session = session;
        this.upcoming = upcoming;
    }

    void clear() {
        session = upcoming = 0;
        voters.clear();
        changes.clear();
        active = Set.of();
        locked = false;
    }

    void forget(UUID who) { voters.remove(who); }

    void roster(Set<UUID> standing) {
        active = Set.copyOf(standing);
        voters.retainAll(active);
    }

    boolean ready(UUID who) { return voters.contains(who); }
    int count() { return voters.size(); }
    int total() { return active.size(); }
    boolean locked() { return locked; }

    boolean toggle(UUID who, int id, int wave, int now, int deadline) {
        if (session <= 0 || id != session || wave != upcoming || locked || deadline <= now
                || !active.contains(who)) return false;
        Integer previous = changes.get(who);
        if (previous != null && now - previous < 5) return false;
        changes.put(who, now);
        if (!voters.add(who)) voters.remove(who);
        return true;
    }

    int deadline(int now, int current) {
        if (session > 0 && !locked && !active.isEmpty() && voters.containsAll(active)
                && current - now > FINAL_TICKS) {
            locked = true;
            return now + FINAL_TICKS;
        }
        return current;
    }
}
