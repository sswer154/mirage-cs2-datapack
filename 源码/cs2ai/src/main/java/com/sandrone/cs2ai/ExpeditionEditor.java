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
    private static final Set<String> ACTIONS = Set.of("activate_group", "evacuate", "stop_group", "open_door", "unlock_container", "update_task");
    private final BotAuthoring authoring;
    private final Map<UUID, Session> sessions = new HashMap<>();

    private record Session(String map, int token, CompoundTag layout) {}

    ExpeditionEditor(BotAuthoring authoring) {
        this.authoring = authoring;
    }

    void register() {
        var bus = NeoForge.EVENT_BUS;
        bus.addListener((PlayerEvent.PlayerLoggedOutEvent e) -> sessions.remove(e.getEntity().getUUID()));
        bus.addListener((PlayerEvent.PlayerChangedDimensionEvent e) -> sessions.remove(e.getEntity().getUUID()));
        bus.addListener((ServerStoppingEvent e) -> sessions.clear());
    }

    private static boolean allowed(ServerPlayer player) {
        return RegionEditor.previewTool(player.getMainHandItem()) && RegionEditor.canEdit(player);
    }

    void open(ServerPlayer player, String map, String page, String selected, String message) {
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
        var phases = ExpeditionPlan.phases(layout, map);
        int token = player.getRandom().nextInt(1, Integer.MAX_VALUE);
        sessions.put(player.getUUID(), new Session(map, token, layout));
        var data = new CompoundTag();
        data.putInt("token", token);
        data.putString("map", map);
        data.putString("page", page);
        data.putString("selected", selected);
        data.putString("message", message);
        data.put("phases", ExpeditionPlan.records(phases, ""));
        data.put("groups", ExpeditionPlan.records(layout.getCompound("groups"), map));
        data.put("regions", ExpeditionPlan.records(regions, ""));
        data.put("interactions", ExpeditionPlan.records(layout.getCompound("interactions"), map));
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
        if (!Set.of("phases", "groups", "interactions").contains(page)) return;
        String selected = request.getString("selected");
        if (selected.length() > 36) return;
        String message;
        if (request.getString("op").equals("check")) message = diagnose(root, session.map);
        else if (request.getString("op").equals("stop_trial")) {
            authoring.clearGroup(player.getUUID());
            message = "已清理试跑 Bot。";
        } else if (request.getString("op").equals("trial")) {
            message = trial(player, root, session.map, page, selected);
        }
        else {
            if (!section(session.layout, session.map, page).getCompound(selected)
                    .equals(section(root, session.map, page).getCompound(selected))) {
                open(player, session.map, page, selected, "这一项已被其他管理员修改，请重新编辑。");
                return;
            }
            if (page.equals("phases") && selected.isEmpty()) {
                if (!ExpeditionPlan.phases(root, session.map).equals(ExpeditionPlan.phases(session.layout, session.map))) {
                    open(player, session.map, page, "", "阶段列表已更新，请重新编辑。");
                    return;
                }
                selected = UUID.randomUUID().toString();
            }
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
            if (message.isEmpty()) {
                storage.set(BotAuthoring.STORAGE, root);
                message = "已保存。";
            }
        }
        open(player, session.map, page, selected, message);
    }

    private String trial(ServerPlayer player, CompoundTag layout, String map, String page, String selected) {
        if (page.equals("groups")) return authoring.tryGroupPreview(player, map, Set.of(selected));
        var rows = layout.getCompound("interactions");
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
        if (ids.isEmpty()) return "匹配交互 " + matched + " 项，当前试跑范围没有要生成的小队。";
        return authoring.tryGroupPreview(player, map, ids);
    }

    private static CompoundTag section(CompoundTag layout, String map, String page) {
        return page.equals("phases") ? ExpeditionPlan.phases(layout, map) : layout.getCompound(page);
    }

    static String savePhase(CompoundTag root, String map, String id, CompoundTag input) {
        var all = root.getCompound("expedition_phases");
        var phases = all.getCompound(map);
        String name = input.getString("name").strip();
        String hint = input.getString("hint").strip();
        if (!validText(name, 48) || hint.length() > 120 || hint.codePoints().anyMatch(Character::isISOControl)) return "阶段名称或提示无效。";
        if (!phases.contains(id) && phases.size() >= 32) return "每图最多 32 个阶段。";
        for (String existing : phases.getAllKeys()) {
            if (!existing.equals(id) && phases.getCompound(existing).getString("name").equals(name)) return "阶段名称重复。";
        }
        var phase = new CompoundTag();
        phase.putString("name", name);
        phase.putString("hint", hint);
        phase.putBoolean("entry", phases.isEmpty() || input.getBoolean("entry") || phases.getCompound(id).getBoolean("entry"));
        if (phase.getBoolean("entry")) for (String existing : phases.getAllKeys()) phases.getCompound(existing).remove("entry");
        phases.put(id, phase);
        all.put(map, phases);
        root.put("expedition_phases", all);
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
        group.putString("name", name);
        group.putInt("simultaneous", policy.simultaneous());
        group.putInt("replacements", policy.replacements());
        group.putInt("delay", policy.delay());
        for (String key : java.util.List.of("spawn_area", "patrol_area", "chase_area")) group.putString(key, input.getString(key));
        return "";
    }

    static String saveInteraction(CompoundTag root, String map, String id, CompoundTag input) {
        var row = root.getCompound("interactions").getCompound(id);
        String action = input.getString("action");
        String group = input.getString("group");
        var groups = root.getCompound("groups");
        if (!map.equals(row.getString("map")) || !ACTIONS.contains(action)) return "请选择已经绑定的交互。";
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
        return "";
    }

    private static String diagnose(CompoundTag layout, String map) {
        var rows = layout.getCompound("interactions");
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