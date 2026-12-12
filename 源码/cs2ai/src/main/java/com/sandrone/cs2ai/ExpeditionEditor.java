package com.sandrone.cs2ai;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

final class ExpeditionEditor {
    private static final Set<String> ACTIONS = Set.of("", "activate_group", "evacuate", "stop_group", "open_door", "unlock_container", "update_task");
    private final BotAuthoring authoring;
    private final Map<UUID, Session> sessions = new HashMap<>();
    private final Map<ServerPlayer, Undo> undo = new java.util.WeakHashMap<>();

    private record Session(String map, int token, CompoundTag layout) {}

    record Undo(String map, String plan, String page, String selected, CompoundTag before, CompoundTag after,
                CompoundTag activeRules) {
        boolean restore(CompoundTag root) {
            if (!plan.equals(ExpeditionPlan.selected(root, map)) || !after.equals(editValue(root, map, page, selected))) return false;
            switch (page) {
                case "phases" -> {
                    if (!activeRules.equals(ExpeditionPlan.interactions(root, map, false))) return false;
                    ExpeditionPlan.writePhases(root, map, before.copy());
                }
                case "groups" -> root.getCompound("groups").put(selected, before.copy());
                case "interactions" -> ExpeditionPlan.writeInteraction(root, map, selected,
                        before.getString("action").isEmpty() ? null : before);
                default -> { return false; }
            }
            return true;
        }
    }

    ExpeditionEditor(BotAuthoring authoring) {
        this.authoring = authoring;
    }

    void register() {
        var bus = NeoForge.EVENT_BUS;
        bus.addListener((PlayerEvent.PlayerLoggedOutEvent e) -> sessions.remove(e.getEntity().getUUID()));
        bus.addListener((PlayerEvent.PlayerChangedDimensionEvent e) -> sessions.remove(e.getEntity().getUUID()));
        bus.addListener((ServerStoppingEvent e) -> {
            sessions.clear();
            undo.clear();
        });
    }

    private static boolean allowed(ServerPlayer player) {
        return RegionEditor.previewTool(player.getMainHandItem()) && RegionEditor.canEdit(player);
    }

    void open(ServerPlayer player, String map, String page, String selected, String message) {
        open(player, map, page, selected, message, false);
    }

    private void open(ServerPlayer player, String map, String page, String selected, String message, boolean retry) {
        if (!allowed(player) || map.length() > 32) return;
        var regions = ExpeditionRun.runtimeRegions(player.server, map);
        if (regions == null) {
            RegionEditor.say(player, "请先选择合作 PvE 的地图探索地图。");
            return;
        }
        if (player.connection == null || !NetworkRegistry.hasChannel(player.connection, ExpeditionEditorWire.Open.TYPE.id())) {
            RegionEditor.say(player, "请更新 CS2 AI 客户端以打开副本编辑器。");
            return;
        }
        var layout = player.server.getCommandStorage().get(BotAuthoring.STORAGE).copy();
        authoring.changeTrialMap(player, map);
        var phases = ExpeditionPlan.phases(layout, map);
        int token = player.getRandom().nextInt(1, Integer.MAX_VALUE);
        sessions.put(player.getUUID(), new Session(map, token, layout));
        var data = new CompoundTag();
        data.putInt("token", token);
        data.putString("map", map);
        data.putString("page", page);
        data.putString("selected", selected);
        data.putString("message", message);
        data.putString("simulation", authoring.previewControl(player, map, "status", ""));
        data.putBoolean("retry", retry);
        var last = undo.get(player);
        data.putBoolean("can_undo", last != null && last.map.equals(map) && last.plan.equals(ExpeditionPlan.selected(layout, map)));
        data.putString("plan", ExpeditionPlan.selected(layout, map));
        data.put("plans", ExpeditionPlan.listPlans(layout, map));
        data.put("phases", ExpeditionPlan.records(phases, ""));
        data.put("groups", ExpeditionPlan.records(layout.getCompound("groups"), map));
        var members = new net.minecraft.nbt.ListTag();
        var placements = layout.getCompound("placements");
        for (String id : placements.getAllKeys().stream().sorted().toList()) {
            var p = placements.getCompound(id);
            if (!map.equals(p.getString("map")) || p.getString("group").isEmpty()) continue;
            var row = new CompoundTag();
            row.putString("id", id);
            row.putString("group", p.getString("group"));
            row.putString("name", p.getCompound("setup").getString("name") + " · " + id.substring(0, Math.min(6, id.length())));
            members.add(row);
        }
        data.put("members", members);
        data.put("regions", ExpeditionPlan.records(regions, ""));
        data.put("interactions", ExpeditionPlan.records(ExpeditionPlan.interactions(layout, map, true), map));
        PacketDistributor.sendToPlayer(player, new ExpeditionEditorWire.Open(data));
    }

