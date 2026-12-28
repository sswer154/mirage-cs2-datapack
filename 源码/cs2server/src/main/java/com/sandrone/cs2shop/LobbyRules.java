package com.sandrone.cs2shop;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Items;
import net.minecraft.world.scores.ScoreHolder;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

final class LobbyRules {
    private static final String STANDARD = "standard";
    private static final int[] MONEY = {0, 500, 800, 1000, 2000, 3000, 5000, 9000, 16000};
    private static final int[] MULTIPLIER = {50, 100, 150, 200, 300, 500};
    private static final int[] FRIENDLY_MULTIPLIER = {0, 10, 50, 100, 150, 200, 300, 500};

    private record Rule(String field, String group, String label, int defaultValue, int[] values, Kind kind) {}

    private enum Kind { NUMBER, SECONDS, MONEY, MULTIPLIER, FRIENDLY_MULTIPLIER, TOGGLE, MINUTES, WEAPON, ARMOR, OPTIONAL, RESPAWN }

    private static final List<Rule> RULES = List.of(
            new Rule("reg_rounds", "structure", "总回合数", 24, new int[]{12, 18, 24, 32, 36}, Kind.NUMBER),
            new Rule("overtime", "structure", "加时", 1, new int[]{0, 1}, Kind.TOGGLE),
            new Rule("ot_group", "structure", "每组加时回合", 6, new int[]{1, 4, 6, 8, 10}, Kind.NUMBER),
            new Rule("ot_money", "structure", "每组加时初始经济", 9000, new int[]{-1, 0, 500, 800, 1000, 2000, 3000, 5000, 9000, 16000}, Kind.MONEY),
            new Rule("warmup", "timing", "热身", 10, new int[]{0, 3, 5, 10, 30, 60}, Kind.SECONDS),
            new Rule("freeze", "timing", "准备与购买", 25, new int[]{5, 10, 15, 20, 25, 30, 35, 40, 45, 50, 55, 60}, Kind.SECONDS),
            new Rule("round", "timing", "回合时长", 115, new int[]{55, 85, 115, 145, 175, 205, 235}, Kind.SECONDS),
            new Rule("bomb", "timing", "炸弹引信", 40, new int[]{20, 40, 60, 80, 100, 120}, Kind.SECONDS),
            new Rule("round_end", "timing", "回合结算", 8, new int[]{3, 5, 8, 10}, Kind.SECONDS),
            new Rule("start_money", "economy", "初始经济", 800, MONEY, Kind.MONEY),
            new Rule("reward_rate", "economy", "奖励倍率", 100, MULTIPLIER, Kind.MULTIPLIER),
            new Rule("loss_gain_rate", "economy", "连败补偿倍率", 100, MULTIPLIER, Kind.MULTIPLIER),
            new Rule("loss_cut_rate", "economy", "连败补偿削减倍率", 100, MULTIPLIER, Kind.MULTIPLIER),
            new Rule("tk_penalty", "economy", "队伤惩罚", 300, new int[]{0, 100, 300, 500, 800, 1000, 2000, 3000}, Kind.MONEY),
            new Rule("friendly", "combat", "友伤倍率", 50, FRIENDLY_MULTIPLIER, Kind.FRIENDLY_MULTIPLIER),
            new Rule("end_friendly", "combat", "结算阶段友伤", 0, new int[]{0, 1}, Kind.TOGGLE),
            new Rule("end_enemy", "combat", "结算阶段敌伤", 1, new int[]{0, 1}, Kind.TOGGLE),
            new Rule("grenade_limit", "combat", "投掷物限购", 1, new int[]{0, 1}, Kind.TOGGLE)
    );

