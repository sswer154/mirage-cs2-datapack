package com.sandrone.cs2shop;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Items;

final class LobbyMapEditor {
    private static final int PAGE_SIZE = 28;
    private static final String TOOL_KEY = "cs2_map_editor_tool";
    private static final Map<ServerPlayer, Deletion> DELETIONS = new WeakHashMap<>();

    private LobbyMapEditor() {}

    private record View(String key, int mapsPage, int pointsPage) {
        String argument() { return key + ":" + mapsPage + ":" + pointsPage; }
        View withPointsPage(int page) { return new View(key, mapsPage, page); }
    }

    private record Deletion(UUID token, View view, LobbyMaps.MapEntry map, int index, int expiry) {}

    static boolean canEdit(ServerPlayer player) {
        return (player.hasPermissions(2) || MapWhitelist.canEdit(player)) && LobbyMenu.idle(player.server);
    }

    static int denied(ServerPlayer player) {
        return LobbyMaps.reply(player.createCommandSourceStack(), "仅限管理员在大厅编辑地图", 0);
    }

    static String render(ServerPlayer player, String page, String argument, List<ShopDefinition.ShopEntry> entries) {
        var parts = argument.split(" ");
        var view = parseView(parts[0]);
        var map = view == null ? null : LobbyMaps.all(player.server).get(view.key);
        if (map == null) {
            entries.add(LobbyMenu.icon(22, Items.BARRIER, "找不到地图", ""));
            entries.add(LobbyMenu.icon(49, Items.ARROW, "返回地图编辑列表", "page edit_maps"));
            return "地图编辑";
        }

        switch (page) {
            case "edit_delete" -> {
                Deletion pending = DELETIONS.get(player);
                if (pending != null && view.equals(pending.view) && LobbyMaps.canDelete(player)
                        && player.server.getTickCount() < pending.expiry) {
                    String subject = pending.index < 0 ? map.name()
                            : roleName(pending.map.points().get(pending.index).role());
                    entries.add(LobbyMenu.icon(13, Items.PAPER, subject, ""));
                    entries.add(LobbyMenu.icon(31, Items.RED_WOOL, "确认删除",
                            "mapedit confirm " + view.argument() + " " + pending.token, "确认后将从地图配置移除"));
                } else {
                    entries.add(LobbyMenu.icon(22, Items.BARRIER, "删除确认已失效", ""));
                }
                backToPoints(entries, view);
                return "确认删除";
            }
            case "edit_map_mode" -> {
                var modes = LobbyMenu.Mode.values();
                for (int i = 0; i < modes.length; i++) {
                    var mode = modes[i];
                    entries.add(LobbyMenu.icon(20 + i, mode.icon(), mode.name,
                            "page edit_map_submode " + view.argument() + " " + mode.id));
                }
                backToPoints(entries, view);
                return "修改地图模式";
            }
            case "edit_map_submode" -> {
                var mode = parts.length == 2 ? LobbyMenu.Mode.byId(parts[1]) : null;
                if (mode != null) {
                    for (int i = 0; i < mode.editableSubmodes.size(); i++) {
                        String submode = mode.editableSubmodes.get(i);
                        entries.add(LobbyMenu.icon(20 + i, mode.icon(), LobbyMenu.submodeName(submode),
                                "mapedit setmode " + view.argument() + " " + mode.id + " " + submode));
                    }
                }
                arrow(entries, 49, "返回模式列表", "edit_map_mode", view.argument());
                return "修改地图子模式";
            }
            case "edit_add" -> {
                var roles = LobbyMaps.roles(LobbyMenu.Mode.byId(map.mode()));
                for (int i = 0; i < roles.size(); i++) {
                    String role = roles.get(i);
                    entries.add(LobbyMenu.icon(19 + i, Items.ENDER_PEARL, roleName(role),
                            "mapedit add " + view.argument() + " " + role, "保存当前位置和朝向"));
                }
                backToPoints(entries, view);
                return "新增点位";
            }
            case "edit_range_copy" -> {
                var ranges = LobbyMaps.all(player.server).entrySet().stream()
                        .filter(entry -> !entry.getKey().equals(view.key()) && LobbyMaps.boundary(entry.getValue()) != null)
                        .sorted(java.util.Map.Entry.comparingByKey()).toList();
                int pageIndex = parts.length == 2 ? Math.clamp(number(parts[1], 0), 0, Math.max(0, (ranges.size() - 1) / 28)) : 0;
                for (int i = pageIndex * 28; i < Math.min(ranges.size(), (pageIndex + 1) * 28); i++) {
                    var row = ranges.get(i);
                    int offset = i % 28;
                    entries.add(LobbyMenu.icon(10 + offset % 7 + 9 * (offset / 7), Items.MAP,
                            row.getValue().name(), "mapedit copyrange " + view.argument() + " " + row.getKey()));
                }
                if (pageIndex > 0) arrow(entries, 45, "上一页", "edit_range_copy", view.argument() + " " + (pageIndex - 1));
                if ((pageIndex + 1) * 28 < ranges.size()) arrow(entries, 53, "下一页", "edit_range_copy", view.argument() + " " + (pageIndex + 1));
                backToPoints(entries, view);
                return "复用已有地图范围";
            }
            case "edit_scope" -> {
                int index = parts.length == 3 ? number(parts[1], -1) : -1;
                Integer fingerprint = parts.length == 3 ? integer(parts[2]) : null;
                var point = findPoint(map, index, fingerprint);
                if (point != null) {
                    int slot = 19;
                    for (var mode : LobbyMenu.Mode.values()) for (String submode : mode.editableSubmodes) {
                        String scope = mode.id + "/" + submode;
                        if (!LobbyMaps.scopeAllowed(point, scope)) continue;
                        entries.add(LobbyMenu.modeIcon(slot++, mode.icon(), LobbyMaps.scopes(map, point).contains(scope),
                                mode.name + " · " + LobbyMenu.submodeName(submode), "mapedit scope " + view.argument()
                                        + " " + index + " " + fingerprint + " " + scope));
                    }
                    arrow(entries, 49, "返回点位", "edit_point", view.argument() + " " + index + " " + fingerprint);
                } else backToPoints(entries, view);
                return "点位用途";
            }
            case "edit_point" -> {
                int index = parts.length == 3 ? number(parts[1], -1) : -1;
                Integer fingerprint = parts.length == 3 ? integer(parts[2]) : null;
                var point = findPoint(map, index, fingerprint);
                if (point == null) {
                    entries.add(LobbyMenu.icon(22, Items.BARRIER, "点位已变更", "", "返回列表刷新"));
                } else {
                    entries.add(pointIcon(13, index, point, ""));
                    entries.add(LobbyMenu.icon(31, Items.ENDER_PEARL, "用当前位置更新",
                            "mapedit replace " + view.argument() + " " + index + " " + fingerprint,
                            "保留点位类型，更新维度、坐标和朝向"));
                    entries.add(LobbyMenu.icon(29, Items.ENDER_EYE, "传送到点位",
                            "mapedit teleport " + view.argument() + " " + index + " " + fingerprint));
                    entries.add(LobbyMenu.icon(27, Items.ENDER_PEARL, "新增点位",
                            "page edit_add " + view.argument(), "保存当前位置与朝向"));
                    String pointArg = view.argument() + " " + index + " " + fingerprint;
                    entries.add(LobbyMenu.icon(20, Items.SLIME_BALL, "球形范围", "mapedit shape " + pointArg + " sphere"));
                    entries.add(LobbyMenu.icon(21, Items.BRICKS, "长方体范围", "mapedit shape " + pointArg + " box"));
                    entries.add(LobbyMenu.icon(22, Items.HONEYCOMB, "圆柱范围", "mapedit shape " + pointArg + " cylinder"));
                    entries.add(LobbyMenu.icon(23, Items.SPYGLASS, "现场预览", "mapedit preview " + pointArg));
                    entries.add(LobbyMenu.icon(24, Items.WRITABLE_BOOK, "精确尺寸", "", "/cs2pointrange " + view.key + " " + (index + 1)
                            + " <sphere|box|cylinder> <X> <Y> <Z>", "X/Y/Z 为半径、半高或半边长",
                            "坐标和朝向：move <X> <Y> <Z> <yaw> <pitch>"));
                    entries.add(LobbyMenu.icon(25, Items.BLAZE_ROD, "领取描边工具", "mapedit polygon " + pointArg,
                            "沿地面依次选择顶点，蹲下右键闭合"));
                    entries.add(LobbyMenu.icon(32, Items.COMPARATOR, "选择点位用途", "page edit_scope " + pointArg));
                    if (LobbyMaps.canDelete(player)) {
                        entries.add(LobbyMenu.icon(33, Items.BARRIER, "删除点位",
                                "mapedit delete " + view.argument() + " " + index + " " + fingerprint));
                    }
                }
                backToPoints(entries, view);
                return "查看点位";
            }
            default -> {
                int lastPage = Math.max(0, (map.points().size() - 1) / PAGE_SIZE);
                int indexPage = Math.min(view.pointsPage, lastPage);
                View current = view.withPointsPage(indexPage);
                entries.add(LobbyMenu.icon(4, Items.MAP, map.name(), "", "地图 ID · " + view.key,
                        LobbyMaps.boundary(map) == null ? "待选择范围" : "已登记范围"));
                entries.add(LobbyMenu.icon(3, Items.GOLDEN_HOE, "两点选范围", "mapedit boundary " + current.argument()));
                entries.add(LobbyMenu.icon(5, Items.FILLED_MAP, "复用范围", "page edit_range_copy " + current.argument()));
                for (int i = indexPage * PAGE_SIZE; i < Math.min((indexPage + 1) * PAGE_SIZE, map.points().size()); i++) {
                    var point = map.points().get(i);
                    int offset = i % PAGE_SIZE;
                    entries.add(pointIcon(10 + offset % 7 + 9 * (offset / 7), i, point,
                            "page edit_point " + current.argument() + " " + i + " " + point.hashCode()));
                }
                if (map.points().isEmpty()) entries.add(LobbyMenu.icon(22, Items.PAPER, "尚无点位", ""));
                if (indexPage > 0) arrow(entries, 45, "上一页", "edit_map", current.withPointsPage(indexPage - 1).argument());
                if (indexPage < lastPage) arrow(entries, 53, "下一页", "edit_map", current.withPointsPage(indexPage + 1).argument());
                entries.add(LobbyMenu.icon(47, Items.NAME_TAG, "修改地图名称", "mapedit rename " + current.argument()));
                entries.add(LobbyMenu.icon(48, Items.COMPARATOR, "修改模式与子模式",
                        "page edit_map_mode " + current.argument(), LobbyMenu.Mode.byId(map.mode()).name,
                        LobbyMenu.submodeName(map.submode()), "只影响默认模式，已有点位用途不变"));
                entries.add(LobbyMenu.icon(51, Items.ENDER_PEARL, "新增点位", "page edit_add " + current.argument()));
                if (LobbyMaps.canDelete(player)) {
                    entries.add(LobbyMenu.icon(52, Items.BARRIER, "删除地图", "mapedit delete " + current.argument()));
                }
                arrow(entries, 49, "返回地图编辑列表", "edit_maps", Integer.toString(view.mapsPage));
                return "编辑地图";
            }
        }
    }

