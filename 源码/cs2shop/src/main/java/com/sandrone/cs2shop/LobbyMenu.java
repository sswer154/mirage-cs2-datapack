package com.sandrone.cs2shop;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.world.scores.ScoreHolder;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

final class LobbyMenu {
    private static final net.minecraft.resources.ResourceLocation STORAGE = LobbyMaps.id("lobby");
    private static final net.minecraft.resources.ResourceLocation PAGE = LobbyMaps.id("lobby/menu");
    private static final Map<MinecraftServer, Map<UUID, Seat>> SEATS = new WeakHashMap<>();
    private static final Map<MinecraftServer, Integer> LAST_READY_NOTICE = new WeakHashMap<>();
    private static final int READY_NOTICE_COOLDOWN_TICKS = 60;
    private static final int ROWS = 6;
    private static final String TRAINING = "training";

    enum Mode {
        BOMB("bomb", "爆破", Items.TNT, "攻防、安包与拆包", "function cs2:match/start", "standard", TRAINING),
        TEAM_DM("team_dm", "团队死斗", Items.PLAYER_HEAD, "双方争夺击杀分数", "cs2dm start_team", "standard", "infinite_he"),
        SOLO_DM("solo_dm", "个人死斗", Items.SKELETON_SKULL, "各自争夺击杀分数", "cs2dm start", "standard"),
        PVE("pve", "合作 PvE", Items.ZOMBIE_HEAD, "合作挑战敌人波次", "cs2challenge start", "standard", "expedition");

        final String id;
        final String name;
        final Item icon;
        final String description;
        final String start;
        final List<String> submodes;

        Mode(String id, String name, Item icon, String description, String start, String... submodes) {
            this.id = id;
            this.name = name;
            this.icon = icon;
            this.description = description;
            this.start = start;
            this.submodes = List.of(submodes);
        }

        static Mode byId(String id) {
            return Arrays.stream(values()).filter(mode -> mode.id.equals(id)).findFirst().orElse(null);
        }

        boolean hasSides() {
            return this == BOMB || this == TEAM_DM;
        }

        boolean deathmatch() {
            return this == TEAM_DM || this == SOLO_DM;
        }
    }

    private record Seat(int side, boolean ready) {}

    private LobbyMenu() {}

    static int state(MinecraftServer server) {
        var objective = server.getScoreboard().getObjective("cs2_state");
        if (objective == null) return 0;
        var value = server.getScoreboard().getPlayerScoreInfo(ScoreHolder.forNameOnly("#state"), objective);
        return value == null ? 0 : value.value();
    }

    static boolean idle(MinecraftServer server) {
        int state = state(server);
        return state == 0 || state == 7;
    }

    static CompoundTag configuration(MinecraftServer server) {
        return server.getCommandStorage().get(STORAGE);
    }

    static void save(MinecraftServer server, CompoundTag tag) {
        server.getCommandStorage().set(STORAGE, tag);
    }

    static Mode mode(MinecraftServer server) {
        Mode mode = Mode.byId(configuration(server).getString("mode"));
        return mode == null ? Mode.BOMB : mode;
    }

    static String submode(MinecraftServer server) {
        var selected = configuration(server).getString("submode");
        return mode(server).submodes.contains(selected) ? selected : "standard";
    }

    static String submodeName(String id) {
        return switch (id) {
            case "expedition" -> "地图探索";
            case TRAINING -> "训练";
            case "infinite_he" -> "无限高爆手雷";
            default -> "标准";
        };
    }

    static boolean mapMatches(LobbyMaps.MapEntry map, Mode mode, String selected) {
        return map.mode().equals(mode.id) && (map.submode().equals(selected)
                || mode == Mode.BOMB && selected.equals(TRAINING) && map.submode().equals("standard"));
    }

    private static Map<UUID, Seat> seats(MinecraftServer server) {
        return SEATS.computeIfAbsent(server, key -> new HashMap<>());
    }

    private static int side(ServerPlayer player) {
        String team = teamName(player);
        if ("cs2_cast".equals(team)) return 0;
        var server = player.server;
        int phase = state(server);
        var mode = mode(server);
        if (phase == 8) {
            if (score(player, "cs2_dm") != 1) return 0;
            int color = deathmatchColor(team);
            return color == 0 ? 1 : color;
        }
        if (phase == 9) return score(player, "cs2_pve") == 1 ? 1 : 0;
        if (!idle(server) || mode == Mode.BOMB) {
            if (!idle(server) && score(player, "cs2_inmatch") != 1) return score(player, "cs2_queued_team");
            return switch (team) {
                case "cs2_t" -> 1;
                case "cs2_ct" -> 2;
                default -> 0;
            };
        }
        if (mode.deathmatch()) return deathmatchColor(team);
        var seat = seats(server).get(player.getUUID());
        return seat == null ? 0 : seat.side;
    }

    private static String teamName(ServerPlayer player) {
        return player.getTeam() == null ? "" : player.getTeam().getName();
    }

    private static int deathmatchColor(String team) {
        if (team.equals("cs2dm_lobby_t") || team.startsWith("cs2dm_t_")) return 1;
        if (team.equals("cs2dm_lobby_ct") || team.startsWith("cs2dm_ct_")) return 2;
        return 0;
    }

    private static boolean ready(ServerPlayer player) {
        var seat = seats(player.server).get(player.getUUID());
        return seat != null && seat.ready && seat.side == side(player) && seat.side > 0;
    }

