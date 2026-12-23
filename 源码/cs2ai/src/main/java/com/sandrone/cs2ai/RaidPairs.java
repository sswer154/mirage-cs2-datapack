package com.sandrone.cs2ai;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.ToDoubleBiFunction;
import net.minecraft.world.phys.Vec3;

/** Owned by one raid. Pair once at spawn, never reshuffle intact pairs when a target changes. */
final class RaidPairs {
    enum Duty { NONE, SEARCH, HOLD }
    record Member(UUID id, BotRole role, Vec3 home) {}
    private record Assignment(String zone, UUID partner, Duty duty) {}

    private final Map<UUID, Assignment> assignments = new HashMap<>();
    private final java.util.Set<String> pending = new java.util.HashSet<>();
    private final Map<UUID, Integer> switchAfter = new HashMap<>();

    void form(String zone, List<Member> roster) {
        form(zone, roster, (a, b) -> a.home.distanceTo(b.home));
    }

    void form(String zone, List<Member> roster, ToDoubleBiFunction<Member, Member> route) {
        match(zone, roster, route, false);
    }

    boolean needsRepair(String zone) { return pending.contains(zone); }

    void repair(String zone, List<Member> survivors, ToDoubleBiFunction<Member, Member> route) {
        if (pending.remove(zone)) match(zone, survivors, route, true);
    }

    private void match(String zone, List<Member> roster, ToDoubleBiFunction<Member, Member> route, boolean repair) {
        var waiting = new ArrayList<Member>();
        for (var member : roster) {
            var old = assignments.get(member.id);
            if (repair && (old == null || !old.zone.equals(zone) || old.partner != null)) continue;
            if (member.role == BotRole.BLACK_DIV || member.role == BotRole.BLACK_DIV_ELITE)
                waiting.add(member);
        }
        while (!waiting.isEmpty()) {
            var first = waiting.removeFirst();
            if (waiting.isEmpty()) {
                solo(zone, first.id);
                return;
            }
            int nearest = -1;
            double best = Double.POSITIVE_INFINITY;
            for (int i = 0; i < waiting.size(); i++) {
                var candidate = waiting.get(i);
                double deck = RaidMovement.sameFloor(first.home, candidate.home) ? 0 : 1000;
                if (deck >= best || repair && deck != 0) continue;
                double cost = deck + route.applyAsDouble(first, candidate);
                if (cost < best) {
                    nearest = i;
                    best = cost;
                }
            }
            if (nearest < 0) solo(zone, first.id);
            else pair(zone, first.id, waiting.remove(nearest).id);
        }
    }

    private void pair(String zone, UUID search, UUID hold) {
        assignments.put(search, new Assignment(zone, hold, Duty.SEARCH));
        assignments.put(hold, new Assignment(zone, search, Duty.HOLD));
    }

    private void solo(String zone, UUID id) {
        assignments.put(id, new Assignment(zone, null, Duty.SEARCH));
    }

    void leave(UUID id) {
        switchAfter.remove(team(id));
        var old = assignments.remove(id);
        if (old == null || old.partner == null) return;
        solo(old.zone, old.partner);
        // Wait until all casualties in this tick have left before scoring survivors.
        pending.add(old.zone);
    }

    UUID team(UUID id) {
        var entry = assignments.get(id);
        return entry == null || entry.partner == null || id.compareTo(entry.partner) < 0 ? id : entry.partner;
    }

    boolean handoff(UUID id, int now, Predicate<UUID> covering) {
        var a = assignments.get(id);
        if (a == null || a.duty != Duty.SEARCH || a.partner == null
                || now < switchAfter.getOrDefault(team(id), 0) || !covering.test(a.partner)) return false;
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
