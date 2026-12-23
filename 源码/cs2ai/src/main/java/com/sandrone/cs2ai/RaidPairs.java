package com.sandrone.cs2ai;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.ToDoubleBiFunction;
import net.minecraft.world.phys.Vec3;

/** Owned by one raid. Pair once at spawn, never reshuffle intact pairs when a target changes. */
final class RaidPairs {
    enum Duty { NONE, SEARCH, HOLD }
    record Member(UUID id, BotRole role, Vec3 home) {}
    private record Assignment(String zone, UUID partner, Duty duty) {}

    private final Map<UUID, Assignment> assignments = new HashMap<>();
    private final Map<String, UUID> singles = new HashMap<>();

    private final Map<UUID, Integer> lastSupport = new HashMap<>();
    private final Map<UUID, Integer> switchAfter = new HashMap<>();

    void form(String zone, List<Member> roster) {
        form(zone, roster, (a, b) -> a.home.distanceTo(b.home));
    }

    void form(String zone, List<Member> roster, ToDoubleBiFunction<Member, Member> route) {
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
            double best = Double.POSITIVE_INFINITY;
            for (int i = 0; i < waiting.size(); i++) {
                var candidate = waiting.get(i);
                double deck = RaidMovement.sameFloor(first.home, candidate.home) ? 0 : 1000;
                if (deck >= best) continue;
                double cost = deck + route.applyAsDouble(first, candidate);
                if (cost < best) {
                    nearest = i;
                    best = cost;
                }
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
        lastSupport.remove(id);
        switchAfter.remove(id);
        var old = assignments.remove(id);
        if (old == null) return;
        if (old.partner == null) singles.remove(old.zone, id);
        else solo(old.zone, old.partner);
    }

    UUID team(UUID id) {
        var entry = assignments.get(id);
        return entry == null || entry.partner == null || id.compareTo(entry.partner) < 0 ? id : entry.partner;
    }

    void support(UUID id, int now) {
        lastSupport.put(id, now);
    }

    // Only exchange roles if the other member is still engaged and available.
    boolean handoff(UUID id, int now) {
        var a = assignments.get(id);
        if (a == null || a.duty != Duty.SEARCH || a.partner == null
                || now < switchAfter.getOrDefault(team(id), 0)
                || now - lastSupport.getOrDefault(a.partner, -100) > 10) return false;
        pair(a.zone, a.partner, id);
        switchAfter.put(team(id), now + 60);
        return true;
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