    void edit(ServerPlayer player, ExpeditionEditorWire.Edit packet) {
        if (!allowed(player)) return;
        var request = packet.data();
        if (request.getString("op").equals("open")) {
            open(player, request.getString("map"), "phases", "", "");
            return;
        }
        var session = sessions.get(player.getUUID());
        if (session == null || session.token != request.getInt("token")) return;
        sessions.remove(player.getUUID());
        var storage = player.server.getCommandStorage();
        var root = storage.get(BotAuthoring.STORAGE).copy();
        String page = request.getString("page");
        if (!Set.of("phases", "groups", "interactions", "plans").contains(page)
                || ExpeditionRun.runtimeRegions(player.server, session.map) == null) return;
        String selected = request.getString("selected");
        if (selected.length() > 36) return;
        String operation = request.getString("op");
        if (!ExpeditionPlan.selected(root, session.map).equals(ExpeditionPlan.selected(session.layout, session.map))) {
            open(player, session.map, page, "", "当前方案已变化，请重新编辑。");
            return;
        }
        if (Set.of("select_plan", "new_plan", "copy_plan", "rename_plan").contains(operation)) {
            String result = ExpeditionPlan.editPlan(root, session.map, operation, request.getString("plan_id"),
                    request.getString("plan_name").strip());
            if (result.isEmpty()) {
                authoring.clearGroup(player.getUUID());
                storage.set(BotAuthoring.STORAGE, root);
            }
            open(player, session.map, page, "", result.isEmpty() ? "已保存并选用方案。" : result, !result.isEmpty());
            return;
        }
        if (operation.startsWith("sim_")) {
            String result = authoring.previewControl(player, session.map, operation.substring(4), selected);
            open(player, session.map, page, selected, result);
            return;
        }
        if (operation.equals("undo")) {
            var last = undo.get(player);
            if (last == null || !last.map.equals(session.map)) {
                open(player, session.map, page, selected, "当前地图没有可撤回的保存。");
                return;
            }
            if (!last.restore(root)) {
                open(player, session.map, page, selected, "保存后的数据已变化，无法撤回。");
                return;
            }
            undo.remove(player);
            storage.set(BotAuthoring.STORAGE, root);
            open(player, session.map, last.page, last.selected, "已撤回上次保存。");
            return;
        }
        if (page.equals("plans") || !Set.of("save", "trial", "simulate", "stop_trial", "check").contains(operation)) return;
        String message;
        if (operation.equals("check")) message = diagnose(root, session.map);
        else if (operation.equals("stop_trial")) {
            authoring.clearGroup(player.getUUID());
            message = "已清理试跑 Bot。";
        } else if (operation.equals("trial") || operation.equals("simulate")) {
            message = trial(player, root, session.map, page, selected, operation.equals("simulate"));
        } else {
            if (!section(session.layout, session.map, page).getCompound(selected)
                    .equals(section(root, session.map, page).getCompound(selected))) {
                open(player, session.map, page, selected, "这一项已被其他管理员修改，请重新编辑。");
                return;
            }
            if (page.equals("phases")) {
                if (!ExpeditionPlan.phases(root, session.map).equals(ExpeditionPlan.phases(session.layout, session.map))) {
                    open(player, session.map, page, selected, "阶段列表已更新，请重新编辑。");
                    return;
                }
                if (selected.isEmpty()) selected = UUID.randomUUID().toString();
            }
            var before = editValue(root, session.map, page, selected).copy();
            message = switch (page) {
                case "phases" -> savePhase(root, session.map, selected, request);
                case "groups" -> {
                    var regions = ExpeditionRun.runtimeRegions(player.server, session.map);
                    if (regions == null || java.util.List.of("spawn_area", "patrol_area", "chase_area").stream()
                            .map(request::getString).anyMatch(id -> !id.isEmpty() && !regions.contains(id))) {
                        yield "指定的区域已失效。";
                    }
                    yield saveGroup(root, session.map, selected, request);
                }
                default -> saveInteraction(root, session.map, selected, request);
            };
            if (!message.isEmpty()) {
                open(player, session.map, page, request.getString("selected"), message, true);
                return;
            }
            var after = editValue(root, session.map, page, selected).copy();
            if (!after.equals(before)) {
                undo.put(player, new Undo(session.map, ExpeditionPlan.selected(root, session.map), page, selected, before, after,
                        page.equals("phases") ? ExpeditionPlan.interactions(root, session.map, false) : new CompoundTag()));
            }
            storage.set(BotAuthoring.STORAGE, root);
            message = "已保存。";
        }
        open(player, session.map, page, selected, message);
    }

