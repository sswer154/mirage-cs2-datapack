package com.sandrone.cs2shop;

import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Items;

import static com.sandrone.cs2shop.LobbyMenu.*;

/** Metro Zero owns its map, roster and deployment. No challenge points, seats or client packets. */
final class HuntLobby {
    static final String MODE = "hunt";
    static final String KEY = "cs2hunt:metro_zero";
    static final String NAME = "0号封锁线";
    static final String MISSING = "猎场大厅暂不可用，请联系管理员";
    static final LobbyMaps.MapEntry MAP = new LobbyMaps.MapEntry(NAME, "pve", MODE, List.of());
    private static final List<String> SPECS = List.of("firepower", "medic", "cryo");
    private HuntLobby() {}

    static boolean selected(MinecraftServer server) {
        return mode(server) == Mode.PVE && MODE.equals(submode(server));
    }

    static boolean mapped(MinecraftServer server) {
        return selected(server) && KEY.equals(configuration(server).getString("map"));
    }

    static Map<String, LobbyMaps.MapEntry> choices(MinecraftServer server) {
        var options = new LinkedHashMap<>(RainportLobby.choices(server));
        options.put(KEY, MAP);
        return options;
    }

    // Optional server API. No reference to a foreign class in bytecode signatures.
    private static class Bridge {
        static final Method VIEW = find();
        private static Method find() {
            try {
                return Class.forName("com.sandrone.cs2pve.hunt.HuntCommands", false, HuntLobby.class.getClassLoader())
                        .getMethod("lobbyView", CommandSourceStack.class);
            } catch (ReflectiveOperationException | LinkageError missing) {
                return null;
            }
        }
    }

    static boolean occupied(ServerPlayer player) {
        if (player.getTags().contains("cs2_hunt_member") || player.getPersistentData().contains("cs2hunt:entry_inventory"))
            return true;
        var dispatcher = player.server.getCommands().getDispatcher();
        var root = dispatcher.getRoot().getChild("cs2hunt");
        if (root == null) return false;
        if (root.getChild("seat_free") == null) return view(player.server).member(player.getUUID()) != null;
        try {
            return dispatcher.execute("cs2hunt seat_free",
                    player.createCommandSourceStack().withPermission(2).withSuppressedOutput()) != 1;
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException unavailable) {
            return true;
        }
    }

    static View view(MinecraftServer server) {
        if (server.getCommands().getDispatcher().getRoot().getChild("cs2hunt") != null && Bridge.VIEW != null) {
            try {
                return new View((CompoundTag) Bridge.VIEW.invoke(null, server.createCommandSourceStack()));
            } catch (ReflectiveOperationException | LinkageError | ClassCastException failure) {
                Cs2Shop.LOGGER.warn("读取猎场状态失败", failure);
            }
        }
        return new View(new CompoundTag());
    }

    record View(CompoundTag data) {
        boolean active() { return data.getBoolean("active"); }
        boolean other() { return data.getBoolean("other"); }
        String difficulty(String fallback) {
            return data.contains("difficulty") ? data.getString("difficulty") : fallback;
        }
        List<CompoundTag> members() {
            return data.getList("members", Tag.TAG_COMPOUND).stream().map(CompoundTag.class::cast).toList();
        }
        CompoundTag member(UUID id) {
            return members().stream().filter(m -> m.getUUID("id").equals(id)).findFirst().orElse(null);
        }
        boolean locked() { return active() || other() || !members().isEmpty(); }
        String problem() {
            if (data.isEmpty()) return MISSING;
            if (other()) return "其他猎场队伍正在使用猎场，请稍候";
            if (active()) return "猎场进行中 · 本局无法中途加入";
            if (!data.getBoolean("loaded")) return "猎场地图暂不可用，请联系管理员";
            if (!data.getBoolean("bound")) return "地图尚未绑定，请联系管理员部署";
            return "";
        }
        String status() {
            String issue = problem();
            if (!issue.isEmpty()) return issue;
            var party = members();
            if (party.isEmpty()) return "等待加入队伍";
            long ready = party.stream().filter(m -> m.getBoolean("ready")).count();
            return ready == party.size() ? "全员已准备 · 可以出发" : "已准备 " + ready + "/" + party.size();
        }
    }

    static String[] difficultyDesc(String level) {
        return switch (level) {
            case "hard" -> new String[]{"敌人生命 ×1.35 · 伤害 ×1.25", "团灭可重试 2 次 · 计分 ×1.35"};
            case "hell" -> new String[]{"敌人生命 ×1.75 · 伤害 ×1.55", "团灭可重试 1 次 · 计分 ×1.75", "部分预警隐藏 · 首领追加招式"};
            default -> new String[]{"基础生命与伤害", "团灭可不限次重试 · 计分 ×1"};
        };
    }