    private static final int[] LIMITS = {0, 20, 30, 50, 80, 100, 150, 200, 300};
    private static final int[] ENABLED = {0, 1};
    private static final List<Rule> DM_RULES = List.of(
            new Rule("kills", "structure", "目标击杀数", 30, LIMITS, Kind.OPTIONAL),
            new Rule("kills_on", "structure", "启用目标击杀数", 0, ENABLED, Kind.TOGGLE),
            new Rule("minutes", "structure", "倒计时", 0, new int[]{0, 3, 4, 5, 8, 10, 15, 20, 30, 60}, Kind.MINUTES),
            new Rule("minutes_on", "structure", "启用倒计时", 0, ENABLED, Kind.TOGGLE),
            new Rule("tickets", "structure", "票数制", 0, LIMITS, Kind.OPTIONAL),
            new Rule("tickets_on", "structure", "启用票数制", 0, ENABLED, Kind.TOGGLE),
            new Rule("respawn", "timing", "复活延迟", 3, new int[]{0, 3, 5, 10, 15}, Kind.RESPAWN),
            new Rule("protection", "timing", "复活保护", 5, new int[]{0, 1, 3, 5, 10, 15}, Kind.RESPAWN),
            new Rule("shop_seconds", "timing", "选购窗口", 15, new int[]{5, 10, 15, 20, 25, 30}, Kind.SECONDS),
            new Rule("weapon", "equipment", "武器限定", 0, new int[]{0, 1, 2, 3, 4, 5, 6}, Kind.WEAPON),
            new Rule("armor", "equipment", "护甲限定", 0, new int[]{0, 1, 2, 3}, Kind.ARMOR),
            new Rule("grenade_limit", "equipment", "投掷物限购", 1, ENABLED, Kind.TOGGLE),
            new Rule("team_friendly_pct", "combat", "友伤倍率", 100, new int[]{0, 10, 25, 50, 75, 100}, Kind.FRIENDLY_MULTIPLIER),
            new Rule("headshot", "combat", "爆头额外计分", 1, new int[]{0, 1, 2, 3}, Kind.NUMBER),
            new Rule("team_tk", "combat", "TK 惩罚", 1, new int[]{0, 1, 2, 3, 4, 5}, Kind.NUMBER));
    private static final List<String> END_CONDITIONS = List.of("kills", "minutes", "tickets");
    private static final List<String> WEAPONS = List.of("不限", "步枪", "冲锋枪", "狙击", "霰弹", "机枪", "手枪");
    private static final List<String> ARMOR = List.of("不限", "无甲", "半甲", "全甲");

    private LobbyRules() {}

    private static boolean teamDm(MinecraftServer server) {
        return LobbyMenu.mode(server) == LobbyMenu.Mode.TEAM_DM;
    }

    private static boolean dm(MinecraftServer server) {
        return teamDm(server) || LobbyMenu.mode(server) == LobbyMenu.Mode.SOLO_DM;
    }

    private static List<Rule> rules(MinecraftServer server) {
        if (!dm(server)) return RULES;
        return teamDm(server) ? DM_RULES : DM_RULES.stream().filter(rule -> !rule.field.startsWith("team_")).toList();
    }

    private static CompoundTag modeConfig(MinecraftServer server, CompoundTag root) {
        if (!dm(server)) return root;
        return root.getCompound(teamDm(server) ? "team_dm_rules" : "solo_dm_rules");
    }

    private static void saveModeConfig(MinecraftServer server, CompoundTag root, CompoundTag config) {
        if (dm(server)) root.put(teamDm(server) ? "team_dm_rules" : "solo_dm_rules", config);
        LobbyMenu.save(server, root);
    }

    static int botCount(MinecraftServer server) {
        if (!dm(server) || LobbyMenu.submode(server).equals("infinite_he")) return 0;
        return rules(server).stream().filter(rule -> rule.field.equals("bots")).findFirst()
                .map(rule -> value(server, rule)).orElse(0);
    }

    static void applyDeathmatch(MinecraftServer server) {
        var run = new CompoundTag();
        run.putString("name", name(server));
        run.putBoolean("standard", standard(server));
        for (Rule rule : rules(server)) run.putInt(rule.field, value(server, rule));
        server.getCommandStorage().set(LobbyMaps.id("deathmatch_rules"), run);
    }

    private static CompoundTag presets(MinecraftServer server) {
        return modeConfig(server, LobbyMenu.configuration(server)).getCompound("presets");
    }

    private static String selected(MinecraftServer server) {
        String selected = modeConfig(server, LobbyMenu.configuration(server)).getString("preset");
        return presets(server).contains(selected) ? selected : STANDARD;
    }

    static String name(MinecraftServer server) {
        return selected(server).equals(STANDARD) ? "标准比赛" : presets(server).getCompound(selected(server)).getString("name");
    }

    static boolean standard(MinecraftServer server) {
        return selected(server).equals(STANDARD);
    }

