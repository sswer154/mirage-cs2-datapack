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
        check(menu.rows() == 6 && menu.balanceSlot() == 49 && menu.entries().size() == 19, "layout");
        var grid = new net.minecraft.world.SimpleContainer(54);
        for (var row : menu.entries()) grid.setItem(row.slot(), row.display().copy());
        ChallengeShop.decorate(grid, 1);
        for (int slot = 0; slot < 54; slot++) check(!grid.getItem(slot).isEmpty(), "unrendered slot " + slot);
        for (var row : Map.of(23, 500, 24, 280, 25, 180, 26, 300, 41, 1200).entrySet()) {
            var entry = menu.entryAt(row.getKey());
            check(entry != null && entry.commands().isEmpty(), "service button " + row.getKey());
            var lore = entry.display().get(DataComponents.LORE).lines();
            check(lore.get(1).getString().equals(row.getValue() + " 积分"), "service price " + row.getKey());
            check(lore.get(2).getString().contains("第 3 波解锁") == (row.getKey() == 26 || row.getKey() == 41), "service unlock");
        }
        check(menu.entryAt(23).display().getHoverName().getString().equals("护甲升级")
                && grid.getItem(23).is(net.minecraft.world.item.Items.NETHERITE_CHESTPLATE),
                "self-only armor upgrade replaces ammo charge");
        check(grid.getItem(27).getHoverName().getString().contains("第 5 波"), "wave marker preserved");
        int counts = (2 << 20) | (3 << 23);
        check(ChallengeShop.readyButton(counts).getHoverName().getString().equals("准备下一波")
                && ChallengeShop.readyButton(counts | (1 << 19)).getHoverName().getString().equals("取消准备")
                && ChallengeShop.readyButton(1 << 26).getHoverName().getString().contains("锁定"), "ready toggle");
        check(menu.entryAt(41).display().getHoverName().getString().equals("额外强化抽选"), "draw button");
        var names = List.of("M16A4（全息）", "ZK-383", "P90", "M249", "满改 SCAR-L", "FN FAL", "191式突击步枪",
                "AUG突击步枪", "刘易斯轻机枪", "满改 M1014", "95式班用机枪", "MG42", "P320", "CZ75");
        var registries = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        for (var offer : offers) {
            var entry = menu.entryAt(offer.slot());
            var source = ShopLoader.all().values().stream().flatMap(page -> page.entries().stream())
                    .filter(row -> row.commands().equals(List.of("function cs2:test_items/" + offer.source())))
                    .findFirst().orElseThrow();
            check(entry.display().getHoverName().equals(source.display().getHoverName()), "original name");
            check(entry.display().getHoverName().getString().equals(names.get(skuIndex(offer))), "catalogue " + offer.sku());
            check(entry.commands().isEmpty() && entry.group().isEmpty() && entry.requiresTeam() == 0, "fixed button");
            var lore = entry.display().get(DataComponents.LORE).lines();
            check(lore.get(1).getString().equals(offer.cost() + " 积分"), "price");
            check(lore.get(2).getString().contains("解锁") == (offer.unlock() > 1), "lock label");
            var stack = ChallengeShop.delivery(registries, standIn(offer.item()), entry.display());
            if (offer.sku().equals("A10")) {
                var data = stack.get(DataComponents.CUSTOM_DATA).copyTag();
                check(offer.slot() == 37 && offer.source().equals("xm1014_full")
                        && data.getString("GunId").equals("tacz:m1014")
                        && data.getInt("GunCurrentAmmoCount") == 12, "A10 source and delivery");
                for (var part : List.of("EXTENDED_MAG", "MUZZLE", "SCOPE")) {
                    check(!data.getCompound("Attachment" + part).isEmpty(), "A10 missing " + part);
                }
            }
            if (offer.sku().equals("A05")) {
                var data = stack.get(DataComponents.CUSTOM_DATA).copyTag();
                check(offer.slot() == 20 && offer.source().equals("scar_full")
                        && data.getString("GunId").equals("tacz:scar_l"), "A05 source and delivery");
                for (var part : List.of("GRIP", "MUZZLE", "SCOPE", "STOCK")) {
                    check(!data.getCompound("Attachment" + part).isEmpty(), "A05 missing " + part);
                }
            }
            check(stack.get(DataComponents.CUSTOM_DATA).copyTag()
                    .getBoolean(offer.primary() ? "cs2_primary_gun" : "cs2_secondary_gun"), "delivery channel");
        }
        try {
            ChallengeShop.delivery(registries, standIn(offers.get(0).item()), menu.entryAt(offers.get(1).slot()).display());
            throw new AssertionError("mismatched item");
        } catch (IllegalArgumentException expected) {
            // The registry item alone cannot distinguish two products.
        }
        ChallengeReserveRegression.verify(ShopEntryRegression.verify(files, registries));
        MatchSlotRegression.verify();
        ChallengeTradeRegression.verifyEquipment();
    }

    private static int skuIndex(ChallengeCatalog.Offer offer) {
        return Integer.parseInt(offer.sku().substring(1)) - 1 + (offer.primary() ? 0 : 12);
    }

    public static void main(String[] args) throws Exception {
        Path root = Path.of(args[0]);
        ChallengeCatalog.Resources files = key -> Files.readString(root.resolve(key));
        var offers = ChallengeCatalog.load(files);
        int[] prices = {550, 650, 750, 1250, 1400, 1500, 2150, 2250, 2350, 3300, 3500, 3900, 300, 750};
        int[] waves = {1, 1, 1, 3, 3, 3, 5, 5, 5, 8, 8, 8, 1, 3};
        check(offers.size() == 14, "14 offers");
        for (var offer : offers) {
            int i = skuIndex(offer);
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
        check(window.accepts(new ChallengeCatalog.Window(1, 3, 460), 400), "shortened same rest");
        check(!window.accepts(new ChallengeCatalog.Window(1, 3, 460), 460)
                && !window.accepts(new ChallengeCatalog.Window(1, 3, 501), 400)
                && !window.accepts(new ChallengeCatalog.Window(2, 3, 460), 400)
                && !window.accepts(new ChallengeCatalog.Window(1, 4, 460), 400), "invalid readiness window");
        check(ChallengeShop.giftRefund(1 << 18, true, 180) == 36
                && ChallengeShop.giftRefund(1 << 18, false, 180) == 0
                && ChallengeShop.giftRefund(0, true, 180) == 0, "support quote");
        check(window.active(499) && !window.active(500) && !window.active(501), "rest closes on time");
        check(!window.equals(new ChallengeCatalog.Window(2, 3, 500)), "different session");
        check(!window.equals(new ChallengeCatalog.Window(1, 4, 600)), "different rest");
        check(!new ChallengeCatalog.Window(1, 0, 500).active(499), "disabled");
        check(ChallengeCatalog.currentClick(92, 90, 90), "timer update");
        check(!ChallengeCatalog.currentClick(92, 90, 89), "stale confirmation");
        check(!ChallengeCatalog.currentClick(92, 90, 93), "future revision");
        check(ChallengeCatalog.currentClick(1, 32767, 0) && !ChallengeCatalog.currentClick(1, 32767, 32766), "wrap");
        check(ChallengeCatalog.balanceAfter(600, 0, 550) == 50, "half start");
        check(ChallengeCatalog.balanceAfter(600, 0, 650) == -1, "insufficient");
        check(ChallengeCatalog.balanceAfter(950, 450, 1400) == 0, "discount");
        ChallengeTradeRegression.verify();
        int active = 512, ready = active | 16 | 256;
        check(ChallengeShop.unavailable(26, 3, ready, 0, false).isEmpty(), "reroll available");
        for (int mask : new int[]{32, 64, 128, 2048})
            check(!ChallengeShop.unavailable(26, 3, ready | mask, active, false).isEmpty(), "reroll blocked");
        check(ChallengeShop.unavailable(26, 4, ready | 4096, active, false).isEmpty(), "reroll a purchased draw");
        check(!ChallengeShop.unavailable(26, 4, active | 16, active, false).isEmpty(), "no unclaimed draw");
        check(ChallengeShop.quota(26, ready | 4096, 0).endsWith("1/2"), "one reroll");
        check(ChallengeShop.quota(26, ready | 4096 | 64, 0).endsWith("2/2"), "two rerolls");
        int extra = active | 8192;
        check(ChallengeShop.unavailable(41, 3, extra | 32, active, false).isEmpty(), "weekly draw");
        check(ChallengeShop.unavailable(41, 4, extra | (2 << 16), active, false).isEmpty(), "third draw");
        check(ChallengeShop.quota(41, extra | (2 << 16), 0).endsWith("2/3"), "draw counter");
        for (int mask : new int[]{256, 16384, 32768, 3 << 16})
            check(!ChallengeShop.unavailable(41, 4, extra | mask, active, false).isEmpty(), "draw blocked " + mask);
        check(!ChallengeShop.unavailable(41, 4, active, active, false).isEmpty(), "missing draw permission");
        for (int slot : new int[]{26, 41}) {
            int flags = slot == 26 ? ready : extra;
            check(!ChallengeShop.unavailable(slot, 2, flags, active, false).isEmpty(), "too early");
            check(!ChallengeShop.unavailable(slot, 3, flags, active, true).isEmpty(), "no gifted perks");
            check(!ChallengeShop.unavailable(slot, 3, flags ^ active, active, false).isEmpty(), "inactive payer");
        }
        int upgraded = active | (1 << 27);
        check(!ChallengeShop.service(23) && ChallengeShop.service(24) && ChallengeShop.service(25),
                "only armor repair and healing can be gifted");
        check(ChallengeShop.unavailable(23, 1, active, 0, false).isEmpty(), "upgrade available on first rest");
        check(!ChallengeShop.unavailable(23, 1, active, active, true).isEmpty(), "upgrade cannot be gifted");
        check(!ChallengeShop.unavailable(23, 3, upgraded, active, false).isEmpty()
                && ChallengeShop.quota(23, upgraded, 0).contains("已升级"), "upgrade once per run");
        check(ChallengeShop.unavailable(24, 1, upgraded, upgraded, false).isEmpty(), "repair quota independent of tier");
        check(ChallengeShop.unavailable(23, 1, active | 2, active | 2, false).isEmpty(), "upgrade after repair");
        for (int slot = 24; slot <= 25; slot++) {
            check(ChallengeShop.unavailable(slot, 1, active, active, true).isEmpty(), "gift");
            check(!ChallengeShop.unavailable(slot, 1, active, 0, true).isEmpty(), "offline target");
            check(!ChallengeShop.unavailable(slot, 1, active, active | (1 << (slot - 23)), true).isEmpty(), "claimed");
            check(!ChallengeShop.unavailable(slot, 1, active | 8, active, true).isEmpty(), "gift used");
            check(ChallengeShop.unavailable(slot, 1, active | 8, active, false).isEmpty(), "self");
        }
        for (int slot : new int[]{32, 33, 34, 35, 42, 46, 52, 53})
            check(ChallengeShop.button(slot), "interactive slot " + slot);
        check(ChallengeCatalog.balanceAfter(Integer.MAX_VALUE, 700, 500) == Integer.MAX_VALUE, "overflow");
        menu(files, offers);
        System.out.println("Challenge shop regression passed (14 offers, 5 services, exchange and reserve planning with vanilla placeholders)");
    }
}