    static void render(ServerPlayer viewer, boolean team, List<ShopDefinition.ShopEntry> entries) {
        var server = viewer.server;
        var v = view(server);
        var me = v.member(viewer.getUUID());
        var party = v.members();
        String diff = v.difficulty(challengeDifficulty(server));
        boolean mapped = mapped(server);
        boolean available = mapped && v.problem().isEmpty() && idle(server);
        String status = !mapped ? "请先选择地图" : !idle(server) ? "其他比赛进行中" : v.status();
        entries.add(icon(4, Items.COMPASS, "僵尸猎场 · " + party.size() + "/4 人 · " + difficultyName(diff),
                team ? "hunt team" : "hunt home", status, "点击刷新"));
        if (team) {
            entries.add(icon(2, Items.LIME_BANNER, me != null ? "已加入猎场" : "加入猎场",
                    me == null && available ? "hunt join " + diff : ""));
            entries.add(icon(6, Items.BARRIER, "离开队伍", me != null && !v.active() ? "hunt leave" : "",
                    v.active() ? "局内退出使用 /cs2hunt leave" : "退队后清除本人的专精与准备状态"));
            for (int i = 0; i < party.size(); i++) {
                var m = party.get(i);
                var p = server.getPlayerList().getPlayer(m.getUUID("id"));
                if (p == null) continue;
                entries.add(head(19 + 2 * i, p, p.getScoreboardName(), "", v.data.getString(m.getString("spec")),
                        v.active() ? "战斗中" : m.getBoolean("ready") ? "已准备" : "未准备"));
            }
            entries.add(icon(40, Items.BOOK, "出发流程", "", "回到首页选择狂热专精并准备", "全员准备后由队员或管理员出发"));
            return;
        }
        entries.add(head(10, viewer, "我的战绩", "history", "查看个人战绩"));
        entries.add(icon(49, Items.ARROW, "返回推进战役", "page " + PveCatalog.STORY));
        entries.add(icon(22, Items.WRITABLE_BOOK, "猎场指南", "", "1–4 人 · 五幕 · 双首领", "选图 → 组队 → 专精 → 准备 → 出发",
                "首人入队后锁定难度，清空小队可重选", "进图后按集结提示确认 · /cs2hunt ready"));
        entries.add(icon(12, Mode.PVE.icon(), "合作 PvE", "page modes", "僵尸猎场"));
        entries.add(icon(14, Items.RAIL, mapped ? NAME : "选择地图", "page " + PveCatalog.STORY, "点击选择地图"));
        entries.add(icon(16, Items.PLAYER_HEAD, "队伍 · " + party.size() + "/4 人", "page team", "查看队员、专精和准备状态"));
        entries.add(icon(28, difficultyIcon(diff), "猎场难度 · " + difficultyName(diff), "page difficulty",
                v.locked() ? "组队期间已锁定" : "普通 / 困难 / 地狱"));
        entries.add(icon(30, me == null ? Items.LIME_BANNER : Items.BARRIER,
                me == null ? "加入猎场" : "离开队伍", me == null ? available ? "hunt join " + diff : ""
                        : !v.active() ? "hunt leave" : ""));
        boolean ready = me != null && me.getBoolean("ready");
        entries.add(icon(32, !available || me == null ? Items.GRAY_WOOL : ready ? Items.LIME_WOOL : Items.RED_WOOL,
                ready ? "已准备 · 点击取消" : "准备出发", available && me != null ? "hunt ready" : "",
                me == null ? "请先加入队伍" : "全员准备后右键或点击右侧出发"));
        entries.add(icon(34, Items.MINECART, "出发", available && (me != null || viewer.hasPermissions(2)) ? "hunt start" : "",
                "全员准备后，任一队员均可发起"));
        if (!v.other() && !v.data.isEmpty()) for (int i = 0; i < SPECS.size(); i++) {
            String spec = SPECS.get(i);
            var item = switch (i) { case 0 -> Items.BLAZE_POWDER; case 1 -> Items.GOLDEN_APPLE; default -> Items.BLUE_ICE; };
            entries.add(modeIcon(38 + i * 2, item, me != null && spec.equals(me.getString("spec")),
                    v.data.getString(spec), available && me != null ? "hunt spec " + spec : "",
                    v.data.getString(spec + "_info"), me == null ? "加入后选择狂热专精" : "切换专精需重新准备"));
        }
    }

    private static boolean safeMenu(ServerPlayer p) {
        return p.containerMenu.getCarried().isEmpty() && p.inventoryMenu.getCarried().isEmpty()
                && (p.containerMenu == p.inventoryMenu
                || p.containerMenu instanceof ShopMenu shop && shop.displays(LobbyMaps.id("lobby/menu")));
    }