    private static List<ServerPlayer> participants(MinecraftServer server) {
        return server.getPlayerList().getPlayers().stream().filter(player -> side(player) > 0)
                .sorted(Comparator.comparingInt(LobbyMenu::side).thenComparing(ServerPlayer::getScoreboardName,
                        String.CASE_INSENSITIVE_ORDER)).toList();
    }

    static void startFromMenu(ServerPlayer viewer) {
        if (viewer.hasPermissions(2)) start(viewer.createCommandSourceStack());
    }

    static int open(ServerPlayer viewer) {
        return page(viewer, "home", "");
    }

    static boolean isPage(net.minecraft.resources.ResourceLocation id) {
        return PAGE.equals(id);
    }

    private static int page(ServerPlayer viewer, String name, String argument) {
        if (!name.equals("edit_delete")) LobbyMapEditor.forgetDelete(viewer);
        var server = viewer.server;
        if (!List.of("rules", "presets", "structure", "timing", "economy", "equipment", "combat").contains(name)) {
            LobbyRules.flushPendingReset(server);
        }
        var mode = mode(server);
        var maps = LobbyMaps.all(server);
        String mapKey = configuration(server).getString("map");
        var currentMap = maps.get(mapKey);
        List<ShopDefinition.ShopEntry> entries = new ArrayList<>();
        String title = "大厅";
        switch (name) {
            case "modes" -> {
                title = "选择模式";
                entries.add(icon(4, mode.icon, "当前模式 · " + mode.name, "page submodes", "子模式 · " + submodeName(submode(server))));
                int slot = 19;
                for (Mode choice : Mode.values()) {
                    entries.add(modeIcon(slot, choice.icon, mode == choice, choice.name,
                            "mode " + choice.id, choice.description, "子模式 · " + choice.submodes.stream()
                                    .map(LobbyMenu::submodeName).reduce((a, b) -> a + " / " + b).orElse("标准")));
                    slot += 2;
                }
            }
            case "submodes" -> {
                title = "选择子模式";
                entries.add(icon(4, mode.icon, "当前模式 · " + mode.name, "", "子模式 · " + submodeName(submode(server))));
                int slot = 20;
                for (String choice : mode.submodes) {
                    Item choiceIcon = TRAINING.equals(choice) ? Items.TARGET : mode.icon;
                    entries.add(modeIcon(slot, choiceIcon, submode(server).equals(choice),
                            submodeName(choice), "submode " + choice,
                            TRAINING.equals(choice) ? "可单边开局，提供训练商店和训练工具" : ""));
                    slot += 4;
                }
            }
            case "maps", "edit_maps" -> {
                boolean editing = name.equals("edit_maps");
                if (editing && !LobbyMapEditor.canEdit(viewer)) return LobbyMapEditor.denied(viewer);
                title = editing ? "选择要编辑的地图" : "选择地图";
                entries.add(icon(4, Items.MAP, "当前地图 · " + (currentMap == null ? "未选择" : currentMap.name()), "",
                        mode.name + " · " + submodeName(submode(server))));
                String selected = submode(server);
                var filtered = maps.entrySet().stream().filter(entry -> mapMatches(entry.getValue(), mode, selected))
                        .sorted(Map.Entry.comparingByKey()).toList();
                int page = pageIndex(argument, filtered.size(), 28);
                int start = page * 28;
                for (int i = start; i < Math.min(start + 28, filtered.size()); ++i) {
                    var entry = filtered.get(i);
                    var map = entry.getValue();
                    String issue = LobbyMaps.issue(server, map);
                    boolean chosen = mapKey.equals(entry.getKey());
                    var item = icon(innerSlot(i - start), Items.MAP,
                            map.name(), editing ? "page edit_map " + entry.getKey() + ":" + page + ":0"
                                    : "map " + entry.getKey(), mode.name + " · " + submodeName(map.submode()),
                            "点位 · " + map.points().size(), issue.isEmpty() ? "可用" : issue);
                    if (chosen) item.display().set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
                    entries.add(item);
                }
                if (filtered.isEmpty()) entries.add(icon(22, Items.BARRIER, "此模式没有已登记地图", "", "管理员可用 /cs2map add 登记"));
                arrows(entries, name, page, filtered.size(), 28);
                if (editing) {
                    entries.add(icon(49, Items.ARROW, "返回地图列表", "page maps " + page));
                    entries.add(icon(50, Items.EMERALD, "新增地图", "mapedit newmap " + page,
                            "自动生成 ID · 模式取当前大厅选择"));
                }
                else if (LobbyMapEditor.canEdit(viewer)) {
                    entries.add(icon(50, Items.WRITABLE_BOOK, "编辑地图", "page edit_maps " + page));
                }
            }
            case "edit_map", "edit_point", "edit_add", "edit_map_mode", "edit_map_submode", "edit_delete" -> {
                if (!LobbyMapEditor.canEdit(viewer)) return LobbyMapEditor.denied(viewer);
                title = LobbyMapEditor.render(viewer, name, argument, entries);
            }
            case "team" -> {
                title = "队伍";
                boolean showColors = mode.hasSides() || mode == Mode.SOLO_DM;
                entries.add(icon(2, Items.RED_WOOL, showColors ? "加入 T" : "加入队伍", "team 1"));
                if (showColors) entries.add(icon(6, Items.BLUE_WOOL, "加入 CT", "team 2"));
                entries.add(icon(4, Items.BARRIER, "离开队伍", "team 0"));
                var roster = participants(server);
                var t = roster.stream().filter(player -> side(player) == 1).toList();
                var ct = roster.stream().filter(player -> side(player) == 2).toList();
                var bots = LobbyBots.list(server);
                int tBots = (int) bots.stream().filter(bot -> bot.side() == 1).count();
                int ctBots = bots.size() - tBots;
                int pages = Math.max(1, Math.max((t.size() + tBots + 15) / 16, (ct.size() + ctBots + 15) / 16));
                int page = Math.min(pages - 1, Math.max(0, rawPage(argument)));
                teamColumn(entries, t, bots, mode, 1, page);
                teamColumn(entries, ct, bots, mode, 2, page);
                entries.add(icon(47, Items.CARVED_PUMPKIN, "添加 T Bot", "bot add 1", "加入 T 阵营 · 点击添加"));
                entries.add(icon(51, Items.CARVED_PUMPKIN, "添加 CT Bot", "bot add 2", "加入 CT 阵营 · 点击添加"));
                if (!bots.isEmpty()) entries.add(icon(52, Items.COMPARATOR, "Bot 全局难度", "page bot_global",
                        LobbyBots.difficultyName(LobbyBots.globalDifficulty(server))));
                arrows(entries, "team", page, pages * 16, 16);
            }
            case "bot_global", "bot_detail" -> {
                boolean global = name.equals("bot_global");
                var bot = LobbyBots.list(server).stream().filter(entry -> entry.id().toString().equals(argument))
                        .findFirst().orElse(null);
                if (!global && bot == null) return page(viewer, "team", "");
                if (global && LobbyBots.list(server).isEmpty()) return page(viewer, "team", "");
                int selected = global ? LobbyBots.globalDifficulty(server) : bot.difficulty();
                for (int value = 1; value <= 4; value++) {
                    var choice = LobbyBots.difficultyName(value);
                    entries.add(icon(18 + value * 2, value == selected ? Items.LIME_WOOL : Items.GRAY_WOOL,
                            choice, global ? "bot global " + value : "bot difficulty " + argument + " " + value,
                            value == selected ? "当前选项" : "点击选择", "下次生成时生效"));
                }
                if (!global) {
                    entries.add(icon(31, Items.COMPARATOR, "跟随全局", "bot difficulty " + argument + " 0",
                            "全局当前为 " + LobbyBots.difficultyName(LobbyBots.globalDifficulty(server)),
                            selected == 0 ? "当前选项" : "点击选择"));
                    entries.add(icon(53, Items.BARRIER, "移除 " + bot.name(), "bot remove " + argument));
                    entries.add(icon(4, Items.PLAYER_HEAD, bot.name(), ""));
                }
            }
            case "rules", "presets", "structure", "timing", "economy", "equipment", "combat" -> {
                title = LobbyRules.render(viewer, name, entries);
            }
            default -> {
                entries.add(head(10, viewer, "我的战绩", "history", sideName(viewer), rosterStatus(viewer)));
                entries.add(icon(12, mode.icon, mode.name, "page modes", submodeName(submode(server)),
                        "已加入 · " + (participants(server).size() + LobbyBots.list(server).size()) + " 人"));
                entries.add(icon(14, Items.MAP, currentMap == null ? "选择地图" : currentMap.name(), "page maps",
                        mode.name + " · " + submodeName(submode(server)), idle(server) ? "等待开赛" : "比赛进行中"));
                entries.add(icon(16, Items.PLAYER_HEAD, "队伍", "page team", sideName(viewer)));
                entries.add(icon(30, Items.BOOK, "规则", "page rules", LobbyRules.name(server)));
                int side = side(viewer);
                boolean ready = ready(viewer);
                if (!idle(server)) {
                    entries.add(icon(32, Items.GRAY_WOOL, rosterStatus(viewer), ""));
                    break;
                }
                entries.add(icon(32, side == 0 ? Items.GRAY_WOOL : ready ? Items.LIME_WOOL : Items.RED_WOOL,
                        ready ? "已准备" : "未准备", "ready",
                        side == 0 ? "请先加入队伍" : ready ? "左键取消准备" : "左键准备",
                        viewer.hasPermissions(2) ? "右键开赛 · 所有参赛者须准备" : "等管理员开赛"));
            }
        }
        if (!name.equals("home") && !name.startsWith("edit_")) entries.add(icon(49, Items.ARROW, "返回", "page "
                + (List.of("presets", "structure", "timing", "economy", "combat", "equipment").contains(name) ? "rules"
                        : name.equals("submodes") ? "modes" : name.startsWith("bot_") ? "team" : "home")));
        // 统一标题为「大厅」，翻页时复用同一容器，避免重开界面把鼠标拉回中心。
        var def = new ShopDefinition(PAGE, "大厅", ROWS, -1, entries);
        if (viewer.containerMenu instanceof ShopMenu menu && menu.displays(PAGE)) {
            menu.switchTo(def);
            return 1;
        }
        return ShopCommand.open(viewer, def);
    }

