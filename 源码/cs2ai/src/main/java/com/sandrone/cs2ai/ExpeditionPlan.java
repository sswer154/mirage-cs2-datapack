package com.sandrone.cs2ai;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;

final class ExpeditionPlan {
    record Rule(String phase, String next, String cleared, String requires, String sets,
                String event, int hold, int players) {
        static Rule read(CompoundTag row) {
            return new Rule(row.getString("phase"), row.getString("next"), row.getString("cleared"),
                    row.getString("requires"), row.getString("sets"), row.getString("event"),
                    row.getInt("hold"), Math.max(1, row.getInt("players")));
        }
    }

    record Reinforcements(int simultaneous, int replacements, int delay) {
        static Reinforcements read(CompoundTag row) {
            return new Reinforcements(row.contains("simultaneous") ? row.getInt("simultaneous") : 16,
                    row.getInt("replacements"), row.contains("delay") ? row.getInt("delay") : 100);
        }

        boolean valid() {
            return simultaneous >= 1 && simultaneous <= 16 && replacements >= 0 && replacements <= 32
                    && delay >= 20 && delay <= 12000;
        }
    }

    static CompoundTag phases(CompoundTag layout, String map) {
        return layout.getCompound("expedition_phases").getCompound(map);
    }

    static boolean validRule(Rule rule, CompoundTag phases, CompoundTag groups, String map, boolean region, boolean evac) {
        if (!optionalRef(phases, rule.phase) || !optionalRef(phases, rule.next)
                || !rule.cleared.isEmpty() && !map.equals(groups.getCompound(rule.cleared).getString("map"))
                || rule.hold < 0 || rule.hold > 12000 || rule.players < 1 || rule.players > 16
                || !rule.requires.matches("[a-z0-9_-]{0,32}") || !rule.sets.matches("[a-z0-9_-]{0,32}")) return false;
        if (evac) return region && rule.next.isEmpty() && rule.sets.isEmpty() && (rule.event.isEmpty() || rule.event.equals("hold"));
        if (rule.event.equals("auto")) return !rule.phase.isEmpty() && rule.hold == 0 && rule.players == 1;
        if (!region) return (rule.event.isEmpty() || rule.event.equals("click")) && rule.hold == 0 && rule.players == 1;
        return rule.event.isEmpty() || rule.event.equals("enter") || rule.event.equals("leave") || rule.event.equals("hold");
    }

    private static boolean optionalRef(CompoundTag records, String id) {
        return id.isEmpty() || records.contains(id);
    }

    static String initialPhase(CompoundTag phases) {
        return phases.getAllKeys().stream().filter(id -> phases.getCompound(id).getBoolean("entry")).sorted().findFirst().orElse("");
    }

    private record State(String phase, Set<String> flags, Set<String> groups, Set<String> usedTransitions) {}
    private record Step(String id, String action, String group, Rule rule) {}

    static String validateGraph(CompoundTag phases, Map<String, CompoundTag> rules) {
        var start = initialPhase(phases);
        if (!phases.isEmpty() && start.isEmpty()) return "缺少初始阶段";
        if (!phases.isEmpty() && phases.getAllKeys().stream().filter(id -> phases.getCompound(id).getBoolean("entry")).count() != 1) {
            return "只能有一个初始阶段";
        }
        var steps = rules.entrySet().stream().map(entry -> {
            var row = entry.getValue();
            return new Step(entry.getKey(), row.getString("action"), row.getString("group"), Rule.read(row));
        }).toList();
        var initial = settle(new State(start, Set.of(), Set.of(), Set.of()), steps);
        var queue = new ArrayDeque<State>();
        var visited = new HashSet<State>();
        var reversed = new HashMap<State, Set<State>>();
        var reached = new HashSet<String>();
        var exits = new HashSet<State>();
        queue.add(initial);
        visited.add(initial);
        while (!queue.isEmpty()) {
            var previous = queue.removeFirst();
            reached.add(previous.phase);
            for (var step : steps) {
                if (!reachable(step.rule, previous.phase, previous.flags, previous.groups)) continue;
                if (step.action.equals("evacuate")) exits.add(previous);
                if (step.rule.next.isEmpty() || step.rule.next.equals(previous.phase)
                        || previous.usedTransitions.contains(step.id)) continue;
                var flags = new HashSet<>(previous.flags);
                var groups = new HashSet<>(previous.groups);
                var used = new HashSet<>(previous.usedTransitions);
                apply(step, flags, groups);
                used.add(step.id);
                var next = settle(new State(step.rule.next, Set.copyOf(flags), Set.copyOf(groups), Set.copyOf(used)), steps);
                reversed.computeIfAbsent(next, key -> new HashSet<>()).add(previous);
                if (visited.add(next)) {
                    if (visited.size() > 2048) return "阶段分支过多，请拆分或简化任务条件";
                    queue.add(next);
                }
            }
        }
        for (String phase : phases.getAllKeys()) {
            if (!reached.contains(phase)) return "阶段不可达：" + phases.getCompound(phase).getString("name");
        }
        queue.addAll(exits);
        while (!queue.isEmpty()) {
            for (var preceding : reversed.getOrDefault(queue.removeFirst(), Set.of())) {
                if (exits.add(preceding)) queue.add(preceding);
            }
        }
        if (!exits.containsAll(visited)) return "有阶段分支或任务条件无法到达撤离";
        return "";
    }

    private static State settle(State current, java.util.List<Step> steps) {
        var flags = new HashSet<>(current.flags);
        var groups = new HashSet<>(current.groups);
        boolean changed;
        do {
            changed = false;
            for (var step : steps) {
                if (!step.rule.next.isEmpty() && !step.rule.next.equals(current.phase)) continue;
                if (current.usedTransitions.contains(step.id)) continue;
                if (reachable(step.rule, current.phase, flags, groups)) changed |= apply(step, flags, groups);
            }
        } while (changed);
        return new State(current.phase, Set.copyOf(flags), Set.copyOf(groups), current.usedTransitions);
    }

    private static boolean apply(Step step, Set<String> flags, Set<String> groups) {
        boolean changed = !step.rule.sets.isEmpty() && flags.add(step.rule.sets);
        if (step.action.equals("activate_group")) changed |= groups.add(step.group);
        return changed;
    }

    private static boolean reachable(Rule rule, String phase, Set<String> flags, Set<String> groups) {
        return (rule.phase.isEmpty() || rule.phase.equals(phase))
                && (rule.requires.isEmpty() || flags.contains(rule.requires))
                && (rule.cleared.isEmpty() || groups.contains(rule.cleared));
    }

    static ListTag records(CompoundTag all, String map) {
        var result = new ListTag();
        for (String id : all.getAllKeys().stream().sorted().toList()) {
            var row = all.getCompound(id);
            if (!map.isEmpty() && !map.equals(row.getString("map"))) continue;
            var copy = row.copy();
            copy.putString("id", id);
            result.add(copy);
        }
        return result;
    }
}