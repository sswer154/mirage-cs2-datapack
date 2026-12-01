package com.sandrone.cs2shop;

import com.sandrone.cs2shop.MatchHistory.DetailCategory;
import com.sandrone.cs2shop.MatchHistory.LastMatch;
import com.sandrone.cs2shop.MatchHistory.Mode;
import com.sandrone.cs2shop.MatchHistory.Totals;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;

final class HistoryPage {
    private static final ResourceLocation PAGE_ID = ResourceLocation.fromNamespaceAndPath("cs2", "career_history");
    private static final Map<ServerGamePacketListenerImpl, Mode> FILTERS = new WeakHashMap<>();

    private HistoryPage() {}

    static Mode current(ServerPlayer player) {
        return FILTERS.get(player.connection);
    }

    static int open(ServerPlayer player, Map<Mode, Totals> byMode, Mode mode) {
        if (mode == null) FILTERS.remove(player.connection);
        else FILTERS.put(player.connection, mode);
        var def = definition(byMode, mode);
        if (player.containerMenu instanceof ShopMenu menu && menu.displays(PAGE_ID) && menu.switchTo(def)) return 1;
        return ShopCommand.open(player, def);
    }

    static int openDetail(ServerPlayer player, Map<Mode, Totals> byMode, LastMatch lastMatch, DetailCategory category) {
        var def = detailDefinition(byMode, lastMatch, category, current(player));
        if (player.containerMenu instanceof ShopMenu menu && menu.displays(PAGE_ID) && menu.switchTo(def)) return 1;
        return ShopCommand.open(player, def);
    }

    static ShopDefinition definition(Map<Mode, Totals> byMode, Mode mode) {
        var stats = mode == null ? byMode.values().stream().reduce(Totals.EMPTY, Totals::plus)
                : byMode.getOrDefault(mode, Totals.EMPTY);
        String ratio = stats.deaths() == 0 ? (stats.kills() == 0 ? "0.00" : "—（零死亡）")
                : String.format(Locale.ROOT, "%.2f", (double) stats.kills() / stats.deaths());
        var entries = new ArrayList<ShopDefinition.ShopEntry>();
        entries.add(selector(0, "all", "全部", mode == null, null));
        int button = 2;
        for (var option : Mode.values()) entries.add(selector(button++, option.id, option.label, option == mode, icon(option)));
        entries.add(card(10, Items.BOOK, "参赛场次", "已结算 " + stats.matches() + " 场"));
        entries.add(card(12, Items.IRON_SWORD, "击杀与死亡",
                "击杀 " + stats.kills() + "    死亡 " + stats.deaths(), "K/D  " + ratio));
        entries.add(clickableCard(14, Items.GOLDEN_HELMET, "击杀王", "cs2history detail top_kills",
                "获得 " + stats.topKills() + " 次", "至少 3 杀参与评选 · 点击查看详情"));
        if (mode == null || mode == Mode.BOMB) {
            entries.add(card(16, Items.MAP, "爆破回合胜负", "获胜 " + stats.roundWins() + "    落败 " + stats.roundLosses()));
            entries.add(clickableCard(20, Items.FIRE_CHARGE, "最佳掷弹兵", "cs2history detail grenade",
                    "获得称号 " + stats.topGrenade() + " 次", "累计投掷物击杀 " + stats.grenadeKills(), "点击查看本局与累计详情"));
            entries.add(clickableCard(22, Items.NETHERITE_SWORD, "近战之王", "cs2history detail melee",
                    "获得称号 " + stats.topMelee() + " 次", "累计近战击杀 " + stats.meleeKills(), "点击查看本局与累计详情"));
            entries.add(clickableCard(24, Items.TARGET, "枪王之王", "cs2history detail headshot",
                    "获得称号 " + stats.topHeadshot() + " 次", "累计爆头击杀 " + stats.headshotKills(), "点击查看本局与累计详情"));
        }
        if (mode == null) {
            int slot = 28;
            for (var option : Mode.values()) {
                var part = byMode.getOrDefault(option, Totals.EMPTY);
                entries.add(card(slot, Items.PAPER, option.label, "场次 " + part.matches(),
                        "击杀 " + part.kills() + "    死亡 " + part.deaths()));
                slot += 2;
            }
        }
        return new ShopDefinition(PAGE_ID, "个人战绩", 4, -1, entries);
    }

