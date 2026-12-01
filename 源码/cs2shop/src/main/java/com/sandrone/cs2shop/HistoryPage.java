package com.sandrone.cs2shop;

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

    static ShopDefinition definition(Map<Mode, Totals> byMode, Mode mode) {
        var stats = mode == null ? byMode.values().stream().reduce(Totals.EMPTY, Totals::plus)
                : byMode.getOrDefault(mode, Totals.EMPTY);
        String ratio = stats.deaths() == 0 ? (stats.kills() == 0 ? "0.00" : "—（零死亡）")
                : String.format(Locale.ROOT, "%.2f", (double) stats.kills() / stats.deaths());
        var entries = new ArrayList<ShopDefinition.ShopEntry>();
        entries.add(selector(0, "all", "全部", mode == null, null));
        int button = 2;
        for (var option : Mode.values()) entries.add(selector(button++, option.id, option.label, option == mode, icon(option)));
        entries.add(card(11, Items.BOOK, "参赛场次", "已结算 " + stats.matches() + " 场"));
        entries.add(card(13, Items.IRON_SWORD, "击杀与死亡",
                "击杀 " + stats.kills() + "    死亡 " + stats.deaths(), "K/D  " + ratio));
        entries.add(card(15, Items.GOLDEN_HELMET, "击杀王", "获得 " + stats.topKills() + " 次"));
        if (mode == null || mode == Mode.BOMB) {
            entries.add(card(22, Items.MAP, "爆破回合胜负", "获胜 " + stats.roundWins() + "    落败 " + stats.roundLosses()));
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
        var display = new ItemStack(item);
        display.set(DataComponents.CUSTOM_NAME, Component.literal(label).withStyle(ChatFormatting.GOLD));
        var lore = new java.util.ArrayList<Component>(values.length);
        for (String value : values) lore.add(Component.literal(value).withStyle(ChatFormatting.GRAY));
        display.set(DataComponents.LORE, new ItemLore(lore));
        return new ShopDefinition.ShopEntry(slot, display, List.of(), List.of(), 0, "");
    }
}
