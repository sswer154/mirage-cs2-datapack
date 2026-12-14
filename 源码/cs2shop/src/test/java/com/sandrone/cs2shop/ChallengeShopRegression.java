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
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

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
        for (var row : Map.of(23, 100, 24, 280, 25, 180, 26, 300, 41, 1200).entrySet()) {
            var entry = menu.entryAt(row.getKey());
            check(entry != null && entry.commands().isEmpty(), "service button " + row.getKey());
            var lore = entry.display().get(DataComponents.LORE).lines();
            check(lore.get(1).getString().equals(row.getValue() + " 积分"), "service price " + row.getKey());
            check(lore.get(2).getString().contains("第 3 波解锁") == (row.getKey() >= 26), "service unlock");
        }
        int counts = (2 << 20) | (3 << 23);
        check(ChallengeShop.readyButton(counts).getHoverName().getString().equals("准备下一波")
                && ChallengeShop.readyButton(counts | (1 << 19)).getHoverName().getString().equals("取消准备")
                && ChallengeShop.readyButton(1 << 26).getHoverName().getString().contains("锁定"), "ready toggle");
        check(menu.entryAt(41).display().getHoverName().getString().equals("额外强化抽选"), "draw button");
        var names = List.of("M16A4（全息）", "ZK-383", "P90", "M249", "SCAR-L", "FN FAL", "191式突击步枪",
                "AUG突击步枪", "刘易斯轻机枪", "AA12", "95式班用机枪", "MG42", "P320", "CZ75");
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
            check(stack.get(DataComponents.CUSTOM_DATA).copyTag()
                    .getBoolean(offer.primary() ? "cs2_primary_gun" : "cs2_secondary_gun"), "delivery channel");
        }
        try {
            ChallengeShop.delivery(registries, standIn(offers.get(0).item()), menu.entryAt(offers.get(1).slot()).display());
            throw new AssertionError("mismatched item");
        } catch (IllegalArgumentException expected) {
            // The registry item alone cannot distinguish two products.
        }
        reserve();
    }

    private static int skuIndex(ChallengeCatalog.Offer offer) {
        return Integer.parseInt(offer.sku().substring(1)) - 1 + (offer.primary() ? 0 : 12);
    }

    private static void reserve() {
        var inventory = new SimpleContainer(41);
        for (int i = 0; i < 36; i++) inventory.setItem(i, new ItemStack(Items.STONE));
        var ammo = new ItemStack(Items.PAPER);
        ammo.set(DataComponents.MAX_STACK_SIZE, 16);
        var gift = new ChallengeReserve(ammo, 16);
        check(gift.count() == 32, "two full magazines");
        check(gift.plan(inventory, List.of(0), 0).isEmpty(), "reserved target and offhand");
        inventory.setItem(1, ammo.copyWithCount(6));
        inventory.setItem(2, new ItemStack(Items.PAPER)); // same item, different components
        inventory.setItem(3, ItemStack.EMPTY);
        check(gift.plan(inventory, List.of(0), 0).isEmpty(), "cannot partly deliver");
        check(inventory.getItem(1).getCount() == 6 && inventory.getItem(3).isEmpty(), "no partial writes");
        var result = gift.plan(inventory, List.of(0, 4, 40), 0).orElseThrow();
        check(result.size() == 3 && result.get(1).getCount() == 16 && result.get(3).getCount() == 16
                && result.get(4).getCount() == 6, "partial stack first, then free and vacated slots");
        check(inventory.getItem(4).is(Items.STONE) && ammo.getCount() == 1, "planning leaves originals intact");
        check(new ChallengeReserve(ammo, 5).plan(inventory, List.of(0), 0).orElseThrow().size() == 1,
                "partial stack enough");
        inventory.setItem(0, ItemStack.EMPTY);
        check(gift.plan(inventory, List.of(), 0).isEmpty(), "new item reserves the first free slot");
        check(gift.plan(inventory, List.of(), -1).isEmpty(), "no slot for new item");
        check(new ChallengeReserve(ammo, 75).plan(new SimpleContainer(36), List.of(), 0).orElseThrow()
                .values().stream().mapToInt(ItemStack::getCount).sum() == 150, "large reserve split");
        for (int invalid : new int[]{0, -1, Integer.MAX_VALUE}) {
            try {
                new ChallengeReserve(ammo, invalid);
                throw new AssertionError("invalid capacity " + invalid);
            } catch (IllegalArgumentException expected) {
                // Empty or overflowing grants cannot result in a purchase.
            }
        }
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
        check(ChallengeShop.quota(23, 0, active).endsWith("0/2"), "fresh ammo quota");
        check(ChallengeShop.quota(23, 0, active | 1024).endsWith("1/2"), "first ammo");
        check(ChallengeShop.quota(23, 0, active | 1024 | 1).endsWith("2/2"), "second ammo");
        check(ChallengeShop.unavailable(23, 1, active, active | 1024, true).isEmpty(), "second ammo via gift");
        check(!ChallengeShop.unavailable(23, 1, active, active | 1024 | 1, false).isEmpty(), "third ammo");
        for (int slot = 23; slot <= 25; slot++) {
            check(ChallengeShop.unavailable(slot, 1, active, active, true).isEmpty(), "gift");
            check(!ChallengeShop.unavailable(slot, 1, active, 0, true).isEmpty(), "offline target");
            check(!ChallengeShop.unavailable(slot, 1, active, active | (1 << (slot - 23)), true).isEmpty(), "claimed");
            check(!ChallengeShop.unavailable(slot, 1, active | 8, active, true).isEmpty(), "gift used");
            check(ChallengeShop.unavailable(slot, 1, active | 8, active, false).isEmpty(), "self");
        }
        for (int slot : new int[]{32, 33, 34, 35, 42, 46, 52, 53})
            check(ChallengeShop.button(slot), "interactive slot " + slot);
        check(ChallengeCatalog.balanceAfter(Integer.MAX_VALUE, 700, 500) == Integer.MAX_VALUE, "overflow");
        check(GunPurchase.targetSlot(List.of(), -1) == -1, "full inventory");
        check(GunPurchase.targetSlot(List.of(40), -1) == -1, "reserved offhand");
        check(GunPurchase.targetSlot(List.of(3, 40), -1) == 3, "full inventory exchange");
        check(GunPurchase.targetSlot(List.of(), 7) == 7, "free slot");
        menu(files, offers);
        System.out.println("Challenge shop regression passed (14 offers, 5 services, exchange and reserve planning with vanilla placeholders)");
    }
}
