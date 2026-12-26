package com.sandrone.cs2pve.hunt;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Pure-Java DAG stage graph validator and progression cursor. */
public final class HuntStageGraph {
    public record ValidationResult(boolean valid, List<String> errors) {
        public static final ValidationResult OK = new ValidationResult(true, List.of());
    }

    private final Map<String, HuntMapDef.StageDef> stages;
    private final String startId;
    private String currentId;
    private boolean finished;

    public HuntStageGraph(HuntMapDef map) {
        this.stages = new LinkedHashMap<>();
        for (HuntMapDef.StageDef stage : map.stages()) {
            this.stages.put(stage.id(), stage);
        }
        this.startId = map.stages().isEmpty() ? "" : map.stages().get(0).id();
        this.currentId = this.startId;
    }

    public static ValidationResult validate(HuntMapDef map) {
        List<String> errors = new ArrayList<>();
        if (map == null || map.stages().isEmpty()) {
            return new ValidationResult(false, List.of("关卡至少需要 1 个阶段节点"));
        }
        Map<String, HuntMapDef.StageDef> byId = new LinkedHashMap<>();
        for (var s : map.stages()) {
            if (s.id() == null || s.id().isBlank()) {
                errors.add("存在空阶段 ID");
                continue;
            }
            if (byId.putIfAbsent(s.id(), s) != null) {
                errors.add("阶段 ID 重复: " + s.id());
            }
            if (s.type() == HuntMapDef.StageType.BOSS_ARENA && !map.bosses().containsKey(s.bossId())) {
                errors.add("BOSS 阶段缺少 Boss 定义: " + s.id() + " -> " + s.bossId());
            }
            for (String dId : s.destructibleIds()) {
                if (map.destructible(dId) == null) {
                    errors.add("阶段引用了不存在的可破坏目标: " + s.id() + " -> " + dId);
                }
            }
            for (String tId : s.trapIds()) {
                if (map.trap(tId) == null) {
                    errors.add("阶段引用了不存在的场景机关: " + s.id() + " -> " + tId);
                }
            }
        }
        // Check missing target edges
        for (var s : byId.values()) {
            for (String next : s.next()) {
                if (!byId.containsKey(next)) {
                    errors.add("阶段引用了不存在的后继节点: " + s.id() + " -> " + next);
                }
            }
        }
        // Cycle detection (3-color DFS)
        Map<String, Integer> color = new HashMap<>();
        for (String id : byId.keySet()) {
            if (color.getOrDefault(id, 0) == 0 && hasCycle(id, byId, color)) {
                errors.add("阶段图存在环路，包含节点: " + id);
            }
        }
        // Reachability from start
        String start = map.stages().get(0).id();
        Set<String> reachable = new HashSet<>();
        var queue = new ArrayDeque<String>();
        queue.add(start);
        reachable.add(start);
        while (!queue.isEmpty()) {
            String cur = queue.poll();
            var def = byId.get(cur);
            if (def == null) continue;
            for (String n : def.next()) {
                if (byId.containsKey(n) && reachable.add(n)) {
                    queue.add(n);
                }
            }
        }
        for (String id : byId.keySet()) {
            if (!reachable.contains(id)) {
                errors.add("阶段节点不可达: " + id);
            }
        }
        boolean hasTerminal = reachable.stream()
                .map(byId::get)
                .anyMatch(s -> s != null && s.next().isEmpty());
        if (!hasTerminal) {
            errors.add("阶段图缺少终点节点（next 为空）");
        }
        return errors.isEmpty() ? ValidationResult.OK : new ValidationResult(false, List.copyOf(errors));
    }

    private static boolean hasCycle(String node, Map<String, HuntMapDef.StageDef> byId,
                                    Map<String, Integer> color) {
        color.put(node, 1);
        var def = byId.get(node);
        if (def != null) {
            for (String next : def.next()) {
                if (!byId.containsKey(next)) continue;
                int c = color.getOrDefault(next, 0);
                if (c == 1) return true;
                if (c == 0 && hasCycle(next, byId, color)) return true;
            }
        }
        color.put(node, 2);
        return false;
    }

    public HuntMapDef.StageDef current() {
        return finished ? null : stages.get(currentId);
    }

    public String currentId() {
        return currentId;
    }

    public boolean isFinished() {
        return finished;
    }

    public void jumpTo(String stageId) {
        if (!stages.containsKey(stageId)) {
            throw new IllegalArgumentException("未知阶段: " + stageId);
        }
        this.currentId = stageId;
        this.finished = false;
    }

    /** Advances to the first next node (or chosen branch). Returns new stage, or null if cleared. */
    public HuntMapDef.StageDef advance(String branchChoice) {
        HuntMapDef.StageDef cur = current();
        if (cur == null) return null;
        if (cur.next().isEmpty()) {
            finished = true;
            return null;
        }
        String target = cur.next().get(0);
        if (branchChoice != null && cur.next().contains(branchChoice)) {
            target = branchChoice;
        }
        currentId = target;
        return stages.get(currentId);
    }

    public int indexOfCurrent() {
        int i = 0;
        for (String id : stages.keySet()) {
            i++;
            if (id.equals(currentId)) return i;
        }
        return 0;
    }

    public int totalStages() {
        return stages.size();
    }

    public void reset() {
        this.currentId = this.startId;
        this.finished = false;
    }
}
