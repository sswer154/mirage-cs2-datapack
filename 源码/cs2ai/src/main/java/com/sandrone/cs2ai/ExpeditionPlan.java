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

    static CompoundTag plans(CompoundTag layout, String map) {
        return layout.getCompound("expedition_plans").getCompound(map);
    }

    static String selected(CompoundTag layout, String map) {
        var plans = plans(layout, map);
        String id = layout.getCompound("active_expedition_plan").getString(map);
        return plans.contains(id) ? id : plans.getAllKeys().stream().sorted().findFirst().orElse("default");
    }

    static CompoundTag phases(CompoundTag layout, String map) {
        var plans = plans(layout, map);
        return plans.isEmpty() ? layout.getCompound("expedition_phases").getCompound(map)
                : plans.getCompound(selected(layout, map)).getCompound("phases");
    }

    static void writePhases(CompoundTag layout, String map, CompoundTag phases) {
        var plans = plans(layout, map);
        if (!plans.isEmpty()) plans.getCompound(selected(layout, map)).put("phases", phases);
        else {
            var legacy = layout.getCompound("expedition_phases");
            legacy.put(map, phases);
            layout.put("expedition_phases", legacy);
        }
    }

    static CompoundTag interactions(CompoundTag layout, String map, boolean includeInactive) {
        var result = new CompoundTag();
        var plans = plans(layout, map);
        var rules = plans.getCompound(selected(layout, map)).getCompound("rules");
        var bindings = layout.getCompound("interactions");
        for (String id : bindings.getAllKeys()) {
            var binding = bindings.getCompound(id);
            if (!map.equals(binding.getString("map"))) continue;
            if (plans.isEmpty()) result.put(id, binding.copy());
            else if (includeInactive || rules.contains(id)) {
                var row = binding.copy();
                for (String key : RULE_KEYS) row.remove(key);
                row.merge(rules.getCompound(id));
                result.put(id, row);
            }
        }
        return result;
    }

    private static final java.util.List<String> RULE_KEYS = java.util.List.of(
            "action", "group", "phase", "next", "cleared", "requires", "sets", "event", "hold", "players");

    static CompoundTag ruleFields(CompoundTag row) {
        var rules = new CompoundTag();
        for (String key : RULE_KEYS) if (row.contains(key)) rules.put(key, row.get(key).copy());
        return rules;
    }

    static void writeInteraction(CompoundTag layout, String map, String id, CompoundTag row) {
        var plans = plans(layout, map);
        if (plans.isEmpty()) {
            if (row != null) layout.getCompound("interactions").put(id, row);
            return;
        }
        var plan = plans.getCompound(selected(layout, map));
        var rules = plan.getCompound("rules");
        if (row == null) rules.remove(id);
        else rules.put(id, ruleFields(row));
        plan.put("rules", rules);
    }

    static ListTag listPlans(CompoundTag layout, String map) {
        var plans = planRows(layout, map);
        var list = new ListTag();
        for (String id : plans.getAllKeys().stream().sorted().toList()) {
            var row = new CompoundTag();
            row.putString("id", id);
            row.putString("name", plans.getCompound(id).getString("name"));
            list.add(row);
        }
        return list;
    }

    static CompoundTag planRows(CompoundTag layout, String map) {
        var plans = plans(layout, map);
        if (!plans.isEmpty()) return plans;
        var defaults = new CompoundTag();
        var row = new CompoundTag();
        row.putString("name", "默认方案");
        row.put("phases", phases(layout, map).copy());
        var rules = new CompoundTag();
        var interactions = interactions(layout, map, false);
        for (String id : interactions.getAllKeys()) rules.put(id, ruleFields(interactions.getCompound(id)));
        row.put("rules", rules);
        defaults.put("default", row);
        return defaults;
    }

    static String editPlan(CompoundTag layout, String map, String operation, String id, String name) {
        var plans = planRows(layout, map);
        String active = selected(layout, map);
        if (operation.equals("select_plan")) {
            if (!plans.contains(id)) return "方案已失效。";
            active = id;
        } else {
            boolean rename = operation.equals("rename_plan");
            if (name.isBlank() || name.length() > 48 || name.codePoints().anyMatch(Character::isISOControl))
                return "输入 1–48 字的方案名称。";
            for (String key : plans.getAllKeys()) {
                if ((!rename || !key.equals(active)) && name.equals(plans.getCompound(key).getString("name")))
                    return "方案名称重复。";
            }
            if (!rename && plans.size() >= 32) return "每张地图最多 32 套方案。";
            var plan = rename || operation.equals("copy_plan") ? plans.getCompound(active).copy() : new CompoundTag();
            plan.putString("name", name);
            if (!rename) active = java.util.UUID.randomUUID().toString();
            plans.put(active, plan);
        }
        savePlans(layout, map, plans, active);
        return "";
    }

    static void savePlans(CompoundTag layout, String map, CompoundTag plans, String active) {
        var all = layout.getCompound("expedition_plans");
        all.put(map, plans);
        layout.put("expedition_plans", all);
        var selections = layout.getCompound("active_expedition_plan");
        selections.putString(map, active);
        layout.put("active_expedition_plan", selections);
        layout.getCompound("expedition_phases").remove(map);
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
        // Ignore side effects that cannot change reachability (e.g. decorative interactions).
        var requiredFlags = new HashSet<String>();
        var requiredGroups = new HashSet<String>();
        for (var step : steps) {
            requiredFlags.add(step.rule.requires);
            requiredGroups.add(step.rule.cleared);
        }
        var initial = new State(start, Set.of(), Set.of(), Set.of());
        var queue = new ArrayDeque<State>();
        var visited = new java.util.LinkedHashSet<State>();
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
                if (previous.usedTransitions.contains(step.id)) continue;
                // A player may leave before completing any optional task in this phase.
                var flags = new HashSet<>(previous.flags);
                var groups = new HashSet<>(previous.groups);
                var used = new HashSet<>(previous.usedTransitions);
                boolean changed = !step.rule.sets.isEmpty() && requiredFlags.contains(step.rule.sets)
                        && flags.add(step.rule.sets);
                if (step.action.equals("activate_group") && requiredGroups.contains(step.group)) changed |= groups.add(step.group);
                String destination = step.rule.next.isEmpty() ? previous.phase : step.rule.next;
                if (!step.rule.next.isEmpty()) used.add(step.id);
                if (!changed && destination.equals(previous.phase) && step.rule.next.isEmpty()) continue;
                var next = new State(destination, Set.copyOf(flags), Set.copyOf(groups), Set.copyOf(used));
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
        for (var blocked : visited) {
            if (exits.contains(blocked)) continue;
            var missing = steps.stream().map(Step::rule)
                    .filter(r -> r.phase.isEmpty() || r.phase.equals(blocked.phase))
                    .map(Rule::requires).filter(f -> !f.isEmpty() && !blocked.flags.contains(f))
                    .distinct().sorted().toList();
            var incoming = steps.stream().filter(t -> blocked.usedTransitions.contains(t.id)
                    && t.rule.next.equals(blocked.phase)).map(Step::id).sorted().toList();
            return "无法到达撤离，阶段 " + blocked.phase + "，转移 " + incoming + "，缺少标记 " + missing;
        }
        return "";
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