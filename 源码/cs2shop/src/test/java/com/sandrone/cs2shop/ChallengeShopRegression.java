package com.sandrone.cs2shop;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;

public final class ChallengeShopRegression {
    private static void check(boolean pass, String label) {
        if (!pass) throw new AssertionError(label);
    }

    private static void reject(ChallengeCatalog.Resources files, String label) throws IOException {
        try {
            ChallengeCatalog.load(files);
            throw new AssertionError(label);
        } catch (IllegalArgumentException expected) {
            // Malformed or ambiguous stock cannot be offered.
        }
    }

    // Use a vanilla stand-in for the optional mod registry, keeping the real names, keys and custom data.
    private static String standIn(String text) {
        return text.replace("tacz:modern_kinetic_gun", "minecraft:paper");
    }

    private static void menu(ChallengeCatalog.Resources files, List<ChallengeCatalog.Offer> offers) throws Exception {
        net.neoforged.fml.loading.LoadingModList.of(List.of(), List.of(), List.of(), new java.util.ArrayList<>(), Map.of());
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        for (var category : List.of("pistols", "smg", "rifles", "shotguns", "dmr", "mg", "sniper")) {
            var id = ResourceLocation.fromNamespaceAndPath("cs2", "test_" + category);
            var json = JsonParser.parseString(standIn(files.read("shop/" + id.getPath() + ".json"))).getAsJsonObject();
            ShopLoader.all().put(id, ShopDefinition.fromJson(id, json));
        }
        ChallengeShop.install(offers);
        var menu = ChallengeShop.page(1);
        check(menu.rows() == 6 && menu.balanceSlot() == 49 && menu.entries().size() == 18, "layout");
        var grid = new net.minecraft.world.SimpleContainer(54);
        for (var row : menu.entries()) grid.setItem(row.slot(), row.display().copy());
        ChallengeShop.decorate(grid, 1);
        for (int slot = 0; slot < 54; slot++) check(!grid.getItem(slot).isEmpty(), "unrendered slot " + slot);
        for (int slot = 23; slot <= 26; slot++) {
            int price = new int[]{100, 280, 180, 600}[slot - 23];
            check(grid.getItem(slot).get(DataComponents.LORE).lines().get(1).getString().equals(price + " 积分"), "service price");
        }
        check(menu.entryAt(21).display().getHoverName().getString().equals("M16A4（全息）"), "A06 category name");
        var registries = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        for (var offer : offers) {
            var entry = menu.entryAt(offer.slot());
            var source = ShopLoader.all().values().stream().flatMap(page -> page.entries().stream())
                    .filter(row -> row.commands().equals(List.of("function cs2:test_items/" + offer.source())))
                    .findFirst().orElseThrow();
            check(entry.display().getHoverName().equals(source.display().getHoverName()), "original name");
            check(entry.commands().isEmpty() && entry.group().isEmpty() && entry.requiresTeam() == 0, "fixed button");
            var lore = entry.display().get(DataComponents.LORE).lines();
            check(lore.get(1).getString().equals(offer.cost() + " 积分"), "price");
            check(lore.get(2).getString().contains("解锁") == (offer.unlock() > 1), "lock label");
            var stack = ChallengeShop.delivery(registries, standIn(offer.item()), entry.display());
            check(stack.get(DataComponents.CUSTOM_DATA).copyTag()
                    .getBoolean(offer.primary() ? "cs2_primary_gun" : "cs2_secondary_gun"), "delivery channel");
        }
        try {
            ChallengeShop.delivery(registries, standIn(offers.get(0).item()), menu.entryAt(offers.get(1).slot()).display());
            throw new AssertionError("mismatched item");
        } catch (IllegalArgumentException expected) {
            // The registry item alone cannot distinguish two products.
        }
    }