    static String duration(MinecraftServer server, LobbyMenu.Mode mode, String submode) {
        if (mode == LobbyMenu.Mode.PVE) return switch (submode) {
            case HuntLobby.MODE -> "五幕 · 双首领 · 目标 25–35 分钟";
            case "endless" -> "无尽波次 · 无固定总时长";
            case "campaign", "weekly", "expedition" -> "时长按关卡进度与地图配置";
            default -> "标准 10 波 · 时长随推进变化";
        };
        var root = LobbyMenu.configuration(server);
        var config = mode.deathmatch() ? root.getCompound(mode.id + "_rules") : root;
        var presets = config.getCompound("presets");
        var selected = config.getString("preset");
        var preset = presets.getCompound(presets.contains(selected) ? selected : STANDARD);
        if (mode == LobbyMenu.Mode.BOMB) {
            if (submode.equals("training")) return "训练 · 按练习进度结束";
            int rounds = previewValue(preset, RULES, "reg_rounds");
            int seconds = previewValue(preset, RULES, "round");
            return "常规 " + rounds + " 回合 · 回合计时 " + seconds + " 秒";
        }
        int minutes = previewValue(preset, DM_RULES, "minutes");
        return minutes > 0 ? "限时 " + minutes + " 分钟 · 达标可提前结束" : "未设倒计时 · 按目标结算";
    }

    private static int previewValue(CompoundTag preset, List<Rule> rules, String key) {
        var rule = rules.stream().filter(r -> r.field.equals(key)).findFirst().orElseThrow();
        int value = preset.contains(key) ? preset.getInt(key) : rule.defaultValue;
        return Arrays.stream(rule.values).anyMatch(n -> n == value) ? value : rule.defaultValue;
    }

    private static int value(MinecraftServer server, Rule rule) {
        if (rule.field.endsWith("_on")) {
            String base = rule.field.substring(0, rule.field.length() - 3);
            Rule numeric = rules(server).stream().filter(item -> item.field.equals(base)).findFirst().orElse(null);
            if (numeric != null) return value(server, numeric) > 0 ? 1 : 0;
        }
        if (dm(server) && !teamDm(server) && standard(server) && rule.field.equals("headshot")) return 0;
        var preset = presets(server).getCompound(selected(server));
        int fallback = teamDm(server) && rule.field.equals("kills") ? 50 : rule.defaultValue;
        if (rule.field.equals("team_friendly_pct") && !preset.contains(rule.field) && preset.contains("team_friendly")) {
            return preset.getInt("team_friendly") > 0 ? 100 : 0;
        }
        int value = preset.contains(rule.field) ? preset.getInt(rule.field) : fallback;
        return Arrays.stream(rule.values).anyMatch(option -> option == value) ? value : fallback;
    }

    static void apply(MinecraftServer server, boolean bomb) {
        if (!bomb) return;
        for (Rule rule : RULES) score(server, rule.field, value(server, rule));
        var reg = RULES.getFirst();
        var overtime = RULES.get(2);
        score(server, "reg_half", value(server, reg) / 2);
        score(server, "ot_half_rounds", value(server, overtime) / 2);
        score(server, "defuse", 10);
        score(server, "kit_time", 5);
    }

    private static void score(MinecraftServer server, String key, int value) {
        var objective = server.getScoreboard().getObjective("cs2_cfg");
        if (objective != null) server.getScoreboard().getOrCreatePlayerScore(ScoreHolder.forNameOnly(key), objective).set(value);
    }