    /** 每个阵营一列：T 在第 3 列、CT 在第 7 列，从第二行往下排，人不满时 Bot 补在后面。 */
    private static void teamColumn(List<ShopDefinition.ShopEntry> entries, List<ServerPlayer> players,
                                   List<LobbyBots.Entry> bots, Mode mode, int side, int page) {
        int[] slots = new int[16];
        int base = side == 1 ? 0 : 5;
        for (int row = 0; row < 4; row++) {
            for (int col = 0; col < 4; col++) slots[row * 4 + col] = 9 + row * 9 + base + col;
        }
        int start = page * slots.length;
        String label = (mode == Mode.SOLO_DM ? "外观 · " : "阵营 · ") + (side == 1 ? "T" : "CT");
        for (int i = 0; i < slots.length; i++) {
            int index = start + i;
            if (index < players.size()) {
                var player = players.get(index);
                entries.add(head(slots[i], player, player.getScoreboardName(),
                        "history " + player.getScoreboardName(), sideName(player), rosterStatus(player)));
                continue;
            }
            int botIndex = index - players.size();
            var sideBots = bots.stream().filter(bot -> bot.side() == side).toList();
            if (botIndex >= sideBots.size()) continue;
            var bot = sideBots.get(botIndex);
            entries.add(icon(slots[i], Items.PLAYER_HEAD, bot.name(), "page bot_detail " + bot.id(),
                    label, "Bot · " + LobbyBots.difficultyName(bot.difficulty()), "点击查看设置"));
        }
    }

