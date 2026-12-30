package com.sandrone.cs2shop;

import com.sandrone.cs2shop.MatchHistory.Mode;
import com.sandrone.cs2shop.MatchHistory.Totals;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.network.chat.Component;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.component.ResolvableProfile;

/** 战绩商店两页：总览与细节。 */
final class HistoryPage {
    private static final ResourceLocation PAGE_ID = ResourceLocation.fromNamespaceAndPath("cs2", "career_history");
    private static final ResourceLocation RAID_ID = ResourceLocation.fromNamespaceAndPath("cs2", "career_raid");
    private static final ResourceLocation DETAIL_ID = ResourceLocation.fromNamespaceAndPath("cs2", "career_detail");
    private static final ResourceLocation WEAPON_ID = ResourceLocation.fromNamespaceAndPath("cs2", "career_weapons");
    private static final ResourceLocation RECENT_ID = ResourceLocation.fromNamespaceAndPath("cs2", "career_recent");
    private static final ResourceLocation RECENT_DETAIL_ID = ResourceLocation.fromNamespaceAndPath("cs2", "career_recent_detail");
    private static final Map<ServerGamePacketListenerImpl, Mode> FILTERS = new WeakHashMap<>();
    private static final Map<ServerGamePacketListenerImpl, Integer> SELECTED = new WeakHashMap<>();
    private static final Map<ServerGamePacketListenerImpl, Integer> RECENT_PAGE = new WeakHashMap<>();
    private static final Map<ServerGamePacketListenerImpl, Integer> WEAPON_PAGE = new WeakHashMap<>();
    private static final Map<ServerGamePacketListenerImpl, Integer> WEAPON_MATCH = new WeakHashMap<>();
    private static final Map<ServerGamePacketListenerImpl, Target> TARGETS = new WeakHashMap<>();

    record Target(java.util.UUID uuid, String name) {}

    static Target target(ServerPlayer player) {
        return TARGETS.getOrDefault(player.connection,
                new Target(player.getUUID(), player.getGameProfile().getName()));
    }

    static void setTarget(ServerPlayer player, java.util.UUID uuid, String name) {
        TARGETS.put(player.connection, new Target(uuid, name));
    }

    static void resetTarget(ServerPlayer player) {
        TARGETS.remove(player.connection);
    }
    private static Map<String, ItemStack> WEAPON_LOOKUP;

    private HistoryPage() {}

    static Mode current(ServerPlayer player) {
        return FILTERS.get(player.connection);
    }

    static int open(ServerPlayer player, Map<Mode, Totals> byMode, Mode mode, int page) {
        if (mode == null) FILTERS.remove(player.connection);
        else FILTERS.put(player.connection, mode);
        var def = definition(player, byMode, mode, page);
        if (player.containerMenu instanceof ShopMenu menu
                && (menu.displays(PAGE_ID) || menu.displays(DETAIL_ID) || menu.displays(WEAPON_ID)
                        || menu.displays(RECENT_ID) || menu.displays(RECENT_DETAIL_ID) || menu.displays(RAID_ID))
                && menu.switchTo(def)) return 1;
        return ShopCommand.open(player, def);
    }

    private static ShopDefinition definition(ServerPlayer viewer, Map<Mode, Totals> byMode, Mode mode, int page) {
        return switch (page) {
            case 2 -> detail(viewer, byMode, mode);
            case 3 -> weapons(viewer, byMode, mode);
            case 4 -> recentList(viewer, mode);
            case 5 -> recentDetail(viewer, mode);
            default -> overview(viewer, byMode, mode);
        };
    }

        private static ItemStack headStack(ServerPlayer viewer, Target target) {
        var online = viewer.getServer().getPlayerList().getPlayer(target.uuid());
        var profile = online != null ? online.getGameProfile()
                : viewer.getServer().getProfileCache().get(target.name()).orElse(null);
        var stack = new ItemStack(Items.PLAYER_HEAD);
        if (profile != null && !profile.getProperties().get("textures").isEmpty()) {
            stack.set(DataComponents.PROFILE, new ResolvableProfile(profile));
        } else {
            stack = new ItemStack(Items.SKELETON_SKULL);
        }
        stack.set(DataComponents.CUSTOM_NAME, Component.literal(target.name()).withStyle(ChatFormatting.WHITE));
        stack.set(DataComponents.LORE, new ItemLore(List.of(
                Component.literal("当前查看的战绩").withStyle(ChatFormatting.GRAY))));
        return stack;
    }