    static String render(ServerPlayer player, String page, List<ShopDefinition.ShopEntry> entries) {
        var server = player.server;
        boolean bomb = LobbyMenu.mode(server) == LobbyMenu.Mode.BOMB;
        boolean deathmatch = dm(server);
        boolean standard = standard(server);
        entries.add(LobbyMenu.icon(4, Items.WRITABLE_BOOK, "当前预设 · " + (bomb || deathmatch ? name(server) : "标准"), "",
                bomb && standard ? "只读" : "设置仅在大厅生效"));
        if (page.equals("rules")) {
            if (bomb || deathmatch) entries.add(LobbyMenu.icon(13, Items.BOOKSHELF, "预设", "page presets"));
            entries.add(LobbyMenu.icon(20, Items.CLOCK, "比赛结构", "page structure"));
            entries.add(LobbyMenu.icon(22, Items.REPEATER, deathmatch ? "复活" : "回合流程", "page timing"));
            if (bomb) entries.add(LobbyMenu.icon(24, Items.GOLD_INGOT, "经济", "page economy"));
            else if (deathmatch && !LobbyMenu.submode(server).equals("infinite_he")) {
                entries.add(LobbyMenu.icon(24, Items.IRON_CHESTPLATE, "装备", "page equipment"));
            }
            entries.add(LobbyMenu.icon(31, Items.IRON_SWORD, "战斗", "page combat"));
            return "比赛规则";
        }
        if (page.equals("presets")) {
            var map = presets(server);
            var keys = new ArrayList<>(map.getAllKeys());
            keys.remove(STANDARD);
            keys.sort(java.util.Comparator.comparing(key -> map.getCompound(key).getString("name")));
            int selectedPage = Math.max(0, Math.min((keys.size() - 1) / 28, presetPage.getOrDefault(player.getUUID(), 0)));
            entries.add(LobbyMenu.modeIcon(9, Items.BOOK, standard, "标准比赛", "rule select standard", deathmatch ? "可修改比赛结构" : "不可修改或删除"));
            for (int i = 0; i < 28 && selectedPage * 28 + i < keys.size(); i++) {
                String key = keys.get(selectedPage * 28 + i);
                entries.add(LobbyMenu.modeIcon(10 + i / 7 * 9 + i % 7, Items.WRITABLE_BOOK, key.equals(selected(server)),
                        map.getCompound(key).getString("name"), "rule select " + key, "自定义"));
            }
            if (selectedPage > 0) entries.add(LobbyMenu.icon(45, Items.ARROW, "上一页", "rule page " + (selectedPage - 1)));
            if ((selectedPage + 1) * 28 < keys.size()) entries.add(LobbyMenu.icon(53, Items.ARROW, "下一页", "rule page " + (selectedPage + 1)));
            if (player.hasPermissions(2)) {
                entries.add(LobbyMenu.icon(46, Items.WRITABLE_BOOK, "另存为自定义预设", "rule copy"));
                if (!standard) {
                    entries.add(LobbyMenu.icon(48, Items.NAME_TAG, "改名", "rule rename"));
                    entries.add(LobbyMenu.icon(51, Items.BARRIER, "删除当前预设", "rule confirm_delete"));
                }
            }
            return "规则预设";
        }
        if (!bomb && !deathmatch) {
            entries.add(LobbyMenu.icon(22, Items.PAPER, "此模式暂无可调规则", ""));
            return "比赛规则";
        }
        int i = 0;
        for (Rule rule : rules(server)) {
            if (!rule.group.equals(page)) continue;
            if (deathmatch && LobbyMenu.submode(server).equals("infinite_he")
                    && (page.equals("equipment") || rule.field.equals("bots") || rule.field.equals("shop_seconds"))) continue;
            if ((rule.field.equals("ot_group") || rule.field.equals("ot_money")) && value(server, RULES.get(1)) == 0) continue;
            int value = value(server, rule);
            var icon = rule.kind == Kind.TOGGLE ? (value == 1 ? Items.LIME_WOOL : Items.RED_WOOL)
                    : rule.kind == Kind.FRIENDLY_MULTIPLIER ? (value == 0 ? Items.RED_WOOL : Items.LIME_WOOL)
                    : Items.PAPER;
            entries.add(LobbyMenu.icon(19 + i++, icon, rule.label + " · " + display(rule, value, deathmatch),
                    "rule toggle " + rule.field,
                    standard && (!deathmatch || !page.equals("structure")) ? "标准比赛规则只读" : "点击切换至下一项"));
        }
        if (bomb && page.equals("structure")) {
            int half = value(server, RULES.getFirst()) / 2;
            entries.add(LobbyMenu.icon(31, Items.COMPASS, "第 " + half + " 回合换边 · 先到 " + (half + 1), "", "从总回合数推导"));
        } else if (bomb && page.equals("timing")) {
            entries.add(LobbyMenu.icon(31, Items.SHEARS, "拆弹 · 10 秒 / 拆弹器 5 秒", "", "固定规则"));
        }
        return "比赛规则";
    }

    private static final java.util.Map<UUID, Integer> presetPage = new java.util.HashMap<>();

