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
    private static final Set<String> GRENADES = Set.of("he", "he_fast", "flash", "smoke", "fire", "impact");
    private static final String UTILITY_ITEM = "function cs2:shop/items/util_";
    private static final String TEST_ITEM = "function cs2:test_items/";
    private static final String SHOP_ITEM = "function cs2:shop/items/";
    private static final String DM_ITEM = "function cs2:deathmatch/shop/items/";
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
        return challengePage(id) ? id.equals(ChallengeShop.ID) && challengeAllowed(player) && ChallengeShop.active(player) : allowed(player);
    }

    static boolean isRunning(ServerPlayer player) {
        return score(player, ScoreHolder.forNameOnly("#state"), "cs2_state") == 8;
    }

    static boolean allowed(ServerPlayer player) {
        return player.isAlive() && !player.isSpectator() && isRunning(player)
                && score(player, player, "cs2_dm") == 1
                && score(player, player, "cs2_dm_shop") == 1;
    }

    private static ShopDefinition sourceMenu(String page) {
        var menu = ShopLoader.get(ResourceLocation.fromNamespaceAndPath("cs2", "test_" + page));
        return menu != null ? menu : ShopLoader.get(ResourceLocation.fromNamespaceAndPath("cs2", page));
    }

    private static String normalizeSwitchTarget(String rawTarget) {
        return rawTarget.startsWith("test_") ? rawTarget.substring("test_".length()) : rawTarget;
    }

    static ShopDefinition page(ServerPlayer player, ResourceLocation id) {
        if (challengePage(id)) return id.equals(ChallengeShop.ID) ? ChallengeShop.page(player) : null;
        String page = id.getPath().substring(PREFIX.length());
        if (page.equals("armor")) return armorPage(player, id);
        if (page.equals("utility")) return utilityPage(id);
        if (page.equals("weapons")) return weaponPage(player, id);
        if (page.equals("main")) return mainPage(id);
        if (!PAGES.contains(page)) return null;
        var original = sourceMenu(page);
        if (original == null) return null;
        var entries = new ArrayList<ShopDefinition.ShopEntry>();
        var state = ScoreHolder.forNameOnly("#state");
        int weapon = score(player, state, "cs2_dm_weapon");
        if (weapon != 0 && weapon != weaponCategory(page)) return null;
        for (var item : original.entries()) {
            if (item.commands().isEmpty()) {
                entries.add(item);
            } else if (item.commands().size() == 1) {
                String command = item.commands().getFirst();
                if (command.startsWith(SWITCH)) {
                    String next = normalizeSwitchTarget(command.substring(SWITCH.length()));
                    if (PAGES.contains(next)) {
                        if (next.equals("main")) next = "weapons";
                        if (weapon == 0 || next.equals("main") || next.equals("weapons") || weapon == weaponCategory(next)) {
                            entries.add(copy(item, SWITCH + PREFIX + next, "点击查看"));
                        }
                    }
                } else if (command.startsWith(TEST_ITEM)) {
                    String gunKey = command.substring(TEST_ITEM.length());
                    entries.add(copyDeathmatchWeapon(item, DM_ITEM + gunKey));
                } else if (command.startsWith(SHOP_ITEM)) {
                    entries.add(copy(item, command, "免费领取"));
                }
            }
        }
        String title = original.title().replaceFirst("^(?:训练|测试)?商店", "死斗商店");
        return new ShopDefinition(id, title, original.rows(), -1, entries);
    }

    private static ShopDefinition mainPage(ResourceLocation id) {
        return new ShopDefinition(id, "死斗商店", 6, -1, List.of(
                navigation(20, Items.CROSSBOW, "武器", "weapons"),
                navigation(22, Items.IRON_CHESTPLATE, "护甲", "armor"),
                navigation(24, Items.SNOWBALL, "投掷物", "utility")));
    }

    private static ShopDefinition weaponPage(ServerPlayer player, ResourceLocation id) {
        var original = sourceMenu("main");
        if (original == null) return null;
        var entries = new ArrayList<ShopDefinition.ShopEntry>();
        int weapon = score(player, ScoreHolder.forNameOnly("#state"), "cs2_dm_weapon");
        for (var item : original.entries()) {
            if (item.commands().size() != 1 || !item.commands().getFirst().startsWith(SWITCH)) continue;
            String page = normalizeSwitchTarget(item.commands().getFirst().substring(SWITCH.length()));
            if (weaponCategory(page) == 0 || weapon != 0 && weapon != weaponCategory(page)) continue;
            entries.add(copy(item, SWITCH + PREFIX + page, "点击查看"));
        }
        return categoryPage(id, "武器", entries);
    }

    private static ShopDefinition armorPage(ServerPlayer player, ResourceLocation id) {
        int armor = score(player, ScoreHolder.forNameOnly("#state"), "cs2_dm_armor");
        var entries = new ArrayList<ShopDefinition.ShopEntry>();
        if (armor == 0 || armor == 2) entries.add(dmSupply(20, Items.IRON_CHESTPLATE, "半甲", "armor_half"));
        if (armor == 0 || armor == 3) entries.add(dmSupply(24, Items.NETHERITE_CHESTPLATE, "全甲", "armor_full"));
        return categoryPage(id, "护甲", entries);
    }

    private static ShopDefinition utilityPage(ResourceLocation id) {
        var original = ShopLoader.get(ResourceLocation.fromNamespaceAndPath("cs2", "utility"));
        if (original == null) return null;
        var entries = new ArrayList<ShopDefinition.ShopEntry>();
        for (var item : original.entries()) {
            if (item.commands().size() != 1 || !item.commands().getFirst().startsWith(UTILITY_ITEM)) continue;
            String grenade = item.commands().getFirst().substring(UTILITY_ITEM.length());
            if (GRENADES.contains(grenade)) entries.add(copy(item, "function cs2:deathmatch/shop/" + grenade, "免费领取"));
        }
        return categoryPage(id, "投掷物", entries);
    }

    private static ShopDefinition categoryPage(ResourceLocation id, String title, ArrayList<ShopDefinition.ShopEntry> entries) {
        entries.add(navigation(49, Items.ARROW, "返回死斗商店", "main"));
        return new ShopDefinition(id, "死斗商店 · " + title, 6, -1, entries);
    }

    private static ShopDefinition.ShopEntry navigation(int slot, net.minecraft.world.item.Item item, String label, String target) {
        var icon = new ItemStack(item);
        icon.set(DataComponents.CUSTOM_NAME, Component.literal(label));
        return new ShopDefinition.ShopEntry(slot, icon, List.of(SWITCH + PREFIX + target), List.of(), 0, "");
    }

    private static int weaponCategory(String page) {
        return switch (page) {
            case "rifles" -> 1;
            case "smg" -> 2;
            case "sniper", "dmr" -> 3;
            case "shotguns" -> 4;
            case "mg" -> 5;
            case "pistols" -> 6;
            default -> 0;
        };
    }

    private static ShopDefinition.ShopEntry dmSupply(int slot, net.minecraft.world.item.Item item, String name, String id) {
        var icon = new ItemStack(item);
        icon.set(DataComponents.CUSTOM_NAME, Component.literal(name));
        icon.set(DataComponents.LORE, new ItemLore(List.of(Component.literal("免费领取"))));
        return new ShopDefinition.ShopEntry(slot, icon, List.of("function cs2:deathmatch/shop/" + id), List.of(), 0, "");
    }

    private static ShopDefinition.ShopEntry copyDeathmatchWeapon(ShopDefinition.ShopEntry item, String command) {
        var display = item.display().copy();
        var oldLore = display.get(DataComponents.LORE);
        var lines = new ArrayList<Component>();
        if (oldLore != null) {
            for (var line : oldLore.lines()) {
                String text = line.getString();
                if (!text.equals("测试 · 免费") && !text.equals("训练 · 免费")
                        && !text.startsWith("价格 $") && !text.equals("T 专属") && !text.equals("CT 专属")) {
                    lines.add(line);
                }
            }
        }
        lines.add(Component.literal("免费领取"));
        display.set(DataComponents.LORE, new ItemLore(lines));
        return new ShopDefinition.ShopEntry(item.slot(), display, List.of(command), List.of(), 0, item.group());
    }

    private static ShopDefinition.ShopEntry copy(ShopDefinition.ShopEntry item, String command, String lore) {
        var display = item.display().copy();
        display.set(DataComponents.LORE, new ItemLore(List.of(Component.literal(lore))));
        return new ShopDefinition.ShopEntry(item.slot(), display, List.of(command), List.of(), 0, item.group());
    }

    static int score(ServerPlayer player, ScoreHolder holder, String name) {
        var board = player.getScoreboard();
        var objective = board.getObjective(name);
        var score = objective == null ? null : board.getPlayerScoreInfo(holder, objective);
        return score == null ? 0 : score.value();
    }
}