    private static ShopDefinition.ShopEntry pointIcon(int slot, int index, LobbyMaps.Point point, String action) {
        return LobbyMenu.icon(slot, Items.COMPASS, (index + 1) + " · " + roleName(point.role()), action,
                "维度 · " + point.dimension(),
                String.format(Locale.ROOT, "坐标 · %.2f  %.2f  %.2f", point.x(), point.y(), point.z()),
                String.format(Locale.ROOT, "朝向 · %.1f / %.1f", point.yaw(), point.pitch()),
                MapPointRanges.describe(point));
    }

    private static void backToPoints(List<ShopDefinition.ShopEntry> entries, View view) {
        arrow(entries, 49, "返回点位列表", "edit_map", view.argument());
    }

    private static void arrow(List<ShopDefinition.ShopEntry> entries, int slot, String label, String page, String arg) {
        entries.add(LobbyMenu.icon(slot, Items.ARROW, label, "page " + page + " " + arg));
    }

    private static boolean toolAllowed(ServerPlayer player) {
        return player.isCreative() && MapWhitelist.canEdit(player) && LobbyMenu.idle(player.server);
    }

    static boolean useTool(ServerPlayer player, net.minecraft.world.item.ItemStack stack) {
        var data = stack.get(net.minecraft.core.component.DataComponents.CUSTOM_DATA);
        if (!stack.is(Items.PAPER) || data == null || !data.contains(TOOL_KEY)) return false;
        if (toolAllowed(player)) LobbyMenu.show(player, "edit_maps", "");
        else toolDenied(player);
        return true;
    }