    private static void roster(List<ShopDefinition.ShopEntry> entries, List<ServerPlayer> players,
                               int page, int count, int firstColumn, int columns) {
        for (int i = 0; i < count && page * count + i < players.size(); ++i) {
            var player = players.get(page * count + i);
            entries.add(head((1 + i / columns) * 9 + firstColumn + i % columns, player, player.getScoreboardName(),
                    "history " + player.getScoreboardName(), sideName(player), rosterStatus(player)));
        }
    }

    private static String sideName(ServerPlayer player) {
        int side = side(player);
        if (side != 0) {
            var mode = mode(player.server);
            if (mode == Mode.SOLO_DM) return side == 1 ? "外观 · T" : "外观 · CT";
            return mode.hasSides() ? side == 1 ? "阵营 · T" : "阵营 · CT" : "已加入队伍";
        }
        return player.getTeam() != null && player.getTeam().getName().equals("cs2_cast") ? "身份 · 解说" : "身份 · 观战";
    }

    private static String rosterStatus(ServerPlayer player) {
        int phase = state(player.server);
        if (idle(player.server)) return ready(player) ? "已准备" : side(player) > 0 ? "未准备" : sideName(player);
        String objective = switch (phase) {
            case 8 -> "cs2_dm";
            case 9 -> "cs2_pve";
            default -> "cs2_inmatch";
        };
        if (score(player, objective) == 1) return "正在比赛";
        if (score(player, "cs2_queued_team") > 0) return "排队中 · 加入下一回合";
        return sideName(player);
    }

    private static int score(ServerPlayer player, String objective) {
        var board = player.getScoreboard();
        var target = board.getObjective(objective);
        var value = target == null ? null : board.getPlayerScoreInfo(player, target);
        return value == null ? 0 : value.value();
    }

    private static int innerSlot(int index) {
        return 10 + index / 7 * 9 + index % 7;
    }