    private static String display(Rule rule, int value, boolean deathmatch) {
        return switch (rule.kind) {
            case TOGGLE -> value == 0 ? "关闭" : "开启";
            case SECONDS -> value == 0 ? "不热身" : value + " 秒";
            case MONEY -> value < 0 ? "不重置" : "$" + value;
            case MULTIPLIER -> formatMultiplier(value);
            case FRIENDLY_MULTIPLIER -> value == 0 ? "关闭 (0 倍)" : formatMultiplier(value);
            case NUMBER -> Integer.toString(value);
            case MINUTES -> !deathmatch && value == 0 ? "关闭" : value + " 分钟";
            case OPTIONAL -> !deathmatch && value == 0 ? "关闭" : Integer.toString(value);
            case RESPAWN -> value == 0 ? "无" : value + " 秒";
            case WEAPON -> WEAPONS.get(value);
            case ARMOR -> ARMOR.get(value);
        };
    }

    private static String formatMultiplier(int percent) {
        if (percent % 100 == 0) return (percent / 100) + " 倍";
        if (percent % 10 == 0) return (percent / 100) + "." + ((percent / 10) % 10) + " 倍";
        return (percent / 100.0) + " 倍";
    }

    static boolean editable(ServerPlayer player) {
        return player.hasPermissions(2) && LobbyMenu.idle(player.server) && (LobbyMenu.mode(player.server) == LobbyMenu.Mode.BOMB || dm(player.server));
    }

    static int click(ServerPlayer player, String action, String arg) {
        var server = player.server;
        if (action.equals("page")) {
            try { presetPage.put(player.getUUID(), Math.max(0, Integer.parseInt(arg))); }
            catch (NumberFormatException ignored) { return 0; }
            return LobbyMenu.show(player, "presets");
        }
        if (!editable(player)) return fail(player, "仅限管理员在大厅设置比赛规则");
        var root = LobbyMenu.configuration(server).copy();
        var config = modeConfig(server, root);
        var presets = config.getCompound("presets");
        String selected = selected(server);
        switch (action) {
            case "select" -> {
                if (!arg.equals(STANDARD) && !presets.contains(arg)) return 0;
                config.putString("preset", arg);
            }
            case "copy" -> {
                String key = UUID.randomUUID().toString();
                var copy = presets.getCompound(selected).copy();
                if (dm(server) && !teamDm(server) && standard(server)) copy.putInt("headshot", 0);
                copy.putString("name", "自定义 " + key.substring(0, 4));
                presets.put(key, copy);
                config.putString("preset", key);
            }
            case "rename" -> {
                if (standard(server)) return fail(player, "标准比赛规则不可修改，请另存为自定义预设");
                return LobbyRename.open(player, selected, name(server));
            }
            case "confirm_delete" -> {
                if (standard(server)) return fail(player, "标准比赛规则不可删除");
                var entries = List.of(LobbyMenu.icon(21, Items.RED_WOOL, "确认删除 " + name(server), "rule delete " + selected),
                        LobbyMenu.icon(23, Items.ARROW, "返回", "page presets"));
                return ShopCommand.open(player, new ShopDefinition(LobbyMaps.id("lobby/menu"), "删除预设", 6, -1, entries));
            }
            case "delete" -> {
                if (standard(server) || !selected.equals(arg)) return 0;
                presets.remove(arg);
                config.putString("preset", STANDARD);
            }
            case "toggle" -> {
                if (arg.endsWith("_on")) {
                    String base = arg.substring(0, arg.length() - 3);
                    var numeric = rules(server).stream().filter(item -> item.field.equals(base)).findFirst().orElse(null);
                    if (numeric == null) return 0;
                    boolean enabled = value(server, numeric) > 0;
                    if (enabled && lastEndCondition(server, base)) {
                        player.displayClientMessage(Component.literal("至少保留一种结算条件"), true);
                        return 0;
                    }
                    int next = enabled ? 0 : (base.equals("kills") ? (teamDm(server) ? 50 : 30)
                            : base.equals("minutes") ? 5 : 50);
                    var values = presets.getCompound(selected);
                    values.putInt(base, next);
                    presets.put(selected, values);
                    config.put("presets", presets);
                    saveRules(server, root, config);
                    return LobbyMenu.show(player, numeric.group);
                }
                var rule = rules(server).stream().filter(item -> item.field.equals(arg)).findFirst().orElse(null);
                if (rule == null || (arg.startsWith("ot_") && value(server, RULES.get(1)) == 0)) return 0;
                if (standard(server) && (!dm(server) || !rule.group.equals("structure"))) {
                    return fail(player, "请另存为自定义预设后修改此设置");
                }
                int current = value(server, rule);
                int index = 0;
                while (index < rule.values.length && rule.values[index] != current) index++;
                int next = rule.values[index == rule.values.length ? 0 : (index + 1) % rule.values.length];
                if (dm(server) && next == 0 && lastEndCondition(server, arg)) next = rule.values[1];
                var values = presets.getCompound(selected);
                values.putInt(arg, next);
                presets.put(selected, values);
                config.put("presets", presets);
                saveRules(server, root, config);
                return LobbyMenu.show(player, rule.group);
            }
            default -> { return 0; }
        }
        config.put("presets", presets);
        saveRules(server, root, config);
        return LobbyMenu.show(player, "presets");
    }