    static ShopDefinition detailDefinition(Map<Mode, Totals> byMode, LastMatch last, DetailCategory category, Mode backMode) {
        var bomb = byMode.getOrDefault(Mode.BOMB, Totals.EMPTY);
        long careerMatches = bomb.matches();
        long careerKills = bomb.kills();
        long careerValue;
        long careerTitles;
        long lastValue;
        boolean lastWonTitle;
        Item icon;
        String metricLabel;
        switch (category) {
            case GRENADE -> {
                careerValue = bomb.grenadeKills();
                careerTitles = bomb.topGrenade();
                lastValue = last.grenadeKills();
                lastWonTitle = last.topGrenade();
                icon = Items.FIRE_CHARGE;
                metricLabel = "投掷物击杀";
            }
            case MELEE -> {
                careerValue = bomb.meleeKills();
                careerTitles = bomb.topMelee();
                lastValue = last.meleeKills();
                lastWonTitle = last.topMelee();
                icon = Items.NETHERITE_SWORD;
                metricLabel = "近战击杀";
            }
            case HEADSHOT -> {
                careerValue = bomb.headshotKills();
                careerTitles = bomb.topHeadshot();
                lastValue = last.headshotKills();
                lastWonTitle = last.topHeadshot();
                icon = Items.TARGET;
                metricLabel = "爆头击杀";
            }
            default -> {
                careerValue = bomb.kills();
                careerTitles = bomb.topKills();
                lastValue = last.kills();
                lastWonTitle = last.topKills();
                icon = Items.GOLDEN_HELMET;
                metricLabel = "总击杀";
            }
        }
        String share = careerKills == 0 ? "0.0%" : String.format(Locale.ROOT, "%.1f%%", careerValue * 100.0 / careerKills);
        var entries = new ArrayList<ShopDefinition.ShopEntry>();
        entries.add(card(4, icon, category.label,
                "累计获得称号 " + careerTitles + " 次",
                "累计" + metricLabel + " " + careerValue + "（占比 " + share + "）"));
        entries.add(card(11, Items.WRITABLE_BOOK, "最近一场爆破（本局数据）",
                metricLabel + " " + lastValue + "    本局总击杀 " + last.kills(),
                "本局是否获得称号：" + (lastWonTitle ? "是" : "否"),
                "回合胜负 " + last.roundWins() + " / " + last.roundLosses()));
        entries.add(card(15, Items.BOOK, "爆破历史累计",
                "已结算 " + careerMatches + " 场    总击杀 " + careerKills,
                "累计" + metricLabel + " " + careerValue,
                "累计获得「" + category.label + "」 " + careerTitles + " 次"));
        String backId = backMode == null ? "all" : backMode.id;
        entries.add(clickableCard(22, Items.ARROW, "返回个人战绩", "cs2history mode " + backId, "回到战绩总览"));
        return new ShopDefinition(PAGE_ID, "称号详情 · " + category.label, 3, -1, entries);
    }

    private static Item icon(Mode option) {
        return switch (option) {
            case BOMB -> Items.TNT;
            case CHALLENGE -> Items.ZOMBIE_HEAD;
            default -> null;
        };
    }

    private static ShopDefinition.ShopEntry selector(int slot, String id, String label, boolean selected, Item icon) {
        var display = new ItemStack(selected ? Items.LIME_STAINED_GLASS_PANE
                : icon != null ? icon : Items.GRAY_STAINED_GLASS_PANE);
        display.set(DataComponents.CUSTOM_NAME, Component.literal(label + (selected ? "（当前）" : ""))
                .withStyle(selected ? ChatFormatting.GREEN : ChatFormatting.WHITE));
        return new ShopDefinition.ShopEntry(slot, display, List.of("cs2history mode " + id), List.of(), 0, "");
    }

    private static ShopDefinition.ShopEntry card(int slot, Item item, String label, String... values) {
        return clickableCard(slot, item, label, null, values);
    }

    private static ShopDefinition.ShopEntry clickableCard(int slot, Item item, String label, String command, String... values) {
        var display = new ItemStack(item);
        display.set(DataComponents.CUSTOM_NAME, Component.literal(label).withStyle(ChatFormatting.GOLD));
        var lore = new java.util.ArrayList<Component>(values.length);
        for (String value : values) lore.add(Component.literal(value).withStyle(ChatFormatting.GRAY));
        display.set(DataComponents.LORE, new ItemLore(lore));
        List<String> commands = command == null || command.isEmpty() ? List.of() : List.of(command);
        return new ShopDefinition.ShopEntry(slot, display, commands, List.of(), 0, "");
    }
}
