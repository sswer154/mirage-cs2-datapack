package com.sandrone.cs2shop;

import java.util.List;
import java.util.Locale;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;

final class HistoryPage {
    private static final ResourceLocation PAGE_ID = ResourceLocation.fromNamespaceAndPath("cs2", "career_history");

    private HistoryPage() {}

    static int open(ServerPlayer player, MatchHistory.Totals stats) {
        String ratio = stats.deaths() == 0 ? (stats.kills() == 0 ? "0.00" : "—（零死亡）")
                : String.format(Locale.ROOT, "%.2f", (double) stats.kills() / stats.deaths());
        var entries = List.of(
                card(11, Items.BOOK, "参赛场次", "已结算 " + stats.matches() + " 场"),
                card(13, Items.IRON_SWORD, "击杀与死亡",
                        "击杀 " + stats.kills() + "    死亡 " + stats.deaths(), "K/D  " + ratio),
                card(15, Items.GOLDEN_HELMET, "击杀王", "获得 " + stats.topKills() + " 次"),
                card(22, Items.MAP, "回合胜负", "获胜 " + stats.roundWins() + "    落败 " + stats.roundLosses()));
        return ShopCommand.open(player, new ShopDefinition(PAGE_ID, "个人战绩", 3, -1, entries));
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