    private static boolean pendingReset;

    private static boolean lastEndCondition(MinecraftServer server, String field) {
        return END_CONDITIONS.contains(field) && rules(server).stream()
                .noneMatch(other -> END_CONDITIONS.contains(other.field) && !other.field.equals(field)
                        && value(server, other) > 0);
    }
    private static long pendingResetAt;

    private static void saveRules(MinecraftServer server, CompoundTag root, CompoundTag config) {
        saveModeConfig(server, root, config);
        pendingReset = true;
        pendingResetAt = System.currentTimeMillis();
    }

    static void flushPendingReset(MinecraftServer server) {
        if (!pendingReset) return;
        pendingReset = false;
        LobbyMenu.resetReady(server, "比赛规则已修改");
    }

    static int rename(ServerPlayer player, String id, String raw) {
        if (!editable(player) || id.equals(STANDARD)) return fail(player, "当前无法改名");
        String name = raw.trim();
        if (name.isEmpty() || name.length() > 32 || name.chars().anyMatch(Character::isISOControl)) {
            return fail(player, "预设名称需为 1–32 个字符");
        }
        var root = LobbyMenu.configuration(player.server).copy();
        var config = modeConfig(player.server, root);
        var presets = config.getCompound("presets");
        if (!presets.contains(id)) return fail(player, "预设已被删除");
        for (String key : presets.getAllKeys()) {
            if (!key.equals(id) && name.equals(presets.getCompound(key).getString("name"))) return fail(player, "预设名称已存在");
        }
        if (name.equals("标准比赛")) return fail(player, "预设名称已存在");
        var renamed = presets.getCompound(id).copy();
        renamed.putString("name", name);
        presets.put(id, renamed);
        config.put("presets", presets);
        saveModeConfig(player.server, root, config);
        var visible = new ArrayList<>(presets.getAllKeys());
        visible.remove(STANDARD);
        visible.sort(java.util.Comparator.comparing(key -> presets.getCompound(key).getString("name")));
        presetPage.put(player.getUUID(), visible.indexOf(id) / 28);
        player.sendSystemMessage(Component.literal("预设已改名为 " + name));
        return 1;
    }

    static LiteralArgumentBuilder<CommandSourceStack> command() {
        return Commands.literal("preset").requires(source -> source.hasPermission(2))
                .then(Commands.literal("rename_input").then(Commands.argument("method", StringArgumentType.word())
                        .suggests((ctx, builder) -> net.minecraft.commands.SharedSuggestionProvider.suggest(List.of("chat", "anvil", "book"), builder))
                        .executes(ctx -> LobbyRename.configure(ctx.getSource(), StringArgumentType.getString(ctx, "method")))))
                .then(Commands.literal("book_response")
                        .then(Commands.argument("token", net.minecraft.commands.arguments.UuidArgument.uuid())
                                .then(Commands.argument("name", StringArgumentType.string()).executes(ctx ->
                                        LobbyRename.book(ctx.getSource().getPlayerOrException(),
                                                net.minecraft.commands.arguments.UuidArgument.getUuid(ctx, "token"),
                                                StringArgumentType.getString(ctx, "name"))))))
                .then(Commands.literal("rename").then(Commands.argument("name", StringArgumentType.greedyString()).executes(ctx -> {
                    var player = ctx.getSource().getPlayerOrException();
                    return rename(player, selected(player.server), StringArgumentType.getString(ctx, "name"));
                })));
    }

    private static int fail(ServerPlayer player, String message) {
        return LobbyMaps.reply(player.createCommandSourceStack(), message, 0);
    }
}
