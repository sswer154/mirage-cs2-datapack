package com.sandrone.cs2ai;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** A vote has an identity independent of the raid clock. Opening a ballot never casts a vote. */
final class RaidBallot {
    static final int DURATION = 30 * 20, COOLDOWN = 60 * 20;
    enum Choice { YES, NO, UNDO }
    final Map<UUID, Choice> votes = new HashMap<>();
    UUID id;
    String proposer;
    private int start;
    private boolean started;

    int cooldown(int now) {
        return started ? Math.max(0, COOLDOWN - (now - start)) : 0;
    }

    int remaining(int now) {
        return id == null ? 0 : Math.max(0, DURATION - (now - start));
    }

    boolean open(String name, int now) {
        if (id != null || cooldown(now) > 0) return false;
        id = UUID.randomUUID();
        start = now;
        started = true;
        proposer = name;
        return true;
    }

    boolean cast(UUID round, UUID member, Choice choice, int now) {
        if (remaining(now) == 0 || !id.equals(round)) return false;
        if (choice == Choice.UNDO) return votes.remove(member) != null;
        return votes.put(member, choice) != choice;
    }

    int count(Choice choice) {
        return (int) votes.values().stream().filter(c -> c == choice).count();
    }

    boolean passed(Collection<UUID> eligible, boolean allOnline, int now) {
        return remaining(now) > 0 && allOnline && !eligible.isEmpty()
                && eligible.stream().allMatch(p -> votes.get(p) == Choice.YES);
    }

    void close() {
        votes.clear();
        id = null;
        proposer = null;
    }
}