    private String trial(ServerPlayer player, CompoundTag layout, String map, String page, String selected, boolean simulate) {
        if (page.equals("groups")) return simulate ? authoring.simulateGroup(player, map, Set.of(selected), "") : authoring.tryGroupPreview(player, map, Set.of(selected));
        var rows = ExpeditionPlan.interactions(layout, map, false);
        var ids = new java.util.LinkedHashSet<String>();
        if (page.equals("phases") && !ExpeditionPlan.phases(layout, map).contains(selected)) return "请先选择已保存阶段。";
        int matched = 0;
        for (var id : rows.getAllKeys()) {
            var row = rows.getCompound(id);
            if (!map.equals(row.getString("map"))) continue;
            if (page.equals("interactions") ? !id.equals(selected)
                    : !row.getString("phase").isEmpty() && !row.getString("phase").equals(selected)) continue;
            matched++;
            if (row.getString("action").equals("activate_group")) ids.add(row.getString("group"));
        }
        if (simulate && page.equals("phases")) return authoring.simulateGroup(player, map, Set.of(), selected);
        if (ids.isEmpty()) return "匹配交互 " + matched + " 项，当前试跑范围没有要生成的小队。";
        return simulate ? authoring.simulateGroup(player, map, ids, "") : authoring.tryGroupPreview(player, map, ids);
    }

    private static CompoundTag section(CompoundTag layout, String map, String page) {
        return switch (page) {
            case "phases" -> ExpeditionPlan.phases(layout, map);
            case "interactions" -> ExpeditionPlan.interactions(layout, map, true);
            default -> layout.getCompound(page);
        };
    }

    private static CompoundTag editValue(CompoundTag root, String map, String page, String selected) {
        var section = section(root, map, page);
        return page.equals("phases") ? section : section.getCompound(selected);
    }

    static String savePhase(CompoundTag root, String map, String id, CompoundTag input) {
        var phases = ExpeditionPlan.phases(root, map);
        String name = input.getString("name").strip();
        String hint = input.getString("hint").strip();
        if (!validText(name, 48) || hint.length() > 120 || hint.codePoints().anyMatch(Character::isISOControl)) return "阶段名称或提示无效。";
        if (!phases.contains(id) && phases.size() >= 32) return "每套方案最多 32 个阶段。";
        for (String existing : phases.getAllKeys()) {
            if (!existing.equals(id) && phases.getCompound(existing).getString("name").equals(name)) return "阶段名称重复。";
        }
        var phase = new CompoundTag();
        phase.putString("name", name);
        phase.putString("hint", hint);
        phase.putBoolean("entry", phases.isEmpty() || input.getBoolean("entry") || phases.getCompound(id).getBoolean("entry"));
        if (phase.getBoolean("entry")) for (String existing : phases.getAllKeys()) phases.getCompound(existing).remove("entry");
        phases.put(id, phase);
        ExpeditionPlan.writePhases(root, map, phases);
        return "";
    }