    private static ShopDefinition overview(ServerPlayer viewer, Map<Mode, Totals> byMode, Mode mode) {
        var stats = totals(byMode, mode);
        String ratio = ratio(stats);
        long decidedMatches = stats.matchWins() + stats.matchLosses();
        long trackedOutcomes = decidedMatches + stats.matchDraws();
        String winRate = trackedOutcomes == 0 ? "—"
                : String.format(Locale.ROOT, "%.0f%%", stats.matchWins() * 100.0 / trackedOutcomes);
        var entries = new ArrayList<ShopDefinition.ShopEntry>();
        entries.add(selector(0, "all", "全部", mode == null, new ItemStack(Items.COMPASS), 1));
        var target = target(viewer);
        entries.add(new ShopDefinition.ShopEntry(27, headStack(viewer, target), List.of(), List.of(), 0, ""));
        int button = 2;
        for (var option : Mode.values()) entries.add(selector(button++, option.id, option.label, option == mode, icon(option, viewer), 1));
        entries.add(nav(10, Items.BOOK, "参赛场次", "已结算 " + stats.matches() + " 场，点击查看最近比赛", "cs2history page 4"));
        entries.add(stats.botKills() > 0
                ? card(12, Items.IRON_SWORD, "击杀与死亡",
                        "击杀 " + stats.kills() + "    AI " + stats.botKills() + "    死亡 " + stats.deaths(),
                        "总击杀 " + (stats.kills() + stats.botKills()) + "    K/D  " + ratio)
                : card(12, Items.IRON_SWORD, "击杀与死亡",
                        "击杀 " + stats.kills() + "    AI " + stats.botKills() + "    死亡 " + stats.deaths(), "K/D  " + ratio));
        entries.add(card(14, Items.GOLDEN_HELMET, "1st", "获得 " + stats.topKills() + " 次"));
        if (mode != Mode.DEATHMATCH) {
            entries.add(card(16, Items.PIGLIN_HEAD, "队友杀手", "获得 " + stats.topTk() + " 次"));
        }
        entries.add(trackedOutcomes == 0
                ? card(22, Items.MAP, "胜负场次", "暂无整局胜负记录")
                : card(22, Items.MAP, "胜负场次", "胜 " + stats.matchWins() + "    负 " + stats.matchLosses()
                        + "    平 " + stats.matchDraws(), "胜率 " + winRate,
                        "已记录整局结果 " + trackedOutcomes + " / " + stats.matches() + " 场"));
        entries.add(nav(35, Items.OAK_HANGING_SIGN, "更多数据", "查看击杀方式、残局、武器分布与称号", "cs2history page 2"));
        entries.add(nav(33, Items.COMPASS, "返回大厅", "回到大厅菜单", "cs2lobby"));
        entries.add(nav(31, Items.NETHER_STAR, "破冰船 · 突袭战绩", "查看独立的撤离记录和个人最佳", "cs2history raid"));
        return new ShopDefinition(PAGE_ID, "个人战绩", 4, -1, entries);
    }

    // Keep versioned keys for record grouping, strip the build label only for display.
    static String raidCategory(String key) {
        int split = key.indexOf(" · 高难 · ");
        return split < 0 ? key : key.substring(split + 3);
    }

    private static final int TICKET_SLOT = 32;

    static boolean acceptsRaidClick(ResourceLocation page, int slot, int button) {
        return !RAID_ID.equals(page) || slot != TICKET_SLOT || button == 0;
    }

