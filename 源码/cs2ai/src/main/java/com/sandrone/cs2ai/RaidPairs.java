package com.sandrone.cs2ai;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

/** Owned by one raid. Pair once at spawn, never reshuffle intact pairs when a target changes. */
final class RaidPairs {
    enum Duty { NONE, SEARCH, HOLD }
    record Member(UUID id, BotRole role, Vec3 home) {}
    private record Assignment(String zone, UUID partner, Duty duty) {}

    private final Map<UUID, Assignment> assignments = new HashMap<>();
    private final Map<String, UUID> singles = new HashMap<>();

    void form(String zone, List<Member> roster) {
        var waiting = new ArrayList<Member>();
        for (var member : roster) {
            if (member.role == BotRole.BLACK_DIV || member.role == BotRole.BLACK_DIV_ELITE)
                waiting.add(member);
        }
        while (!waiting.isEmpty()) {
            var first = waiting.removeFirst();
            if (waiting.isEmpty()) {
                solo(zone, first.id);
                return;
            }
            int nearest = 0;
            for (int i = 1; i < waiting.size(); i++) {
                if (first.home.distanceToSqr(waiting.get(i).home) < first.home.distanceToSqr(waiting.get(nearest).home))
                    nearest = i;
            }
            pair(zone, first.id, waiting.remove(nearest).id);
        }
    }

    private void pair(String zone, UUID search, UUID hold) {
        assignments.put(search, new Assignment(zone, hold, Duty.SEARCH));
        assignments.put(hold, new Assignment(zone, search, Duty.HOLD));
    }

    private void solo(String zone, UUID id) {
        UUID other = singles.remove(zone);
        if (other != null) pair(zone, other, id);
        else {
            singles.put(zone, id);
            assignments.put(id, new Assignment(zone, null, Duty.SEARCH));
        }
    }

    void leave(UUID id) {
        var old = assignments.remove(id);
        if (old == null) return;
        if (old.partner == null) singles.remove(old.zone, id);
        else solo(old.zone, old.partner);
    }

    Duty duty(UUID id) {
        var entry = assignments.get(id);
        return entry == null ? Duty.NONE : entry.duty;
    }

    boolean partners(UUID first, UUID second) {
        var entry = assignments.get(first);
        return entry != null && second.equals(entry.partner);
    }
}
