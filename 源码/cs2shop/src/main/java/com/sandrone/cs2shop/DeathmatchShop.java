package com.sandrone.cs2shop;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.scores.ScoreHolder;

final class DeathmatchShop {
    private static final Set<String> PAGES = Set.of("main", "pistols", "smg", "rifles", "shotguns", "dmr", "mg", "sniper");
    private static final String PREFIX = "deathmatch/";
    private static final String CHALLENGE = "challenge/";
    private static final String SWITCH = "cs2shop switch cs2:";

    private DeathmatchShop() {}

    static boolean isPage(ResourceLocation id) {
        return id.getNamespace().equals("cs2") && (id.getPath().startsWith(PREFIX) || challengePage(id));
    }

    static boolean challengePage(ResourceLocation id) {
        return id.getNamespace().equals("cs2") && id.getPath().startsWith(CHALLENGE);
    }

    static boolean challengeRunning(ServerPlayer player) {
        return score(player, ScoreHolder.forNameOnly("#state"), "cs2_state") == 9;
    }

    static boolean challengeAllowed(ServerPlayer player) {
        return player.isAlive() && !player.isSpectator() && challengeRunning(player)
                && score(player, player, "cs2_pve") == 1
                && score(player, ScoreHolder.forNameOnly("#shop"), "cs2_pve") == 1;
    }

    static boolean menuAllowed(ServerPlayer player, ResourceLocation id) {
        return challengePage(id) ? challengeAllowed(player) : allowed(player);
    }

    static boolean isRunning(ServerPlayer player) {
        return score(player, ScoreHolder.forNameOnly("#state"), "cs2_state") == 8;
    }

    static boolean allowed(ServerPlayer player) {
        return player.isAlive() && !player.isSpectator() && isRunning(player)
                && score(player, player, "cs2_dm") == 1;
    }

    static ShopDefinition page(ResourceLocation id) {
        boolean challenge = challengePage(id);
        String prefix = challenge ? CHALLENGE : PREFIX;
        String page = id.getPath().substring(prefix.length());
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
                    entries.add(copy(item, SWITCH + prefix + command.substring(SWITCH.length()), "点击查看"));
                } else if (!page.equals("main") && command.startsWith("function cs2:shop/items/")) {
                    entries.add(copy(item, command, challenge ? challengePrice(item) : "免费领取"));
                }
            }
        }
        if (challenge && page.equals("main")) {
            entries.add(supply(37, new ItemStack(Items.IRON_CHESTPLATE), "补给护甲", "armor", 280));
            entries.add(supply(43, new ItemStack(Items.ARROW), "枪械弹药", "ammo", 100));
        }
        String label = challenge ? "挑战补给" : "死斗商店";
        String title = page.equals("main") ? label : original.title().replaceFirst("^商店", label);
        return new ShopDefinition(id, title, original.rows(), challenge ? original.balanceSlot() : -1, entries);
    }

    private static String challengePrice(ShopDefinition.ShopEntry item) {
        var lore = item.display().get(DataComponents.LORE);
        if (lore != null) {
            for (var line : lore.lines()) {
                String text = line.getString();
                if (text.startsWith("价格 $")) return text.substring("价格 $".length()) + " 积分";
            }
        }
        return "消耗挑战积分";
    }

    private static ShopDefinition.ShopEntry supply(int slot, ItemStack icon, String name, String item, int cost) {
        icon.set(DataComponents.CUSTOM_NAME, Component.literal(name));
        icon.set(DataComponents.LORE, new ItemLore(List.of(Component.literal(cost + " 积分"))));
        return new ShopDefinition.ShopEntry(slot, icon, List.of("cs2challenge supply " + item), List.of(), 0, "");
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