    public static void main(String[] args) throws Exception {
        Path root = Path.of(args[0]);
        ChallengeCatalog.Resources files = key -> Files.readString(root.resolve(key));
        var offers = ChallengeCatalog.load(files);
        int[] prices = {500, 700, 750, 1100, 1350, 1450, 2050, 2350, 2250, 3300, 3150, 2850, 250, 680};
        int[] waves = {1, 1, 1, 3, 3, 3, 5, 5, 5, 8, 8, 8, 1, 3};
        check(offers.size() == 14, "14 offers");
        for (var offer : offers) {
            int i = Integer.parseInt(offer.sku().substring(1)) - 1 + (offer.primary() ? 0 : 12);
            check(offer.cost() == prices[i], "challenge price " + i);
            check(!offer.unlocked(waves[i] - 1) && offer.unlocked(waves[i]) && offer.unlocked(111), "unlock " + i);
            check(offer.item().contains(offer.primary() ? "cs2_primary_gun:1b" : "cs2_secondary_gun:1b"), "template " + i);
        }
        for (String field : List.of("slot", "source", "cost", "sku", "unlock")) {
            var data = JsonParser.parseString(files.read("challenge/shop.json")).getAsJsonObject();
            var rows = data.getAsJsonArray("stock");
            var second = rows.get(1).getAsJsonObject();
            if (field.equals("cost") || field.equals("unlock")) second.addProperty(field, 0);
            else second.add(field, rows.get(0).getAsJsonObject().get(field));
            reject(key -> key.equals("challenge/shop.json") ? data.toString() : files.read(key), "invalid " + field);
        }
        reject(key -> key.endsWith(".mcfunction") ? "" : files.read(key), "missing template");
        reject(key -> key.endsWith(".mcfunction") ? files.read(key) + "\n" + files.read(key) : files.read(key),
                "duplicate template");
        reject(key -> files.read(key).replace("buy_gun primary ", "buy_gun secondary "), "wrong channel");
        var window = new ChallengeCatalog.Window(1, 3, 500);
        check(window.active(499) && !window.active(500) && !window.active(501), "rest closes on time");
        check(!window.equals(new ChallengeCatalog.Window(2, 3, 500)), "different session");
        check(!window.equals(new ChallengeCatalog.Window(1, 4, 600)), "different rest");
        check(!new ChallengeCatalog.Window(1, 0, 500).active(499), "disabled");
        check(ChallengeCatalog.currentClick(92, 90, 90), "timer update");
        check(!ChallengeCatalog.currentClick(92, 90, 89), "stale confirmation");
        check(!ChallengeCatalog.currentClick(92, 90, 93), "future revision");
        check(ChallengeCatalog.currentClick(1, 32767, 0) && !ChallengeCatalog.currentClick(1, 32767, 32766), "wrap");
        check(ChallengeCatalog.balanceAfter(600, 0, 500) == 100, "half start");
        check(ChallengeCatalog.balanceAfter(600, 0, 700) == -1, "insufficient");
        check(ChallengeCatalog.balanceAfter(860, 490, 1350) == 0, "discount");
        ChallengeTradeRegression.verify();
        int active = 512, ready = active | 16 | 256;
        check(ChallengeShop.unavailable(26, 3, ready, 0, false).isEmpty(), "reroll available");
        for (int mask : new int[]{32, 64, 128})
            check(!ChallengeShop.unavailable(26, 3, ready | mask, active, false).isEmpty(), "reroll blocked");
        check(!ChallengeShop.unavailable(26, 4, ready, active, false).isEmpty(), "non-perk wave");
        for (int slot = 23; slot <= 25; slot++) {
            check(ChallengeShop.unavailable(slot, 1, active, active, true).isEmpty(), "gift");
            check(!ChallengeShop.unavailable(slot, 1, active, 0, true).isEmpty(), "offline target");
            check(!ChallengeShop.unavailable(slot, 1, active, active | (1 << (slot - 23)), true).isEmpty(), "claimed");
            check(!ChallengeShop.unavailable(slot, 1, active | 8, active, true).isEmpty(), "gift used");
            check(ChallengeShop.unavailable(slot, 1, active | 8, active, false).isEmpty(), "self");
        }
        for (int slot : new int[]{32, 33, 34, 35, 46, 52, 53})
            check(ChallengeShop.button(slot), "interactive slot " + slot);
        check(ChallengeCatalog.balanceAfter(Integer.MAX_VALUE, 700, 500) == Integer.MAX_VALUE, "overflow");
        check(GunPurchase.targetSlot(List.of(), -1) == -1, "full inventory");
        check(GunPurchase.targetSlot(List.of(40), -1) == -1, "reserved offhand");
        check(GunPurchase.targetSlot(List.of(3, 40), -1) == 3, "full inventory exchange");
        check(GunPurchase.targetSlot(List.of(), 7) == 7, "free slot");
        menu(files, offers);
        System.out.println("Challenge shop regression passed (14 menu and delivery checks with vanilla placeholder)");
    }
}