    private static int rawPage(String arg) {
        try {
            return Math.max(0, Integer.parseInt(arg));
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    private static int pageIndex(String arg, int size, int count) {
        return Math.min(rawPage(arg), Math.max(0, (size - 1) / count));
    }

    private static void arrows(List<ShopDefinition.ShopEntry> entries, String page, int index, int size, int count) {
        if (index > 0) entries.add(icon(45, Items.ARROW, "上一页", "page " + page + " " + (index - 1)));
        if ((index + 1) * count < size) entries.add(icon(53, Items.ARROW, "下一页", "page " + page + " " + (index + 1)));
    }

    static ShopDefinition.ShopEntry icon(int slot, Item item, String name, String action, String... lore) {
        return entry(slot, new ItemStack(item), name, action, lore);
    }

    private static ShopDefinition.ShopEntry modeIcon(int slot, Item item, boolean selected, String name, String action, String... lore) {
        var stack = new ItemStack(item);
        var result = entry(slot, stack, name, action, lore);
        if (selected) {
            stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
            stack.set(DataComponents.CUSTOM_NAME, Component.literal(name).withStyle(ChatFormatting.GREEN));
        }
        return result;
    }

    private static ShopDefinition.ShopEntry head(int slot, ServerPlayer player, String name, String action, String... lore) {
        var head = new ItemStack(Items.PLAYER_HEAD);
        head.set(DataComponents.PROFILE, new ResolvableProfile(player.getGameProfile()));
        return entry(slot, head, name, action, lore);
    }

    private static ShopDefinition.ShopEntry entry(int slot, ItemStack item, String name, String action, String... lore) {
        ChatFormatting color = item.is(Items.LIME_WOOL) ? ChatFormatting.GREEN
                : item.is(Items.RED_WOOL) && action.equals("ready") ? ChatFormatting.RED
                : item.is(Items.GRAY_WOOL) ? ChatFormatting.GRAY : ChatFormatting.WHITE;
        item.set(DataComponents.CUSTOM_NAME, Component.literal(name).withStyle(color));
        item.set(DataComponents.LORE, new ItemLore(Arrays.stream(lore)
                .<Component>map(line -> Component.literal(line).withStyle(ChatFormatting.GRAY)).toList()));
        return new ShopDefinition.ShopEntry(slot, item, action.isEmpty() ? List.of() : List.of("cs2lobby click " + action),
                List.of(), 0, "");
    }

    private static ItemStack menuItem() {
        var item = new ItemStack(Items.CLOCK);
        var tag = new CompoundTag();
        tag.putBoolean("cs2_shop_item", true);
        tag.putString("cs2_shop_id", PAGE.toString());
        item.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        item.set(DataComponents.CUSTOM_NAME, Component.literal("大厅菜单 · 右键打开"));
        item.set(DataComponents.LORE, new ItemLore(List.of(Component.literal("选择模式、地图、队伍并准备"))));
        item.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        return item;
    }

    static boolean isMenuItem(ItemStack stack) {
        var data = stack.get(DataComponents.CUSTOM_DATA);
        return data != null && PAGE.toString().equals(data.copyTag().getString("cs2_shop_id"));
    }

    static void migrateLegacyItems(ServerPlayer player) {
        var inventory = player.getInventory();
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            var stack = inventory.getItem(slot);
            if (stack.is(Items.COMPASS) && isMenuItem(stack)) {
                inventory.setItem(slot, stack.transmuteCopy(Items.CLOCK));
            }
        }
    }

    private static int giveMenuItem(CommandSourceStack source) throws CommandSyntaxException {
        var player = source.getPlayerOrException();
        return player.getInventory().add(menuItem()) ? 1 : LobbyMaps.reply(source, "背包已满", 0);
    }

    static void commands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("cs2lobby")
                .executes(ctx -> open(ctx.getSource().getPlayerOrException()))
                .then(Commands.literal("click").then(Commands.argument("action", StringArgumentType.greedyString()).executes(ctx -> {
                    var player = ctx.getSource().getPlayerOrException();
                    if (!(player.containerMenu instanceof ShopMenu shop) || !shop.displays(PAGE)) return 0;
                    return click(player, StringArgumentType.getString(ctx, "action"));
                })))
                .then(Commands.literal("clock").requires(src -> src.hasPermission(2))
                        .executes(ctx -> giveMenuItem(ctx.getSource())))
                .then(Commands.literal("compass").requires(src -> src.hasPermission(2))
                        .executes(ctx -> giveMenuItem(ctx.getSource())))
                .then(Commands.literal("start").requires(src -> src.hasPermission(2)).executes(ctx -> start(ctx.getSource())))
                .then(Commands.literal("check_start").requires(src -> src.hasPermission(2)).executes(ctx ->
                        checkExistingStart(ctx.getSource(), Mode.BOMB))
                        .then(Commands.argument("mode", StringArgumentType.word()).executes(ctx ->
                                checkExistingStart(ctx.getSource(), Mode.byId(StringArgumentType.getString(ctx, "mode"))))))
                .then(Commands.literal("queued").requires(src -> src.hasPermission(2)).executes(ctx -> {
                    var player = ctx.getSource().getPlayerOrException();
                    var config = configuration(player.server);
                    return !config.contains("mode") && !config.contains("map") || ready(player) ? 1 : 0;
                }))
                .then(Commands.literal("consume_ready").requires(src -> src.hasPermission(2)).executes(ctx -> {
                    resetReady(ctx.getSource().getServer());
                    return 1;
                }))
                .then(Commands.literal("clear_seat").requires(src -> src.hasPermission(2)).executes(ctx -> {
                    forget(ctx.getSource().getPlayerOrException());
                    return 1;
                }))
                .then(LobbyRules.command()));
    }

    private static int click(ServerPlayer player, String raw) {
        String[] args = raw.split(" ", 3);
        String arg = args.length > 1 ? args[1] : "";
        String more = args.length > 2 ? args[2] : "";
        var server = player.server;
        var source = player.createCommandSourceStack();
        return switch (args[0]) {
            case "page" -> page(player, arg, more);
            case "history" -> arg.isEmpty() ? run(source, "cs2history")
                    : participants(server).stream().anyMatch(p -> p.getScoreboardName().equals(arg))
                            ? run(source.withPermission(2), "cs2history player " + arg) : 0;
            case "ready" -> {
                if (!idle(server)) yield LobbyMaps.reply(source, "比赛进行中", 0);
                int side = side(player);
                if (side == 0) yield LobbyMaps.reply(source, "你没有队伍", 0);
                seats(server).put(player.getUUID(), new Seat(side, !ready(player)));
                yield open(player);
            }
            case "team" -> chooseTeam(player, rawPage(arg));
            case "start" -> player.hasPermissions(2) || "cs2_cast".equals(teamName(player))
                    ? start(source) : LobbyMaps.reply(source, "只有管理员或解说能开赛", 0);
            case "mode", "submode", "map" -> select(player, args[0], arg);
            case "bot" -> bot(player, arg, more);
            case "mapedit" -> LobbyMapEditor.click(player, arg, more);
            case "rule" -> LobbyRules.click(player, arg, more);
            default -> 0;
        };
    }

    private static int bot(ServerPlayer player, String action, String id) {
        var server = player.server;
        var source = player.createCommandSourceStack();
        boolean deathmatch = state(server) == 8;
        if ("add".equals(action)) {
            int side;
            try { side = Integer.parseInt(id); } catch (NumberFormatException error) { return 0; }
            var entry = LobbyBots.add(server, side);
            if (entry == null) return LobbyMaps.reply(source, "Bot 已达上限", 0);
            if (deathmatch && executeLobbyCommand(source.withPermission(2),
                    "cs2dm bot_join " + entry.side() + " " + entry.id() + " " + entry.name()) == 0) {
                LobbyBots.remove(server, entry.id());
                return LobbyMaps.reply(source, "本场无法添加 Bot", 0);
            }
            return page(player, "team", "");
        }
        if ("global".equals(action)) {
            int value = rawPage(id);
            if (value < 1 || value > 4 || LobbyBots.list(server).isEmpty()) return 0;
            LobbyBots.setGlobalDifficulty(server, value);
            return page(player, "bot_global", "");
        }
        if ("difficulty".equals(action)) {
            String[] parts = id.split(" ", 2);
            if (parts.length != 2 || !parts[1].matches("[0-4]")) return 0;
            java.util.UUID uuid;
            try { uuid = java.util.UUID.fromString(parts[0]); } catch (IllegalArgumentException error) { return 0; }
            if (!LobbyBots.setDifficulty(server, uuid, Integer.parseInt(parts[1]))) return page(player, "team", "");
            return page(player, "bot_detail", parts[0]);
        }
        if ("remove".equals(action)) {
            java.util.UUID uuid;
            try { uuid = java.util.UUID.fromString(id); } catch (IllegalArgumentException error) { return 0; }
            if (deathmatch && executeLobbyCommand(source.withPermission(2), "cs2dm bot_remove " + uuid) == 0) {
                return LobbyMaps.reply(source, "该 Bot 已不在当前对局", 0);
            }
            LobbyBots.remove(server, uuid);
            return page(player, "team", "");
        }
        return 0;
    }

    private static int select(ServerPlayer player, String action, String arg) {
        var server = player.server;
        var source = player.createCommandSourceStack();
        if (!idle(server)) {
            String selection = switch (action) {
                case "map" -> "地图";
                case "submode" -> "子模式";
                default -> "模式";
            };
            return LobbyMaps.reply(source, "比赛已开始，无法更换" + selection, 0);
        }
        var config = configuration(server).copy();
        var mode = mode(server);
        if (action.equals("mode")) {
            Mode next = Mode.byId(arg);
            if (next == null) return 0;
            if (next != mode) {
                for (var online : server.getPlayerList().getPlayers()) {
                    if (side(online) > 0 || "cs2_t".equals(teamName(online)) || "cs2_ct".equals(teamName(online))) {
                        run(online.createCommandSourceStack().withPermission(2), "function cs2:join/leave");
                    }
                }
                config.putString("mode", arg);
                config.putString("submode", "standard");
                config.remove("map");
                seats(server).clear();
                server.getPlayerList().broadcastSystemMessage(
                        Component.literal("模式已切换，所有人的阵营与准备状态已重置。").withStyle(ChatFormatting.YELLOW), false);
            }
            save(server, config);
            return page(player, "modes", "");
        }
        if (action.equals("submode")) {
            if (!mode.submodes.contains(arg)) return 0;
            if (!arg.equals(submode(server))) {
                config.putString("mode", mode.id);
                config.putString("submode", arg);
                var currentMap = LobbyMaps.all(server).get(config.getString("map"));
                if (currentMap == null || !mapMatches(currentMap, mode, arg)) config.remove("map");
                resetReady(server, "子模式已切换");
            }
            save(server, config);
            return page(player, "submodes", "");
        }
        var map = LobbyMaps.all(server).get(arg);
        if (map == null || !mapMatches(map, mode, submode(server))) return 0;
        if (!arg.equals(config.getString("map"))) resetReady(server, "地图已更换");
        config.putString("map", arg);
        save(server, config);
        return open(player);
    }

    static void resetReady(MinecraftServer server) {
        seats(server).replaceAll((uuid, seat) -> new Seat(seat.side, false));
    }

    static void resetReady(MinecraftServer server, String reason) {
        resetReady(server);
        server.getPlayerList().broadcastSystemMessage(
                Component.literal(reason + "，所有人的准备状态已重置。").withStyle(ChatFormatting.YELLOW), false);
    }

    private static int chooseTeam(ServerPlayer player, int side) {
        var source = player.createCommandSourceStack();
        var server = player.server;
        var mode = mode(server);
        boolean inLobby = idle(server);
        int phase = state(server);
        if (side < 0 || side > (mode.hasSides() || mode == Mode.SOLO_DM ? 2 : 1)) return 0;
        if (side == 0) {
            String command = deathmatchColor(teamName(player)) > 0 && score(player, "cs2_dm") == 0
                    ? "cs2dm leave" : "function cs2:join/leave";
            run(source.withPermission(2), command);
            forget(player);
            return page(player, "team", "");
        }
        if (!inLobby && (phase == 9 || (phase == 8 && !mode.deathmatch()) || (phase < 8 && mode != Mode.BOMB))) {
            return LobbyMaps.reply(source, "当前对局不支持从该模式加入", 0);
        }
        var counts = server.getScoreboard().getObjective("cs2_counts");
        var solo = counts == null ? null : server.getScoreboard().getPlayerScoreInfo(ScoreHolder.forNameOnly("#solo"), counts);
        boolean training = mode == Mode.BOMB && !inLobby && solo != null && solo.value() >= 1 && solo.value() <= 2;
        if (mode == Mode.BOMB && !inLobby && !training && !canQueueBomb(player, side)) {
            return LobbyMaps.reply(source, "该阵营人数较多，请选择另一阵营", 0);
        }
        String team = teamName(player);
        boolean wasCaster = team.equals("cs2_cast");
        if (wasCaster || (inLobby && mode != Mode.BOMB && (team.equals("cs2_t") || team.equals("cs2_ct")))) {
            run(source.withPermission(2), "function cs2:join/leave");
            if (team.equals(teamName(player))) return LobbyMaps.reply(source, "退出原队伍失败，仍保留原身份", 0);
            if (wasCaster) {
                player.setGameMode(net.minecraft.world.level.GameType.ADVENTURE);
                source = player.createCommandSourceStack();
            }
        } else if (inLobby && !mode.deathmatch() && deathmatchColor(team) > 0) {
            if (executeLobbyCommand(source.withPermission(2), "cs2dm leave") == 0) return 0;
        }
        if (mode == Mode.BOMB) {
            String suffix = side == 1 ? "t" : "ct";
            String command = inLobby || training ? "function cs2:join/" + suffix : "function cs2:join/lobby_queue_" + suffix;
            run(source.withPermission(2), command);
            boolean joined = inLobby || training ? side(player) == side : score(player, "cs2_queued_team") == side;
            if (training) joined &= score(player, "cs2_inmatch") == 1;
            if (!joined) return restoreCasterOnFailedJoin(player, wasCaster);
            if (!inLobby) return page(player, "team", "");
        } else if (mode.deathmatch()) {
            if (executeLobbyCommand(source.withPermission(2), "cs2dm lobby_join " + side) == 0) {
                return restoreCasterOnFailedJoin(player, wasCaster);
            }
            if (!inLobby) return page(player, "team", "");
        }
        seats(server).put(player.getUUID(), new Seat(side, false));
        return page(player, "team", "");
    }

    private static int restoreCasterOnFailedJoin(ServerPlayer player, boolean wasCaster) {
        if (wasCaster) {
            var source = player.createCommandSourceStack();
            run(source.withPermission(2), "function cs2:join/cast");
            if (teamName(player).equals("cs2_cast")) LobbyMaps.reply(source, "未加入阵营，已恢复解说身份", 0);
            else LobbyMaps.reply(source, "未加入阵营，恢复解说身份也失败", 0);
        }
        return 0;
    }

    private static boolean canQueueBomb(ServerPlayer player, int desiredSide) {
        if (side(player) == desiredSide || score(player, "cs2_queued_team") == desiredSide) return true;
        int same = 0;
        int other = 0;
        for (var online : player.server.getPlayerList().getPlayers()) {
            if (online == player) continue;
            int queued = score(online, "cs2_queued_team");
            int side = queued > 0 ? queued : side(online);
            if (side == desiredSide) same++;
            else if (side > 0) other++;
        }
        return same <= other;
    }

    private static int executeLobbyCommand(CommandSourceStack source, String command) {
        try {
            return source.getServer().getCommands().getDispatcher().execute(command, source);
        } catch (CommandSyntaxException error) {
            return LobbyMaps.reply(source, error.getRawMessage().getString(), 0);
        }
    }

    private static int checkExistingStart(CommandSourceStack source, Mode wanted) {
        var config = configuration(source.getServer());
        if (!config.contains("mode") && !config.contains("map")) {
            if (wanted != Mode.BOMB) return 1;
            if (!idle(source.getServer())) return LobbyMaps.reply(source, "请先结束当前比赛", 0);
            var roster = participants(source.getServer());
            if (roster.stream().noneMatch(player -> side(player) == 1)
                    || roster.stream().noneMatch(player -> side(player) == 2)) {
                return LobbyMaps.reply(source, "标准爆破需要 T、CT 各一名玩家，单边练习请在大厅选择训练", 0);
            }
            return 1;
        }
        if (mode(source.getServer()) != wanted) return LobbyMaps.reply(source, "所选模式与开赛指令不一致", 0);
        if (checkSeats(source) == 0) return 0;
        String key = config.getString("map");
        var entry = LobbyMaps.all(source.getServer()).get(key);
        String issue = LobbyMaps.issue(source.getServer(), entry);
        if (!issue.isEmpty()) return LobbyMaps.reply(source, issue, 0);
        if (!mapMatches(entry, wanted, submode(source.getServer()))) {
            return LobbyMaps.reply(source, "地图与当前模式不匹配", 0);
        }
        if (wanted == Mode.BOMB) {
            LobbyMaps.activate(source.getServer(), key, entry);
            LobbyRules.apply(source.getServer(), true);
        } else if (wanted == Mode.TEAM_DM || wanted == Mode.SOLO_DM) {
            var server = source.getServer();
            LobbyMaps.activate(server, key, entry);
            var cfg = server.getScoreboard().getObjective("cs2_cfg");
            if (cfg != null) server.getScoreboard().getOrCreatePlayerScore(ScoreHolder.forNameOnly("infinite_dm"), cfg)
                    .set(wanted == Mode.TEAM_DM && submode(server).equals("infinite_he") ? 1 : 0);
            LobbyRules.applyDeathmatch(server);
        }
        return 1;
    }

    private static int checkSeats(CommandSourceStack source) {
        var server = source.getServer();
        if (!idle(server)) return LobbyMaps.reply(source, "请先结束当前比赛", 0);
        var players = participants(server);
        var mode = mode(server);
        if (players.isEmpty() && LobbyBots.list(server).isEmpty()) {
            return LobbyMaps.reply(source, "人数不足，没有玩家加入队伍", 0);
        }
        var waiting = players.stream().filter(player -> !ready(player)).map(ServerPlayer::getScoreboardName).toList();
        if (!waiting.isEmpty()) {
            notifyUnready(source, players, waiting);
            return 0;
        }
        boolean training = mode == Mode.BOMB && submode(server).equals(TRAINING);
        return mode.hasSides() && !training ? checkSides(source, players) : 1;
    }

    private static void notifyUnready(CommandSourceStack source, List<ServerPlayer> players, List<String> waiting) {
        var server = source.getServer();
        int tick = server.getTickCount();
        var last = LAST_READY_NOTICE.get(server);
        if (last != null && tick - last < READY_NOTICE_COOLDOWN_TICKS) return;
        LAST_READY_NOTICE.put(server, tick);

        var message = Component.literal("暂未开赛 · 已准备 " + (players.size() - waiting.size()) + "/" + players.size()
                + " · 未准备 " + String.join("、", waiting)).withStyle(ChatFormatting.YELLOW);
        var audience = new HashSet<>(players);
        for (var player : server.getPlayerList().getPlayers()) {
            var team = player.getTeam();
            if (player.isSpectator() || (team != null && "cs2_cast".equals(team.getName()))) audience.add(player);
        }
        for (var player : audience) player.sendSystemMessage(message);
        if (!audience.contains(source.getEntity())) source.sendFailure(message);
    }

    private static int botCount(MinecraftServer server, int side) {
        return (int) LobbyBots.list(server).stream().filter(bot -> bot.side() == side).count();
    }

    private static int checkSides(CommandSourceStack source, List<ServerPlayer> players) {
        long t = players.stream().filter(player -> side(player) == 1).count() + botCount(source.getServer(), 1);
        long ct = players.stream().filter(player -> side(player) == 2).count() + botCount(source.getServer(), 2);
        int bots = LobbyRules.botCount(source.getServer());
        if ((t == 0 || ct == 0) && bots == 0) return LobbyMaps.reply(source, "双方至少各需一名参战者", 0);
        if (Math.abs(t - ct) > bots + 1) return LobbyMaps.reply(source, "双方人数不平衡 · T " + t + " / CT " + ct, 0);
        return 1;
    }

    private static int start(CommandSourceStack source) {
        if (checkSeats(source) == 0) return 0;
        var server = source.getServer();
        var mode = mode(server);
        String key = configuration(server).getString("map");
        var map = LobbyMaps.all(server).get(key);
        String issue = LobbyMaps.issue(server, map);
        if (!issue.isEmpty()) return LobbyMaps.reply(source, issue, 0);
        if (!mapMatches(map, mode, submode(server))) {
            return LobbyMaps.reply(source, "地图与当前模式不匹配", 0);
        }
        if (mode != Mode.BOMB) LobbyMaps.activate(server, key, map);
        var board = server.getScoreboard();
        var cfg = board.getObjective("cs2_cfg");
        if (cfg != null) board.getOrCreatePlayerScore(ScoreHolder.forNameOnly("infinite_dm"), cfg)
                .set(mode == Mode.TEAM_DM && submode(server).equals("infinite_he") ? 1 : 0);
        var side = board.getObjective("cs2_lobby_side");
        if (side != null) {
            for (var player : server.getPlayerList().getPlayers()) {
                board.getOrCreatePlayerScore(player, side).set(mode == Mode.TEAM_DM ? side(player) : 0);
            }
        }
        if (mode != Mode.BOMB) {
            for (var player : participants(server)) {
                run(player.createCommandSourceStack(), mode == Mode.PVE ? "cs2challenge join" : "cs2dm join");
            }
        }
        if (source.getEntity() instanceof ServerPlayer player) player.closeContainer();
        return run(source, mode.start);
    }

    static int run(CommandSourceStack source, String command) {
        source.getServer().getCommands().performPrefixedCommand(source, command);
        return 1;
    }

    static int show(ServerPlayer player, String page) {
        return page(player, page, "");
    }

    static int show(ServerPlayer player, String page, String argument) {
        return page(player, page, argument);
    }

    static void protect(net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer victim)
                || !(event.getSource().getEntity() instanceof ServerPlayer attacker) || attacker == victim
                || state(victim.server) != 5 || side(victim) == 0 || side(attacker) == 0) return;
        var board = victim.getScoreboard();
        var objective = board.getObjective("cs2_cfg");
        if (objective == null) return;
        var rule = board.getPlayerScoreInfo(ScoreHolder.forNameOnly(side(victim) == side(attacker) ? "end_friendly" : "end_enemy"), objective);
        var match = board.getObjective("cs2_inmatch");
        if (match == null) return;
        var victimMatch = board.getPlayerScoreInfo(victim, match);
        var attackerMatch = board.getPlayerScoreInfo(attacker, match);
        if (rule != null && rule.value() == 0 && victimMatch != null && victimMatch.value() == 1
                && attackerMatch != null && attackerMatch.value() == 1) event.setCanceled(true);
    }

    static void forget(ServerPlayer player) {
        var players = SEATS.get(player.server);
        if (players != null) players.remove(player.getUUID());
    }
}