    private static int toolDenied(ServerPlayer player) {
        return LobbyMaps.reply(player.createCommandSourceStack(), "仅限地图编辑白名单玩家在大厅的创造模式中使用此工具", 0);
    }

    private static int giveTool(ServerPlayer player) {
        if (!toolAllowed(player)) return toolDenied(player);
        var stack = new net.minecraft.world.item.ItemStack(Items.PAPER);
        stack.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME,
                net.minecraft.network.chat.Component.literal("地图编辑工具"));
        stack.set(net.minecraft.core.component.DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        var data = new net.minecraft.nbt.CompoundTag();
        data.putBoolean(TOOL_KEY, true);
        stack.set(net.minecraft.core.component.DataComponents.CUSTOM_DATA,
                net.minecraft.world.item.component.CustomData.of(data));
        if (!player.getInventory().contains(stack) && !player.getInventory().add(stack)) {
            return LobbyMaps.reply(player.createCommandSourceStack(), "背包已满，无法领取地图编辑工具", 0);
        }
        return 1;
    }

    static int click(ServerPlayer player, String action, String argument) {
        if (action.equals("tool")) return giveTool(player);
        if (!canEdit(player)) return denied(player);
        String[] parts = argument.split(" ");
        if (action.equals("newmap")) {
            var server = player.server;
            String key = "map_" + Long.toString(System.currentTimeMillis(), 36);
            String mode = LobbyMenu.mode(server).id;
            String submode = LobbyMenu.submode(server);
            if (HuntLobby.MODE.equals(submode)) return LobbyMaps.reply(player.createCommandSourceStack(),
                    "猎场由独立配置部署，无法通过挑战地图编辑器创建。", 0);
            try {
                if (!LobbyMaps.register(server, key, new LobbyMaps.MapEntry("新地图", mode, submode, java.util.List.of()))) {
                    return LobbyMaps.reply(player.createCommandSourceStack(), "创建地图失败，请确认大厅空闲", 0);
                }
            } catch (java.io.IOException error) {
                return LobbyMaps.reply(player.createCommandSourceStack(), "保存地图失败", 0);
            }
            int mapPage = parts.length > 1 ? number(parts[1], 0) : 0;
            return LobbyMenu.show(player, "edit_map", key + ":" + Math.max(0, mapPage) + ":0");
        }
        var view = parseView(parts[0]);
        var map = view == null ? null : LobbyMaps.all(player.server).get(view.key);
        if (map == null) return LobbyMaps.reply(player.createCommandSourceStack(), "找不到地图", 0);
        int changed;
        switch (action) {
            case "boundary" -> {
                return MapBoundaryTool.give(player, view.key());
            }
            case "copyrange" -> {
                if (parts.length != 2) return 0;
                var from = LobbyMaps.all(player.server).get(parts[1]);
                var range = from == null ? null : LobbyMaps.boundary(from);
                if (range == null) return 0;
                String target = MapBoundaryTool.save(player, view.key(), range);
                return target == null ? 0 : LobbyMenu.show(player, "edit_map", target + ":" + view.mapsPage() + ":0");
            }
            case "scope" -> {
                if (parts.length != 4) return 0;
                int index = number(parts[1], -1);
                var point = findPoint(map, index, integer(parts[2]));
                if (point == null || LobbyMaps.toggleScope(player, view.key(), index, point, parts[3]) == 0) return 0;
                var updated = LobbyMaps.all(player.server).get(view.key()).points().get(index);
                return LobbyMenu.show(player, "edit_scope", view.argument() + " " + index + " " + updated.hashCode());
            }
            case "rename" -> {
                return LobbyRename.openMap(player, view.key, map.name(), view.argument());
            }
            case "add" -> {
                if (parts.length != 2 || !LobbyMaps.roles(LobbyMenu.Mode.byId(map.mode())).contains(parts[1])) return 0;
                changed = LobbyMaps.addPoint(player, view.key, parts[1]);
            }
            case "setmode" -> {
                if (parts.length != 3) return 0;
                changed = LobbyMaps.changeMode(player, view.key, LobbyMenu.Mode.byId(parts[1]), parts[2]);
            }
            case "teleport" -> {
                if (parts.length != 3) return 0;
                var point = findPoint(map, number(parts[1], -1), integer(parts[2]));
                if (point == null) return LobbyMaps.reply(player.createCommandSourceStack(), "点位已变更，请返回列表刷新", 0);
                var level = point.level(player.server);
                if (level == null || point.y() < level.getMinBuildHeight() || point.y() >= level.getMaxBuildHeight()) {
                    return LobbyMaps.reply(player.createCommandSourceStack(), "点位维度或高度不可用", 0);
                }
                player.closeContainer();
                player.teleportTo(level, point.x(), point.y(), point.z(), point.yaw(), point.pitch());
                return 1;
            }
            case "delete" -> {
                if (!LobbyMaps.canDelete(player)) return denied(player);
                int index = -1;
                if (parts.length != 1) {
                    if (parts.length != 3) return 0;
                    index = number(parts[1], -1);
                    if (findPoint(map, index, integer(parts[2])) == null) {
                        return LobbyMaps.reply(player.createCommandSourceStack(), "点位已变更，请返回列表刷新", 0);
                    }
                }
                DELETIONS.put(player, new Deletion(UUID.randomUUID(), view, map, index, player.server.getTickCount() + 200));
                return LobbyMenu.show(player, "edit_delete", view.argument());
            }
            case "confirm" -> {
                Deletion pending = DELETIONS.remove(player);
                if (!LobbyMaps.canDelete(player) || pending == null || parts.length != 2 || !view.equals(pending.view)
                        || !pending.token.toString().equals(parts[1]) || player.server.getTickCount() >= pending.expiry) {
                    return LobbyMaps.reply(player.createCommandSourceStack(), "删除确认已失效", 0);
                }
                if (pending.index < 0) {
                    changed = LobbyMaps.removeMap(player, view.key, pending.map);
                    return changed == 0 ? 0 : LobbyMenu.show(player, "edit_maps", Integer.toString(view.mapsPage));
                }
                changed = LobbyMaps.removePoint(player, view.key, pending.index, pending.map.points().get(pending.index));
            }
            case "shape", "preview", "polygon" -> {
                if (parts.length != (action.equals("shape") ? 4 : 3)) return 0;
                int index = number(parts[1], -1);
                var point = findPoint(map, index, integer(parts[2]));
                if (point == null) return LobbyMaps.reply(player.createCommandSourceStack(), "点位已变更，请返回列表刷新", 0);
                if (action.equals("polygon")) return MapPolygonTool.give(player, view.key, index, point);
                if (action.equals("preview")) {
                    player.closeContainer();
                    return MapPointRanges.preview(player, point);
                }
                if (!java.util.Set.of("sphere", "box", "cylinder").contains(parts[3])) return 0;
                changed = MapPointRanges.set(player, view.key, index, point, new LobbyMaps.PointRange(parts[3], 7, 7, 7));
            }
            case "replace" -> {
                if (parts.length != 3) return 0;
                int index = number(parts[1], -1);
                var point = findPoint(map, index, integer(parts[2]));
                if (point == null) return LobbyMaps.reply(player.createCommandSourceStack(), "点位已变更，请返回列表刷新", 0);
                changed = LobbyMaps.replacePoint(player, view.key, index, point);
            }
            default -> { return 0; }
        }
        return changed == 0 ? 0 : LobbyMenu.show(player, "edit_map", view.argument());
    }