    static String saveGroup(CompoundTag root, String map, String id, CompoundTag input) {
        var groups = root.getCompound("groups");
        var group = groups.getCompound(id);
        String name = input.getString("name").strip();
        var policy = ExpeditionPlan.Reinforcements.read(input);
        if (!map.equals(group.getString("map")) || !validText(name, 48) || !policy.valid()) return "小队名称或补员参数无效。";
        if (groups.getAllKeys().stream().filter(other -> !id.equals(other)).map(groups::getCompound)
                .anyMatch(other -> map.equals(other.getString("map")) && name.equals(other.getString("name")))) return "小队名称重复。";
        var options = input.getCompound("members");
        var normalized = new CompoundTag();
        int leaders = 0;
        if (options.size() > 64) return "成员数量超过上限";
        for (String key : options.getAllKeys()) {
            var placement = root.getCompound("placements").getCompound(key);
            if (!map.equals(placement.getString("map")) || !id.equals(placement.getString("group"))) continue;
            var row = options.getCompound(key);
            String guard = row.getString("guard");
            if (!guard.isEmpty() && (guard.equals(key) || !id.equals(root.getCompound("placements").getCompound(guard).getString("group"))))
                return "护卫目标必须是其他小队成员";
            String phase = row.getString("phase");
            if (!phase.isEmpty() && !ExpeditionPlan.phases(root, map).contains(phase)) return "指定阶段不存在";
            if (!Set.of("", "ASSAULT", "SUPPORT", "SNIPER", "LEADER").contains(row.getString("role"))
                    || !BotPolicy.IDENTITIES.contains(row.getString("identity"))
                    || !Set.of("", "hold", "escort", "patrol").contains(row.getString("task"))) return "无效成员配置";
            if (row.getString("role").equals("LEADER") && ++leaders > 1) return "一个小队只能指定一名队长";
            var clean = new CompoundTag();
            for (String k : java.util.List.of("guard", "role", "identity", "phase", "task", "patrol", "collect")) {
                var v = row.getString(k);
                if (v.length() > 36 || ((k.equals("collect") || k.equals("patrol")) && !Set.of("", "on", "off").contains(v)))
                    return "无效成员选项";
                if (!v.isEmpty()) clean.putString(k, v);
            }
            normalized.put(key, clean);
        }
        group.put("members", normalized);
        group.putString("succession", input.getString("succession").equals("off") ? "off" : "on");
        group.putString("name", name);
        group.putInt("simultaneous", policy.simultaneous());
        group.putInt("replacements", policy.replacements());
        group.putInt("delay", policy.delay());
        for (String key : java.util.List.of("spawn_area", "patrol_area", "chase_area")) group.putString(key, input.getString(key));
        return "";
    }

    static String saveInteraction(CompoundTag root, String map, String id, CompoundTag input) {
        var row = ExpeditionPlan.interactions(root, map, true).getCompound(id);
        String action = input.getString("action");
        String group = input.getString("group");
        var groups = root.getCompound("groups");
        if (!map.equals(row.getString("map")) || !ACTIONS.contains(action)) return "请选择已经绑定的交互。";
        if (action.isEmpty()) {
            if (ExpeditionPlan.plans(root, map).isEmpty()) {
                ExpeditionPlan.savePlans(root, map, ExpeditionPlan.planRows(root, map), "default");
            }
            ExpeditionPlan.writeInteraction(root, map, id, null);
            return "";
        }
        if ((action.equals("activate_group") || action.equals("stop_group"))
                && !map.equals(groups.getCompound(group).getString("map"))) return "请选择当前地图的小队。";
        if ((action.equals("open_door") || action.equals("unlock_container")) && !row.contains("point"))
            return "门或容器需要绑定一个方块。";
        var rule = ExpeditionPlan.Rule.read(input);
        if (!ExpeditionPlan.validRule(rule, ExpeditionPlan.phases(root, map), groups, map, row.contains("region"),
                action.equals("evacuate"))) return "阶段、标记、计时或触发方式无效。";
        row.putString("action", action);
        row.putString("group", group);
        row.putString("phase", rule.phase());
        row.putString("next", rule.next());
        row.putString("cleared", rule.cleared());
        row.putString("requires", rule.requires());
        row.putString("sets", rule.sets());
        row.putString("event", rule.event());
        row.putInt("hold", rule.hold());
        row.putInt("players", rule.players());
        ExpeditionPlan.writeInteraction(root, map, id, row);
        return "";
    }

    private static String diagnose(CompoundTag layout, String map) {
        var rows = ExpeditionPlan.interactions(layout, map, false);
        var rules = new LinkedHashMap<String, CompoundTag>();
        for (String id : rows.getAllKeys()) if (map.equals(rows.getCompound(id).getString("map"))) rules.put(id, rows.getCompound(id));
        if (rules.values().stream().noneMatch(row -> row.getString("action").equals("evacuate"))) return "缺少撤离区域。";
        String error = ExpeditionPlan.validateGraph(ExpeditionPlan.phases(layout, map), rules);
        return error.isEmpty() ? "阶段和撤离路径检查通过。" : error;
    }

    private static boolean validText(String text, int limit) {
        return !text.isBlank() && text.length() <= limit && text.codePoints().noneMatch(Character::isISOControl);
    }
}