    static int click(ServerPlayer p, String action, String arg) {
        var src = p.createCommandSourceStack();
        var server = p.server;
        if (!selected(server)) return LobbyMaps.reply(src, "模式已变更，请重新打开大厅。", 0);
        if ("home".equals(action) || "team".equals(action)) return show(p, action);
        var v = view(server);
        var me = v.member(p.getUUID());
        if ("leave".equals(action)) {
            if (me == null || v.active()) return 0;
            int result = executeLobbyCommand(src, "cs2hunt leave");
            open(p);
            return result;
        }
        if (!mapped(server)) return LobbyMaps.reply(src, "请先选择 0号封锁线。", 0);
        String conflict = PveCatalog.blocked(p, MODE);
        if (conflict != null) return LobbyMaps.reply(src, conflict, 0);
        if (!idle(server) || RainportLobby.active(server))
            return LobbyMaps.reply(src, "请先退出其他对局或小队。", 0);
        if (!v.problem().isEmpty()) return LobbyMaps.reply(src, v.problem(), 0);
        if ("start".equals(action)) return startHunt(src);
        String command;
        if ("join".equals(action)) {
            if (p.isSpectator()) return LobbyMaps.reply(src, "请先退出观战。", 0);
            if (me != null || !CHALLENGE_DIFFICULTIES.contains(arg)
                    || !v.difficulty(challengeDifficulty(server)).equals(arg))
                return LobbyMaps.reply(src, "队伍或难度已变化，请刷新大厅。", 0);
            if (v.members().size() >= 4) return LobbyMaps.reply(src, "猎场小队已满（4/4）。", 0);
            if (!safeMenu(p)) return LobbyMaps.reply(src, "请清空鼠标并关闭外部容器。", 0);
            discardSelection(p);
            if (p.containerMenu != p.inventoryMenu) p.closeContainer();
            if (!mapped(server) || !idle(server) || !v.equals(view(server)))
                return LobbyMaps.reply(src, "队伍或地图已变更，请重新确认。", 0);
            command = "cs2hunt enlist " + arg;
        } else if (me != null && "spec".equals(action) && SPECS.contains(arg)) {
            command = "cs2hunt spec " + arg;
        } else if (me != null && "ready".equals(action)) {
            command = "cs2hunt prepare";
        } else return 0;
        int result = executeLobbyCommand(src, command);
        open(p);
        return result;
    }

    static int startHunt(CommandSourceStack src) {
        var server = src.getServer();
        if (!mapped(server) || !idle(server) || RainportLobby.active(server))
            return LobbyMaps.reply(src, "请先结束其他对局并选择 0号封锁线。", 0);
        var v = view(server);
        if (!v.problem().isEmpty()) return LobbyMaps.reply(src, v.problem(), 0);
        if (!src.hasPermission(2) && (!(src.getEntity() instanceof ServerPlayer p) || v.member(p.getUUID()) == null))
            return LobbyMaps.reply(src, "只有队员或管理员可发起本局。", 0);
        var party = v.members();
        if (party.isEmpty()) return LobbyMaps.reply(src, "请先加入猎场队伍。", 0);
        var squad = new java.util.ArrayList<ServerPlayer>();
        for (var member : party) {
            var p = server.getPlayerList().getPlayer(member.getUUID("id"));
            if (p == null) return LobbyMaps.reply(src, "有队员离线，请重新检查队伍。", 0);
            if (!member.getBoolean("ready")) return LobbyMaps.reply(src, p.getScoreboardName() + " 尚未准备。", 0);
            if (!p.isAlive() || p.isSpectator())
                return LobbyMaps.reply(src, p.getScoreboardName() + " 请先复活并退出观战。", 0);
            if (RaidSeat.active(p) || RainportLobby.ownsInventory(p) || !safeMenu(p))
                return LobbyMaps.reply(src, p.getScoreboardName() + " 请先退出其他对局，清空鼠标并关闭外部容器。", 0);
            squad.add(p);
        }
        // Recheck after synchronous close callbacks. Do not start a different roster or stale selection.
        for (var p : squad) {
            discardSelection(p);
            if (p.containerMenu != p.inventoryMenu) p.closeContainer();
        }
        if (!mapped(server) || !idle(server) || !v.equals(view(server)))
            return LobbyMaps.reply(src, "队伍或地图已变更，请重新确认。", 0);
        int result = executeLobbyCommand(src, "cs2hunt start");
        if (result > 0 && src.getEntity() instanceof ServerPlayer owner
                && owner.containerMenu instanceof ShopMenu menu && menu.displays(LobbyMaps.id("lobby/menu")))
            owner.closeContainer();
        return result;
    }
}