    static void forgetDelete(ServerPlayer player) {
        DELETIONS.remove(player);
    }

    private static LobbyMaps.Point findPoint(LobbyMaps.MapEntry map, int index, Integer fingerprint) {
        if (fingerprint == null || index < 0 || index >= map.points().size()) return null;
        var point = map.points().get(index);
        return point.hashCode() == fingerprint ? point : null;
    }

    private static View parseView(String argument) {
        String[] parts = argument.split(":");
        if (parts.length != 3 || !parts[0].matches("[a-z0-9_-]{1,32}")) return null;
        return new View(parts[0], Math.max(0, number(parts[1], 0)), Math.max(0, number(parts[2], 0)));
    }

    private static int number(String value, int fallback) {
        Integer parsed = integer(value);
        return parsed == null ? fallback : parsed;
    }

    private static Integer integer(String value) {
        try {
            return Integer.valueOf(value);
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static String roleName(String role) {
        return switch (role) {
            case "spawn_t" -> "T 出生点";
            case "spawn_ct" -> "CT 出生点";
            case "spawn" -> "出生点";
            case "site_a" -> "A 包点";
            case "site_b" -> "B 包点";
            case "lobby" -> "大厅";
            case "lobby_t" -> "T 大厅";
            case "lobby_ct" -> "CT 大厅";
            case "player" -> "玩家出生点";
            case "enemy" -> "敌人生成点";
            case "bot_patrol" -> "Bot 巡逻点";
            case "bot_route" -> "Bot 主路线点";
            case "bot_route_alt" -> "Bot 侧路线点";
            case "bot_cover" -> "Bot 掩体点";
            default -> role;
        };
    }
}
