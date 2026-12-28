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
        if ("metro_zero".equals(map.id())) validateMetroBounds(map, errors);
        unique("目标", map.destructibles().stream().map(HuntMapDef.DestructibleDef::id).toList(), errors);
        unique("机关", map.traps().stream().map(HuntMapDef.TrapDef::id).toList(), errors);
        List<HuntMapDef.Box> gates = new ArrayList<>();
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
            validatePlacement(map, s, gates, errors);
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
        if (gates.stream().mapToLong(HuntMapDef.Box::volume).sum() > 8192) {
            errors.add("全图闸门超过 8192 格");
        }
        for (var point : map.interactions()) {
            var stage = byId.get(point.stageId());
            if (!point.stageId().isEmpty() && stage == null) errors.add("交互点阶段不存在 " + point.stageId());
            if (point.action() == HuntMapDef.InteractionAction.READY && (stage == null || !stage.confirm())) {
                errors.add("集结开关必须绑定可确认的阶段 " + point.stageId());
            }
            if (point.action() == HuntMapDef.InteractionAction.TRAP && (map.trap(point.trapId()) == null
                    || stage == null || !stage.trapIds().contains(point.trapId()))) {
                errors.add("交互点未绑定本阶段机关 " + point.trapId());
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

    /** Bound all map-authored writes and teleports to the 400 × 64 × 240 deployed schematic. */
    private static void validateMetroBounds(HuntMapDef map, List<String> errors) {
        var bounds = new HuntMapDef.Box(new HuntMapDef.Vec3i(-16, -24, -40), new HuntMapDef.Vec3i(383, 39, 199));
        if (!map.anchorOrigin().equals(HuntMapDef.Vec3i.ZERO) || !map.spawnOffset().equals(HuntMapDef.Vec3i.ZERO)) {
            errors.add("地铁必须以起始安全屋脚位为原点");
        }
        for (var obj : map.destructibles()) {
            if (!bounds.contains(obj.pos()) || !bounds.contains(obj.boxMin()) || !bounds.contains(obj.boxMax())) {
                errors.add("目标超出投影 " + obj.id());
            }
            if (obj.kind() == HuntDestructible.Kind.BARRICADE) {
                var a = obj.boxMin();
                var b = obj.boxMax();
                long blocks = (Math.abs(a.x() - (long) b.x()) + 1) * (Math.abs(a.y() - (long) b.y()) + 1)
                        * (Math.abs(a.z() - (long) b.z()) + 1);
                if (blocks > 512) errors.add("路障过大 " + obj.id());
            }
        }
        for (var point : map.interactions()) {
            if (!bounds.contains(point.area().min()) || !bounds.contains(point.area().max())) {
                errors.add("交互点超出投影 " + point.area());
            }
        }
        for (var t : map.traps()) if (!bounds.contains(t.pos())) errors.add("机关超出投影 " + t.id());
        for (var sh : map.safehouses()) if (!bounds.contains(sh.pos())) errors.add("安全屋超出投影 " + sh.id());
        for (var stage : map.stages()) {
            if (stage.arrival() == null) errors.add("地铁阶段缺少到达区 " + stage.id());
            var areas = new ArrayList<>(stage.gates());
            areas.addAll(stage.entryGates());
            if (stage.arena() != null) areas.add(stage.arena());
            if (stage.arrival() != null) areas.add(stage.arrival());
            if (!bounds.contains(stage.objectivePos()) || !bounds.contains(stage.teleportOffset())
                    || areas.stream().anyMatch(b -> !bounds.contains(b.min()) || !bounds.contains(b.max()))
                    || stage.portals().stream().anyMatch(p -> !bounds.contains(p.pos()))) {
                errors.add("阶段坐标超出投影 " + stage.id());
            }
        }
    }

    private static void unique(String label, List<String> ids, List<String> errors) {
        Set<String> seen = new HashSet<>();
        for (String id : ids) {
            if (id.isBlank() || !seen.add(id)) errors.add(label + " ID 为空或重复 " + id);
        }
    }

    private static void validatePlacement(HuntMapDef map, HuntMapDef.StageDef s,
                                          List<HuntMapDef.Box> gates, List<String> errors) {
        String name = s.id() + " ";
        unique(name + "目标", s.destructibleIds(), errors);
        unique(name + "机关", s.trapIds(), errors);
        unique(name + "刷口", s.portals().stream().map(HuntMapDef.PortalDef::id).toList(), errors);
        if ((s.assembly() || s.confirm()) && s.arrival() == null) errors.add(name + "集结缺少到达区");
        if (s.arena() != null && (s.type() != HuntMapDef.StageType.BOSS_ARENA || !s.confirm()
                || !s.arena().contains(s.teleportOffset()) || !s.arena().contains(s.objectivePos()))) {
            errors.add(name + "封闭首领战需要确认，且出生点与入场点均须位于场内");
        }
        if (s.arrival() != null && (s.type() == HuntMapDef.StageType.HOLD_TIMER
                || s.type() == HuntMapDef.StageType.ESCAPE_RUN) && s.durationSeconds() == 0) {
            errors.add(name + "限时阶段缺少有效时长");
        }
        if (s.waveBudget() > 10000 || s.durationSeconds() > 86400) errors.add(name + "波次或时长超出范围");
        if (s.waveBudget() > 0 && s.portals().stream().noneMatch(p -> p.requiresNest().isEmpty())) {
            errors.add(name + "常规敌潮至少需要一个无条件刷口");
        }
        for (var p : s.portals()) {
            if (!p.requiresNest().isEmpty()) {
                var d = map.destructible(p.requiresNest());
                if (d == null || d.kind() != HuntDestructible.Kind.NEST || !s.destructibleIds().contains(d.id())) {
                    errors.add(name + p.id() + " 未绑定本阶段母巢");
                }
            }
            if (s.arena() != null && !s.arena().contains(p.pos())) errors.add(name + p.id() + " 刷口在场外");
        }
        for (var group : List.of(s.entryGates(), s.gates())) {
            for (var gate : group) {
                if (gate.volume() > 512 || gate.contains(map.spawnOffset())
                        || gates.stream().anyMatch(gate::intersects)) {
                    errors.add(name + "闸门过大、覆盖出生点或重复占位 " + gate);
                } else {
                    gates.add(gate);
                }
            }
        }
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