    static int raid(ServerPlayer viewer, int page) {
        var player = target(viewer);
        var data = MatchHistory.raidHistory(viewer.server, player.uuid());
        var entries = new ArrayList<ShopDefinition.ShopEntry>();
        entries.add(nav(0, Items.ARROW, "返回个人战绩", "突袭独立统计", "cs2history page 1"));
        entries.add(new ShopDefinition.ShopEntry(1, headStack(viewer, player), List.of(), List.of(), 0, ""));
        if (data == null) {
            entries.add(card(13, Items.BARRIER, "突袭战绩暂不可用", "请联系管理员"));
        } else {
            var recent = data.getList("Recent", net.minecraft.nbt.Tag.TAG_COMPOUND);
            var best = data.getCompound("BestTimes");
            var keys = best.getAllKeys().stream().sorted().toList();
            int pages = Math.max(1, Math.max(Math.ceilDiv(recent.size(), 18), Math.ceilDiv(keys.size(), 6)));
            page = Math.clamp(page, 0, pages - 1);
            entries.add(card(2, Items.NETHER_STAR, "破冰船 · " + (page + 1) + "/" + pages,
                    "已出击 " + data.getInt("Runs") + " 次 · 小队通关 " + data.getInt("Clears") + " 次",
                    "本人撤离 " + data.getInt("Arrivals") + " 次 · 最近 20 场",
                    "累计带出收藏品 " + data.getLong("CollectionCount") + " 件 · 个人得分 " + data.getLong("CollectionPoints"),
                    "最佳按地图版本、难度、人数及到达阶段分组",
                    "队伍撤离时本人须清醒且在 H 区"));
            if (keys.isEmpty()) entries.add(card(4, Items.CLOCK, "暂无个人最佳", "成功抵达 H 区并撤离后解锁"));
            for (int i = page * 6; i < Math.min(keys.size(), page * 6 + 6); i++) {
                var key = keys.get(i);
                entries.add(card(3 + i % 6, Items.CLOCK, "个人最佳 · " + best.getString(key), raidCategory(key)));
            }
            if (recent.isEmpty()) entries.add(card(13, Items.MAP, "暂无突袭记录", "出击后可在这里回顾阶段、搜集与救援"));
            for (int i = page * 18; i < Math.min(recent.size(), page * 18 + 18); i++) {
                var row = recent.getCompound(i);
                var lines = new ArrayList<String>();
                lines.add(new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm").format(new java.util.Date(row.getLong("Date"))));
                lines.add(raidCategory(row.getString("Category")) + "/7");
                lines.add("有效用时 " + row.getString("Time"));
                lines.add("小队救援 " + row.getInt("Rescues") + " 次 · 本人 " + row.getInt("Helped") + " 次");
                lines.add("本人倒地 " + row.getInt("Downs") + " 次 · 物资点 "
                        + row.getInt("Searched") + "/" + row.getInt("Available"));
                if (row.getBoolean("Arrived")) {
                    if (row.contains("CollectionPoints")) lines.add("带出收藏品 " + row.getInt("CollectionCount")
                            + " 件 · 个人得分 +" + row.getInt("CollectionPoints"));
                    lines.add(row.getString("Awards"));
                    lines.add(row.getString("Comparison"));
                } else if (row.getBoolean("Success")) lines.add("队伍通关 · 本人未抵达");
                entries.add(card(9 + i % 18, row.getBoolean("Arrived") ? Items.EMERALD : Items.PAPER,
                        row.getString("Result"), lines.toArray(String[]::new)));
            }
            if (page > 0) entries.add(nav(27, Items.ARROW, "上一页", "较新记录", "cs2history raid " + (page - 1)));
            if (page + 1 < pages) entries.add(nav(35, Items.ARROW, "下一页", "更多记录", "cs2history raid " + (page + 1)));
        }
        var terminal = TerminalBridge.summary(viewer.server, player.uuid());
        entries.add(card(30, Items.NAME_TAG, "终点站 · 通行证与 Alpha-1",
                TerminalBridge.statusLore(terminal).toArray(String[]::new)));
        if (terminal != null && !terminal.getBoolean("Unavailable") && player.uuid().equals(viewer.getUUID())) {
            int tickets = terminal.getInt("Tickets"), max = terminal.getInt("MaxTickets");
            long pts = terminal.getLong("ExchangePoints");
            int cost = terminal.getInt("ExchangeCost");
            String hint = tickets + terminal.getInt("Reserved") >= max ? "已达持有上限（含预扣门票）"
                    : pts >= cost ? "左键消耗 " + cost + " 积分兑换 1 张门票"
                    : "需要 " + cost + " 积分，当前 " + pts;
            entries.add(nav(TICKET_SLOT, Items.EMERALD, "积分兑换终点站门票", hint, "cs2history raid_exchange " + page));
        }
        var def = new ShopDefinition(RAID_ID, "个人战绩 · 破冰船", 4, -1, entries);
        if (viewer.containerMenu instanceof ShopMenu menu && (menu.displays(PAGE_ID) || menu.displays(RAID_ID))
                && menu.switchTo(def)) return 1;
        return ShopCommand.open(viewer, def);
    }

    private static ShopDefinition detail(ServerPlayer viewer, Map<Mode, Totals> byMode, Mode mode) {
        var stats = totals(byMode, mode);
        var entries = new ArrayList<ShopDefinition.ShopEntry>();
        entries.add(nav(0, Items.BARRIER, "返回", "回到总览", "cs2history page 1"));
        entries.add(selector(2, "all", "全部", mode == null, new ItemStack(Items.COMPASS), 2));
        int button = 3;
        for (var option : Mode.values()) entries.add(selector(button++, option.id, option.label, option == mode, icon(option, viewer), 2));
        entries.add(card(9, Items.SNOWBALL, "击杀方式",
                "投掷物 " + stats.grenadeKills() + "    近战 " + stats.meleeKills(), "TK " + stats.teamKills()));
        String hsRate = percent(stats.headshotKills(), Math.max(0, stats.kills()));
        entries.add(card(11, Items.IRON_HELMET, "爆头", "爆头 " + stats.headshotKills() + "    爆头率 " + hsRate));
        if (mode == Mode.BOMB) entries.add(card(13, Items.TOTEM_OF_UNDYING, "残局",
                "1v1 进 " + stats.clutch1v1Attempts() + " 胜 " + stats.clutch1v1Wins(),
                "1v2 进 " + stats.clutch1v2Attempts() + " 胜 " + stats.clutch1v2Wins(),
                "1v3 进 " + stats.clutch1v3Attempts() + " 胜 " + stats.clutch1v3Wins(),
                "1v4+ 进 " + stats.clutch1v4PlusAttempts() + " 胜 " + stats.clutch1v4PlusWins()));
        if (mode == Mode.BOMB) entries.add(card(15, Items.ARROW, "首杀与首死", "首杀 " + stats.firstKills() + " 次", "首死 " + stats.firstDeaths() + " 次"));
        if (mode == Mode.BOMB) entries.add(card(17, Items.MACE, "多杀",
                "2K " + stats.multi2k() + "    3K " + stats.multi3k(), "4K " + stats.multi4k() + "    ACE " + stats.ace()));
        String adr = stats.roundsPlayed() == 0 ? "0.0" : String.format(Locale.ROOT, "%.1f", stats.totalDamage() / stats.roundsPlayed());
        entries.add(mode == Mode.BOMB
                ? card(18, Items.BLAZE_POWDER, "伤害与 ADR", "ADR " + adr, "总伤害 " + Math.round(stats.totalDamage()))
                : card(18, Items.BLAZE_POWDER, "伤害", "总伤害 " + Math.round(stats.totalDamage())));
        entries.add(accuracy(20, stats.weapons()));
        entries.add(card(22, Items.NETHER_STAR, "称号（一）· PvP 通用",
                "1st " + stats.topKills(), "猎头者 " + stats.topHeadshot(),
                "先声夺人 " + stats.topFirstKill(), "陆战英豪 " + stats.topMultiKill(),
                "刀锋战士 " + stats.topMelee(), "最佳掷弹兵 " + stats.topGrenade(),
                "橘雪莉奖 " + stats.topAdr(), "神射手 " + stats.topSniper(),
                "队友杀手 " + stats.topTk(), "全能战士 " + stats.allRounder()));
        if (mode != null && mode != Mode.BOMB) {
            var titleCounts = new java.util.LinkedHashMap<String, Long>();
            long noSurvivors = 0;
            for (var match : MatchHistory.recentMatches(viewer.getServer(), target(viewer).uuid())) {
                if (match.mode() != mode) continue;
                var awards = match.details().getString("Awards");
                if (!awards.isEmpty()) for (String award : awards.split(" · ")) titleCounts.merge(award, 1L, Long::sum);
                if (match.details().getBoolean("NoSurvivors")) noSurvivors++;
            }
            var lore = new ArrayList<String>();
            var expected = mode == Mode.TEAM_DEATHMATCH
                    ? List.of("终结者", "团灭发动机", "守门员")
                    : List.of("最后赢家", "绝境求生", "清场", "独狼", "猎杀机器");
            for (String name : expected) lore.add(name + " " + titleCounts.getOrDefault(name, 0L));
            if (mode == Mode.DEATHMATCH) lore.add("无人生还 " + noSurvivors);
            entries.add(card(24, Items.NETHER_STAR, "称号（二）· 模式独占", lore.toArray(String[]::new)));
        } else {
            entries.add(card(24, Items.NETHER_STAR, "称号（二）· 模式独占",
                    mode == Mode.BOMB ? "爆破专属" : "总览：仅含竞技模式（不含 PvE）",
                    "爆破专家 " + stats.topPlant(), "拆弹专家 " + stats.topDefuse(),
                    "救火英雄 " + stats.clutchDefuses(),
                    "残局大师 " + stats.topClutch()));
        }
        entries.add(nav(35, Items.DIAMOND_SWORD, "武器使用分布", "点击查看全部武器数据", "cs2history allweapons"));
        return new ShopDefinition(DETAIL_ID, "个人战绩 · 细节", 4, -1, entries);
    }

    private static String titles(Totals t) {
        var got = new ArrayList<String>();
        if (t.topGrenade() > 0) got.add("最佳掷弹兵");
        if (t.topMelee() > 0) got.add("刀锋战士");
        if (t.topHeadshot() > 0) got.add("猎头者");
        if (t.topFirstKill() > 0) got.add("先声夺人");
        if (t.topMultiKill() > 0) got.add("陆战英豪");
        if (t.topClutch() > 0) got.add("残局大师");
        if (t.topAdr() > 0) got.add("橘雪莉奖");
        if (t.topTk() > 0) got.add("队友杀手");
        if (t.allRounder() > 0) got.add("全能战士");
        if (t.topSniper() > 0) got.add("神射手");
        if (t.topPlant() > 0) got.add("爆破专家");
        if (t.topDefuse() > 0) got.add("拆弹专家");
        if (t.clutchDefuses() > 0) got.add("救火英雄 " + t.clutchDefuses() + " 次");
        return got.isEmpty() ? "无" : String.join("、", got);
    }

    static Totals totals(Map<Mode, Totals> byMode, Mode mode) {
        if (mode != null) return byMode.getOrDefault(mode, Totals.EMPTY);
        return byMode.entrySet().stream()
                .filter(entry -> entry.getKey().isCompetitive())
                .map(Map.Entry::getValue)
                .reduce(Totals.EMPTY, Totals::plus);
    }

    static boolean matchesFilter(Mode filter, Mode entryMode) {
        return filter == null ? entryMode.isCompetitive() : entryMode == filter;
    }

    private static String ratio(Totals stats) {
        return stats.deaths() == 0 ? (stats.kills() == 0 ? "0.00" : "—（零死亡）")
                : String.format(Locale.ROOT, "%.2f", (double) stats.kills() / stats.deaths());
    }

    private static ItemStack icon(Mode option, ServerPlayer viewer) {
        // 与大厅模式选择共用同一套图标；战绩数据卡片另行使用其它物品，避免重复。
        return switch (option) {
            case BOMB -> new ItemStack(LobbyMenu.Mode.BOMB.icon());
            case TEAM_DEATHMATCH -> new ItemStack(LobbyMenu.Mode.TEAM_DM.icon());
            case DEATHMATCH -> new ItemStack(LobbyMenu.Mode.SOLO_DM.icon());
            case CHALLENGE -> new ItemStack(LobbyMenu.Mode.PVE.icon());
        };
    }

    static int openMatch(ServerPlayer player, int index) {
        SELECTED.put(player.connection, index);
        return open(player, Map.of(), current(player), 5);
    }

    static int openRecent(ServerPlayer player, int page) {
        RECENT_PAGE.put(player.connection, Math.max(0, page));
        return open(player, Map.of(), current(player), 4);
    }

    private static ShopDefinition recentList(ServerPlayer viewer, Mode mode) {
        var entries = new ArrayList<ShopDefinition.ShopEntry>();
        entries.add(nav(0, Items.BARRIER, "返回", "回到总览", "cs2history page 1"));
        entries.add(selector(2, "all", "全部", mode == null, new ItemStack(Items.COMPASS), 4));
        int button = 3;
        for (var option : Mode.values()) entries.add(selector(button++, option.id, option.label, option == mode, icon(option, viewer), 4));
        var all = MatchHistory.recentMatches(viewer.getServer(), target(viewer).uuid());
        var filtered = new ArrayList<Integer>();
        for (int i = 0; i < all.size(); i++) {
            if (matchesFilter(mode, all.get(i).mode())) filtered.add(i);
        }
        int page = RECENT_PAGE.getOrDefault(viewer.connection, 0);
        int from = page * 18;
        int slot = 9;
        for (int i = from; i < filtered.size() && slot <= 26; i++) {
            int index = filtered.get(i);
            var recent = all.get(index);
            var t = recent.totals();
            String time = java.time.Instant.ofEpochMilli(recent.time())
                    .atZone(java.time.ZoneId.systemDefault())
                    .format(java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm"));
            entries.add(nav(slot++, Items.PAPER, recent.mode().label + "  " + time,
                    "击杀 " + t.kills() + "  AI " + t.botKills() + "  死亡 " + t.deaths(), "cs2history match " + index));
        }
        if (filtered.isEmpty()) entries.add(card(11, Items.PAPER, "暂无比赛记录", "打完一局并结算后会出现"));
        if (page > 0) entries.add(nav(27, Items.ARROW, "上一页", "第 " + page + " 页", "cs2history recentpage " + (page - 1)));
        if (from + 18 < filtered.size()) entries.add(nav(35, Items.ARROW, "下一页", "第 " + (page + 2) + " 页", "cs2history recentpage " + (page + 1)));
        return new ShopDefinition(RECENT_ID, "个人战绩 · 最近比赛", 4, -1, entries);
    }

    private static ShopDefinition recentDetail(ServerPlayer viewer, Mode mode) {
        var entries = new ArrayList<ShopDefinition.ShopEntry>();
        entries.add(nav(0, Items.BARRIER, "返回", "回到最近比赛", "cs2history page 4"));
        int index = SELECTED.getOrDefault(viewer.connection, 0);
        var list = MatchHistory.recentMatches(viewer.getServer(), target(viewer).uuid());
        if (index >= list.size()) {
            entries.add(card(11, Items.PAPER, "记录不存在", "返回上一页重新选择"));
            return new ShopDefinition(RECENT_DETAIL_ID, "个人战绩 · 比赛结算", 4, -1, entries);
        }
        var recent = list.get(index);
        var t = recent.totals();
        String time = java.time.Instant.ofEpochMilli(recent.time())
                .atZone(java.time.ZoneId.systemDefault())
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
        entries.add(card(4, Items.CLOCK, time, recent.mode().label,
                "预设 · " + recent.preset() + (recent.standard() ? "（标准）" : "（自定义）")));
        entries.add(t.botKills() > 0
                ? card(10, Items.IRON_SWORD, "击杀与死亡",
                        "击杀 " + t.kills() + "    AI " + t.botKills() + "    死亡 " + t.deaths(),
                        "总击杀 " + (t.kills() + t.botKills()) + "    K/D  " + ratio(t))
                : card(10, Items.IRON_SWORD, "击杀与死亡",
                        "击杀 " + t.kills() + "    AI " + t.botKills() + "    死亡 " + t.deaths(), "K/D  " + ratio(t)));
        entries.add(card(12, Items.IRON_HELMET, "爆头",
                "爆头 " + t.headshotKills() + "    爆头率 " + percent(t.headshotKills(), Math.max(0, t.kills()))));
        if (recent.mode() != Mode.BOMB) {
            var details = recent.details();
            if (!details.isEmpty()) {
                int rank = details.getInt("Rank");
                entries.add(card(14, Items.GOLDEN_HELMET, "名次", rank > 0 ? List.of("1st", "2nd", "3rd").get(rank - 1) : "—",
                        "得分 " + details.getInt("Score"), "最长连杀 " + details.getInt("Streak"),
                        "单次存活 2K " + details.getInt("Multi2K") + " · 3K " + details.getInt("Multi3K")
                                + " · 4K " + details.getInt("Multi4K") + " · 5K+ " + details.getInt("Multi5K")));
                entries.add(card(16, Items.CLOCK, "生存",
                        "复活 " + details.getInt("Respawns") + " 次", "存活合计 " + details.getInt("AliveSeconds") + " 秒",
                        "最长存活 " + details.getInt("LongestLife") + " 秒"));
                entries.add(card(19, Items.MAP, "结算",
                        details.getString("Reason"), "比赛 " + details.getInt("Duration") + " 秒",
                        "参赛 " + details.getInt("Players") + " 人" + (details.getInt("Bots") > 0
                                ? " · Bot " + details.getInt("Bots") : "") + (details.getBoolean("LateJoin") ? " · 中途加入" : "")));
                String team = details.getString("Team");
                String firstKill = details.getString("FirstKill");
                if (!team.isEmpty()) {
                    entries.add(card(29, Items.SHIELD, team + " 队",
                            details.getString("TeamScore"), "队伍名次 " + details.getInt("TeamRank"),
                            "队伍阵亡 " + details.getInt("TeamDeaths") + " · 队伍 TK " + details.getInt("TeamTk"),
                            "首杀 " + (firstKill.isEmpty() ? "—" : firstKill), "个人 TK 扣票 " + details.getInt("TkPenalty")));
                } else if (details.getBoolean("HasTickets")) {
                    entries.add(card(29, Items.PAPER, "票数", "结算剩余 " + details.getInt("Tickets"),
                            details.getBoolean("NoSurvivors") ? "本场无人生还" : "票数结算"));
                }
                String awards = details.getString("Awards");
                entries.add(card(33, Items.NETHER_STAR, "本场称号", awards.isEmpty() ? "—" : awards));
            }
            entries.add(card(21, Items.BLAZE_POWDER, "伤害", "总伤害 " + Math.round(t.totalDamage()),
                    "最远击杀 " + String.format(Locale.ROOT, "%.1f 格", details.getDouble("LongestKill"))));
            entries.add(card(23, Items.SNOWBALL, "击杀方式",
                    "投掷物 " + t.grenadeKills() + "    近战 " + t.meleeKills(), "TK " + t.teamKills()));
            entries.add(accuracy(25, t.weapons()));
            entries.add(nav(31, Items.DIAMOND, "武器种类", "本场使用 " + t.weapons().entries().size() + " 种，点击查看",
                    "cs2history matchweapons " + index));
            return new ShopDefinition(RECENT_DETAIL_ID, "个人战绩 · 比赛结算", 4, -1, entries);
        }
        if (recent.details().contains("Respawns")) {
            var details = recent.details();
            entries.add(card(27, Items.CLOCK, "生存", "复活 " + details.getInt("Respawns") + " 次",
                    "存活合计 " + details.getInt("AliveSeconds") + " 秒", "最长存活 " + details.getInt("LongestLife") + " 秒"));
        }
        entries.add(card(14, Items.ARROW, "首杀与首死", "首杀 " + t.firstKills() + "    首死 " + t.firstDeaths()));
        entries.add(card(16, Items.DIAMOND_SWORD, "多杀",
                "2K " + t.multi2k() + "    3K " + t.multi3k(), "4K " + t.multi4k() + "    ACE " + t.ace()));
        entries.add(card(19, Items.TOTEM_OF_UNDYING, "残局",
                "1v1 " + t.clutch1v1Wins() + "/" + t.clutch1v1Attempts(),
                "1v2 " + t.clutch1v2Wins() + "/" + t.clutch1v2Attempts(),
                "1v3 " + t.clutch1v3Wins() + "/" + t.clutch1v3Attempts(),
                "1v4+ " + t.clutch1v4PlusWins() + "/" + t.clutch1v4PlusAttempts()));
        if (mode == Mode.BOMB) {
            String adr = t.roundsPlayed() == 0 ? "0.0" : String.format(Locale.ROOT, "%.1f", t.totalDamage() / t.roundsPlayed());
            entries.add(card(21, Items.BLAZE_POWDER, "伤害", "ADR " + adr, "总伤害 " + Math.round(t.totalDamage())));
        } else {
            entries.add(card(21, Items.BLAZE_POWDER, "伤害", "总伤害 " + Math.round(t.totalDamage()), "AI 击杀 " + t.botKills()));
        }
        entries.add(card(23, Items.SNOWBALL, "击杀方式",
                "投掷物 " + t.grenadeKills() + "    近战 " + t.meleeKills(), "TK " + t.teamKills()));
        entries.add(accuracy(25, t.weapons()));
        if (mode == Mode.BOMB) entries.add(card(29, Items.MAP, "回合", "胜 " + t.roundWins() + "    负 " + t.roundLosses()));
        entries.add(nav(31, Items.DIAMOND, "武器种类", "本场使用 " + t.weapons().entries().size() + " 种，点击查看", "cs2history matchweapons " + index));
        entries.add(card(33, Items.NETHER_STAR, "本场称号", titles(t)));
        return new ShopDefinition(RECENT_DETAIL_ID, "个人战绩 · 比赛结算", 4, -1, entries);
    }

    static int openWeapons(ServerPlayer player) {
        WEAPON_MATCH.remove(player.connection);
        return openWeaponPage(player, 0);
    }

    static int openWeaponPage(ServerPlayer player, int page) {
        WEAPON_PAGE.put(player.connection, Math.max(0, page));
        return open(player, MatchHistory.totalsOf(player, target(player).uuid()), current(player), 3);
    }

    static int openMatchWeapons(ServerPlayer player, int index) {
        WEAPON_MATCH.put(player.connection, index);
        return openWeaponPage(player, 0);
    }

    private static ItemStack hideTooltip(ItemStack stack) {
        stack.set(DataComponents.ATTRIBUTE_MODIFIERS, new ItemAttributeModifiers(List.of(), false));
        return stack;
    }

    private static ItemStack weaponStack(String key) {
        if (WEAPON_LOOKUP == null) {
            var map = new java.util.HashMap<String, ItemStack>();
            for (var def : ShopLoader.all().values()) {
                for (var entry : def.entries()) {
                    var stack = entry.display();
                    if (stack == null || stack.isEmpty()) continue;
                    var custom = stack.get(DataComponents.CUSTOM_DATA);
                    String gunId = custom == null ? null : custom.copyTag().getString("GunId");
                    if (gunId != null && !gunId.isEmpty()) map.putIfAbsent(gunId, stack);
                    String grenadeId = custom == null ? "" : custom.copyTag().getString("cs2_util");
                    if (!grenadeId.isEmpty()) map.putIfAbsent(grenadeId.contains(":") ? grenadeId : "cs2:" + grenadeId, stack);
                    var itemId = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
                    map.putIfAbsent(itemId, stack);
                }
            }
            WEAPON_LOOKUP = map;
        }
        var found = WEAPON_LOOKUP.get(key);
        if (found != null) return hideTooltip(found.copy());
        var fallback = new ItemStack(Items.PAPER);
        fallback.set(DataComponents.CUSTOM_NAME, Component.literal(key));
        return fallback;
    }

    private static ShopDefinition weapons(ServerPlayer viewer, Map<Mode, Totals> byMode, Mode mode) {
        int matchIndex = WEAPON_MATCH.getOrDefault(viewer.connection, -1);
        Totals stats;
        boolean fromMatch = false;
        if (matchIndex >= 0) {
            var list = MatchHistory.recentMatches(viewer.getServer(), target(viewer).uuid());
            stats = matchIndex < list.size() ? list.get(matchIndex).totals() : Totals.EMPTY;
            fromMatch = true;
        } else {
            stats = totals(byMode, mode);
        }
        var entries = new ArrayList<ShopDefinition.ShopEntry>();
        entries.add(nav(0, Items.BARRIER, "返回", fromMatch ? "回到比赛结算" : "回到细节", fromMatch ? "cs2history page 5" : "cs2history page 2"));
        if (!fromMatch) {
            entries.add(selector(2, "all", "全部", mode == null, new ItemStack(Items.COMPASS), 3));
            int b = 3;
            for (var option : Mode.values()) entries.add(selector(b++, option.id, option.label, option == mode, icon(option, viewer), 3));
        }
        var uses = new ArrayList<>(stats.weapons().entries().entrySet());
        uses.sort(Comparator.comparing((Map.Entry<String, WeaponHistory.Weapon> e) -> e.getValue().kind())
                .thenComparing(Comparator.comparingLong((Map.Entry<String, WeaponHistory.Weapon> e) -> e.getValue().displayUses()).reversed())
                .thenComparing(Map.Entry::getKey));
        long total = uses.stream().map(Map.Entry::getValue).filter(w -> w.kind() == WeaponHistory.Kind.GUN)
                .mapToLong(WeaponHistory.Weapon::displayUses).sum();
        int page = WEAPON_PAGE.getOrDefault(viewer.connection, 0);
        int from = page * 18;
        int slot = 9;
        for (int i = from; i < uses.size() && slot <= 26; i++) {
            var entry = uses.get(i);
            var display = weaponStack(entry.getKey());
            display.set(DataComponents.LORE, new ItemLore(weaponLore(entry.getValue(), total).stream()
                    .map(line -> (Component) Component.literal(line).withStyle(ChatFormatting.GRAY)).toList()));
            entries.add(new ShopDefinition.ShopEntry(slot++, display, List.of(), List.of(), 0, ""));
        }
        if (uses.isEmpty()) entries.add(card(9, Items.PAPER, "暂无武器记录", "打一场比赛后就会出现在这里"));
        if (page > 0) entries.add(nav(27, Items.ARROW, "上一页", "第 " + page + " 页", "cs2history weaponpage " + (page - 1)));
        if (from + 18 < uses.size()) entries.add(nav(35, Items.ARROW, "下一页", "第 " + (page + 2) + " 页", "cs2history weaponpage " + (page + 1)));
        return new ShopDefinition(WEAPON_ID, "个人战绩 · 武器", 4, -1, entries);
    }

    private static ShopDefinition.ShopEntry accuracy(int slot, WeaponHistory weapons) {
        long shots = weapons.shots();
        long hits = weapons.gunHits();
        return card(slot, Items.TARGET, "命中率", "开枪 " + shots + " 发", "命中敌人 " + hits + " 次",
                "命中率 " + percent(hits, shots));
    }

    private static String percent(long numerator, long denominator) {
        return denominator == 0 ? "0%" : String.format(Locale.ROOT, "%.1f%%", numerator * 100.0 / denominator);
    }

    private static List<String> weaponLore(WeaponHistory.Weapon weapon, long totalUses) {
        String kills = "击杀 " + weapon.kills() + " 人";
        String hits = "命中 " + weapon.hits() + " 次";
        if (weapon.kind() == WeaponHistory.Kind.MELEE) return List.of(kills, hits);

        if (weapon.kind() == WeaponHistory.Kind.LEGACY) return List.of("旧记录命中 " + weapon.uses() + " 次");
        if (weapon.flash()) return List.of("投掷 " + weapon.uses() + " 次",
                "有效致盲 " + weapon.flashHits() + " 人次",
                String.format(Locale.ROOT, "累计致盲 %.1f 秒", weapon.flashTicks() / 20.0));

        var lines = new ArrayList<String>();
        if (weapon.kind() == WeaponHistory.Kind.GUN) {
            if (weapon.carriedRounds() >= 0) {
                lines.add("开局携带 " + weapon.carriedRounds() + " 回合");
                lines.add("携带占比 " + percent(weapon.carriedRounds(), totalUses));
            } else {
                lines.add("暂无开局携带记录");
            }
        } else {
            lines.add("投掷 " + weapon.uses() + " 次");
        }
        lines.add(kills);
        if (weapon.kind() == WeaponHistory.Kind.GUN) {
            lines.add("开枪 " + weapon.shots() + " 发");
            lines.add("命中率 " + percent(weapon.hits(), weapon.shots()));
            lines.add("爆头率 " + percent(weapon.headshots(), weapon.hits()));
        } else {
            lines.add(hits);
            lines.add(weapon.damage() < 0 ? "暂无伤害量记录"
                    : String.format(Locale.ROOT, "伤害量 %.1f", weapon.damage()));
        }
        return lines;
    }

    private static ShopDefinition.ShopEntry selector(int slot, String id, String label, boolean selected, ItemStack icon, int page) {
        var display = icon.copy();
        if (selected) display.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        display.set(DataComponents.CUSTOM_NAME, Component.literal(label + (selected ? "（当前）" : ""))
                .withStyle(selected ? ChatFormatting.GREEN : ChatFormatting.WHITE));
        if ("all".equals(id)) {
            display.set(DataComponents.LORE, new ItemLore(List.of(
                    Component.literal("仅含爆破与死斗，不含 PvE").withStyle(ChatFormatting.GRAY))));
        }
        return new ShopDefinition.ShopEntry(slot, display, List.of("cs2history mode " + id + " " + page), List.of(), 0, "");
    }

    private static ShopDefinition.ShopEntry nav(int slot, net.minecraft.world.item.Item item, String label, String hint, String command) {
        var display = new ItemStack(item);
        display.set(DataComponents.ATTRIBUTE_MODIFIERS, new ItemAttributeModifiers(List.of(), false));
        display.set(DataComponents.CUSTOM_NAME, Component.literal(label).withStyle(ChatFormatting.AQUA));
        display.set(DataComponents.LORE, new ItemLore(List.of(Component.literal(hint).withStyle(ChatFormatting.GRAY))));
        return new ShopDefinition.ShopEntry(slot, display, List.of(command), List.of(), 0, "");
    }

    private static ShopDefinition.ShopEntry card(int slot, net.minecraft.world.item.Item item, String label, String... values) {
        var display = new ItemStack(item);
        display.set(DataComponents.ATTRIBUTE_MODIFIERS, new ItemAttributeModifiers(List.of(), false));
        display.set(DataComponents.CUSTOM_NAME, Component.literal(label).withStyle(ChatFormatting.GOLD));
        var lore = new ArrayList<Component>(values.length);
        for (String value : values) lore.add(Component.literal(value).withStyle(ChatFormatting.GRAY));
        display.set(DataComponents.LORE, new ItemLore(lore));
        return new ShopDefinition.ShopEntry(slot, display, List.of(), List.of(), 0, "");
    }
}
