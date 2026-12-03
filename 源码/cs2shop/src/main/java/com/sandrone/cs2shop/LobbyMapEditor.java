package com.sandrone.cs2shop;

import java.util.List;
import java.util.Locale;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Items;

final class LobbyMapEditor {
    private static final int PAGE_SIZE = 28;

    private LobbyMapEditor() {}

    private record View(String key, int mapsPage, int pointsPage) {
        String argument() { return key + ":" + mapsPage + ":" + pointsPage; }
        View withPointsPage(int page) { return new View(key, mapsPage, page); }
    }

    static boolean canEdit(ServerPlayer player) {
        return player.hasPermissions(2) && LobbyMenu.idle(player.server);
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
                }
                backToPoints(entries, view);
                return "查看点位";
            }
            default -> {
                int lastPage = Math.max(0, (map.points().size() - 1) / PAGE_SIZE);
                int indexPage = Math.min(view.pointsPage, lastPage);
                View current = view.withPointsPage(indexPage);
                entries.add(LobbyMenu.icon(4, Items.MAP, map.name(), "", "地图 ID · " + view.key));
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
                entries.add(LobbyMenu.icon(51, Items.ENDER_PEARL, "新增点位", "page edit_add " + current.argument()));
                arrow(entries, 49, "返回地图编辑列表", "edit_maps", Integer.toString(view.mapsPage));
                return "编辑地图";
            }
        }
    }

    private static ShopDefinition.ShopEntry pointIcon(int slot, int index, LobbyMaps.Point point, String action) {
        return LobbyMenu.icon(slot, Items.COMPASS, (index + 1) + " · " + roleName(point.role()), action,
                "维度 · " + point.dimension(),
                String.format(Locale.ROOT, "坐标 · %.2f  %.2f  %.2f", point.x(), point.y(), point.z()),
                String.format(Locale.ROOT, "朝向 · %.1f / %.1f", point.yaw(), point.pitch()));
    }

    private static void backToPoints(List<ShopDefinition.ShopEntry> entries, View view) {
        arrow(entries, 49, "返回点位列表", "edit_map", view.argument());
    }

    private static void arrow(List<ShopDefinition.ShopEntry> entries, int slot, String label, String page, String arg) {
        entries.add(LobbyMenu.icon(slot, Items.ARROW, label, "page " + page + " " + arg));
    }

    static int click(ServerPlayer player, String action, String argument) {
        if (!canEdit(player)) return denied(player);
        String[] parts = argument.split(" ");
        var view = parseView(parts[0]);
        var map = view == null ? null : LobbyMaps.all(player.server).get(view.key);
        if (map == null) return LobbyMaps.reply(player.createCommandSourceStack(), "找不到地图", 0);
        int changed;
        switch (action) {
            case "rename" -> {
                return LobbyRename.openMap(player, view.key, map.name(), view.argument());
            }
            case "add" -> {
                if (parts.length != 2 || !LobbyMaps.roles(LobbyMenu.Mode.byId(map.mode())).contains(parts[1])) return 0;
                changed = LobbyMaps.addPoint(player, view.key, parts[1]);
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
            default -> role;
        };
    }
}
