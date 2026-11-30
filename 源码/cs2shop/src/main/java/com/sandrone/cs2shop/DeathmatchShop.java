package com.sandrone.cs2shop;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.scores.ScoreHolder;

final class DeathmatchShop {
    private static final Set<String> PAGES = Set.of("main", "pistols", "smg", "rifles", "shotguns", "dmr", "mg", "sniper");
    private static final String PREFIX = "deathmatch/";
    private static final String SWITCH = "cs2shop switch cs2:";

    private DeathmatchShop() {}

    static boolean isPage(ResourceLocation id) {
        return id.getNamespace().equals("cs2") && id.getPath().startsWith(PREFIX);
    }

    static boolean isRunning(ServerPlayer player) {
        return score(player, ScoreHolder.forNameOnly("#state"), "cs2_state") == 8;
    }

    static boolean allowed(ServerPlayer player) {
        return player.isAlive() && !player.isSpectator() && isRunning(player)
                && score(player, player, "cs2_dm") == 1;
    }

    static ShopDefinition page(ResourceLocation id) {
        String page = id.getPath().substring(PREFIX.length());
        if (!PAGES.contains(page)) return null;
        var original = ShopLoader.get(ResourceLocation.fromNamespaceAndPath("cs2", page));
        if (original == null) return null;
        var entries = new ArrayList<ShopDefinition.ShopEntry>();
        for (var item : original.entries()) {
            if (item.commands().isEmpty()) {
                entries.add(item);
            } else if (item.commands().size() == 1) {
                String command = item.commands().getFirst();
                if (command.startsWith(SWITCH) && PAGES.contains(command.substring(SWITCH.length()))) {
                    entries.add(copy(item, SWITCH + PREFIX + command.substring(SWITCH.length()), "点击查看"));
                } else if (!page.equals("main") && command.startsWith("function cs2:shop/items/")) {
                    entries.add(copy(item, command, "免费领取"));
                }
            }
        }
        String title = page.equals("main") ? "死斗商店" : original.title().replaceFirst("^商店", "死斗商店");
        return new ShopDefinition(id, title, original.rows(), -1, entries);
    }

    private static ShopDefinition.ShopEntry copy(ShopDefinition.ShopEntry item, String command, String lore) {
        var display = item.display().copy();
        display.set(DataComponents.LORE, new ItemLore(List.of(Component.literal(lore))));
        return new ShopDefinition.ShopEntry(item.slot(), display, List.of(command), List.of(), 0, item.group());
    }

    private static int score(ServerPlayer player, ScoreHolder holder, String name) {
        var board = player.getScoreboard();
        var objective = board.getObjective(name);
        var score = objective == null ? null : board.getPlayerScoreInfo(holder, objective);
        return score == null ? 0 : score.value();
    }
}
