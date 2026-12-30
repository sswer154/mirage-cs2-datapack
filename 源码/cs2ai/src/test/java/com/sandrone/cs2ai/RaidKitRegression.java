package com.sandrone.cs2ai;

import com.google.gson.JsonParser;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.phys.Vec3;

public final class RaidKitRegression {
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static void reject(String data) throws Exception {
        try {
            RaidKit.read(new StringReader(data));
            throw new AssertionError("invalid kit accepted");
        } catch (IllegalArgumentException expected) {
            // Last good catalog must remain intact.
        }
    }

    private static void repairKit() {
        var offer = RaidKit.offer(38);
        check(offer.id().equals("repair_kit") && offer.name().equals("护甲维修套件")
                && offer.price() == 350, "slot 38 kit");
        var cart = new RaidKit.Cart();
        for (int i = 0; i < 5; i++) cart.change(38, true, 0);
        check(cart.count(38) == 4 && RaidKit.cost(cart) == 1400 && RaidKit.used(cart) == 4,
                "four independent repair kits, no gun or reserve required");
        cart.change(38, false, 0);
        check(RaidKit.cost(cart) == 1050 && RaidKit.used(cart) == 3, "kit refund");
        cart.change(21, true, 0);
        check(RaidKit.cost(cart) == 2300 && RaidKit.used(cart) == 3, "full armor occupies no pack slots");
        for (int i = 0; i < 7; i++) cart.change(35, true, 0);
        check(RaidKit.used(cart) > cart.pack(), "repair kits contribute to capacity check");

        RaidDoorRegression.bootstrap();
        var kit = RaidKit.supply(offer.id());
        check(kit.is(Items.IRON_INGOT) && kit.getCount() == 1 && kit.getMaxStackSize() == 1
                && kit.get(DataComponents.ITEM_NAME).getString().equals(offer.name()), "standard nonstacking kit");
        var tag = kit.get(DataComponents.CUSTOM_DATA).copyTag();
        check(tag.getBoolean("cs2_raid") && tag.getString("cs2_util").equals("repair_kit")
                && RaidKit.isRepairKit(kit.copy()), "kit tags and recognition");
        tag.remove("cs2_raid");
        kit.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        check(!RaidKit.isRepairKit(kit) && !RaidKit.isRepairKit(new ItemStack(Items.IRON_INGOT))
                && !RaidKit.isRepairKit(ItemStack.EMPTY), "unmarked tools rejected");
    }

    private static void armory(Path path) throws Exception {
        var applied = new HashMap<Integer, ItemStack>();
        var full = RaidKitAmmo.commit(Map.of(), applied::put);
        check(full == RaidKitAmmo.Refill.FULL && !full.supplied() && applied.isEmpty()
                && full.message().contains("未消耗"), "full reserve keeps one personal refill");
        var writes = Map.of(2, new ItemStack(Items.PAPER), 8, new ItemStack(Items.IRON_INGOT));
        var result = RaidKitAmmo.commit(writes, applied::put);
        check(result.supplied() && applied.equals(writes), "both staged updates consume one use together");
        for (var outcome : RaidKitAmmo.Refill.values())
            check(outcome.supplied() == (outcome == RaidKitAmmo.Refill.ADDED), "only an actual refill counts");

        var run = new RaidRules(JsonParser.parseString(Files.readString(path)).getAsJsonObject(), 0);
        var cabinets = run.stations.entrySet().stream().filter(e -> e.getValue().id().equals("armory"))
                .map(Map.Entry::copyOf).toList();
        check(cabinets.size() == 5, "five linked cabinet blocks");
        var from = new Vec3(27.5, 69.5, 7.5);
        check(new BlockPos(23, 69, 7).equals(RaidSupplies.nearestArmory(run, from)), "near end of cabinet");
        String info = RaidSupplies.armoryStatus(run, from, false);
        check(info.contains("弹药补给柜") && info.contains("西4格") && info.contains("/cs2raid use")
                && info.contains("每人每局免费 1 次"), "status includes one personal offer and nearest direction");
        check(RaidSupplies.armoryStatus(run, from, true).contains("你本局已使用")
                && RaidSupplies.armoryStatus(run, from, false).equals(info), "one member does not exhaust another's refill");
        for (int tick = 0; tick < 120; tick++)
            check(RaidSupplies.showArmoryHint(tick, 576, false) == (tick >= 100)
                    && !RaidSupplies.showArmoryHint(tick, 577, false)
                    && RaidSupplies.showArmoryHint(tick, 16, true) == (tick >= 60), "mission guidance has priority");
        run.stations.clear();
        check(RaidSupplies.armoryStatus(run, from, false).isEmpty(), "no marker for absent station");
        for (var e : cabinets) run.stations.put(e.getKey().offset(150, -10, -740), e.getValue());
        check(RaidSupplies.armoryStatus(run, from.add(150, -10, -740), false).equals(info), "translated cabinets");
        run.stage = 0;
        check(RaidSupplies.armoryStatus(run, from, false).contains("阶段 1 开放"), "respect stage gate");
    }

    public static void main(String[] args) throws Exception {
        var path = Path.of("../../数据包/cs2_bomb_datapack/data/cs2/icebreaker/loadout.json");
        var data = Files.readString(path);
        RaidKit.read(new StringReader(data));
        for (int party = 1; party <= 4; party++) {
            int expected = party <= 2 ? 2 : 3;
            check(RaidKit.limit(party).equals(new RaidThrowables.Limit(expected, expected + 1)), "squad tier");
        }
        var legacy = JsonParser.parseString(data).getAsJsonObject();
        var items = legacy.getAsJsonArray("items");
        items.remove(items.size() - 1);
        var mask = items.get(26).getAsJsonObject();
        check(mask.get("id").getAsString().equals("mask"), "legacy mask");
        mask.addProperty("price", 350);
        RaidKit.read(new StringReader(legacy.toString()));
        check(RaidKit.offer(27).price() == 300 && RaidKit.offer(39).price() == 300, "stock migration");
        mask.addProperty("price", 270);
        RaidKit.read(new StringReader(legacy.toString()));
        check(RaidKit.offer(27).price() == 270, "custom mask price preserved");
        items.remove(items.size() - 1);
        reject(legacy.toString());
        var custom = JsonParser.parseString(data).getAsJsonObject();
        var limits = custom.getAsJsonObject("beforeWedge");
        limits.add("damage", JsonParser.parseString("[2,2,3]"));
        reject(custom.toString());
        limits.add("damage", JsonParser.parseString("[0,1,2,4]"));
        for (var invalid : java.util.List.of("[3,3,4,-1]", "[3,3,4,4.5]", "[3,3,4,true]", "null")) {
            limits.add("tactical", JsonParser.parseString(invalid));
            reject(custom.toString());
        }
        check(RaidKit.limit(4).damage() == 3, "invalid limits preserve the last valid catalog");
        limits.add("tactical", JsonParser.parseString("[0,0,4,5]"));
        RaidKit.read(new StringReader(custom.toString()));
        check(RaidKit.limit(1).equals(new RaidThrowables.Limit(0, 0))
                && RaidKit.limit(4).equals(new RaidThrowables.Limit(4, 5)), "custom tiers");
        RaidKit.read(new StringReader(data));
        reject(data.replace("tacz:qbz_191", "tacz:aug"));
        reject(data.replace("tacz:qbz_191", "tacz:aa12"));
        reject(data.replace("AttachmentSCOPE", "MissingScope"));
        reject(data.replace("cs2:flash", "blowtorch"));
        reject(data.replace("repair_kit", "unexpected_tool"));
        int[] prices = {1000, 1100, 1200, 1350, 1450, 1650, 1700, 1100, 1250, 1750, 1850, 900, 1250,
                1600, 1700, 2000, 350, 500, 0, 300, 650, 1250, -1, 0, 200, 450, 800,
                300, 400, 180, 220, 100, 100, 200, 250, 80, 150, 100, 350, 300};
        for (int slot = 0; slot < prices.length; slot++) {
            if (slot == 22) continue;
            check(RaidKit.offer(slot).price() == prices[slot], "price " + slot);
        }
        check(RaidKit.offer(6).id().equals("tacz:qbz_191"), "191");
        check(RaidKit.offer(30).id().equals("cs2:impact"), "impact");
        var assault = new RaidKit.Cart();
        for (int i : new int[]{3, 21, 28, 34, 36, 29, 30}) assault.change(i, true, 9);
        check(RaidKit.cost(assault) == 3800 && RaidKit.used(assault) == 6, "heavy M4A1 entry");
        assault.change(20, true, 9);
        check(RaidKit.cost(assault) == 3200, "medium armor saves 600");
        assault.change(29, false, 9);
        assault.change(30, false, 9);
        check(RaidKit.cost(assault) == 2800, "refund both grenade prices");
        for (int i = 0; i < 4; i++) assault.change(29, true, 9);
        check(assault.count(29) == 4 && RaidKit.cost(assault) == 3520, "paid grenades independent of loot");

        var cart = new RaidKit.Cart();
        check(cart.pack() == 9 && RaidKit.used(cart) == 0 && RaidKit.cost(cart) == 0, "defaults");
        check(RaidKit.capacity(null, cart) == 36 && RaidKit.unlocked(null) == -1, "optional fallback");
        cart.change(36, true, 9);
        check(RaidKit.cost(cart) == 0, "no orphan ammo");
        for (int i : new int[]{0, 6, 16, 20, 25, 27, 28}) cart.change(i, true, 9);
        check(RaidKit.cost(cart) == 3850 && RaidKit.used(cart) == 5, "replacement + two guns + two boxes + C4");
        check(cart.pack() == 18 && RaidKit.mask(cart) && RaidKit.c4(cart), "independent options");
        cart.change(25, false, 9);
        check(cart.pack() == 9 && cart.count(20) == 1 && RaidKit.cost(cart) == 3400, "pack only");
        for (int i = 29; i <= 33; i++) cart.change(i, true, 9);
        check(RaidKit.used(cart) == 10 && RaidKit.used(cart) > cart.pack(), "blocked overflow");
        for (int i = 0; i < 20; i++) cart.change(36, true, 9);
        check(cart.count(36) == 7 && RaidKit.used(cart) == 10, "diamond capacity and in-place merge");
        cart.change(6, false, 9);
        check(cart.count(36) == 0 && RaidKit.used(cart) == 8, "refund linked ammo");
        check(RaidKitAmmo.deficit(60, 0) == 300 && RaidKitAmmo.deficit(60, 157) == 143
                && RaidKitAmmo.deficit(60, 300) == 0 && RaidKitAmmo.deficit(60, 520) == 0, "five stacks");
        check(RaidKitAmmo.space(0, 3, 60, 30) == 150 && RaidKitAmmo.space(1, 3, 60, 30) == 330
                && RaidKitAmmo.space(2, 3, 60, 30) == 510, "iron, gold and diamond capacities");
        check(RaidKitAmmo.space(0, 4, 30, 120) == 0 && RaidKitAmmo.space(1, 4, 30, 241) == 0
                && RaidKitAmmo.space(-1, 4, 30, 0) == 0 && RaidKitAmmo.space(3, 4, 30, 0) == 0
                && RaidKitAmmo.space(2, 4, 30, -1) == 0, "invalid and overfull boxes");
        long unlimited = RaidKitAmmo.reserve(60, 0, true);
        check(unlimited == Integer.MAX_VALUE && RaidKitAmmo.reserve(unlimited, 60, false) == unlimited
                && RaidKitAmmo.deficit(60, unlimited) == 0, "single-caliber creative reserve saturates");
        check(RaidKitAmmo.reserve(180, 120, false) == 300 && RaidKitAmmo.reserve(180, -1, false) == 180,
                "mixed reserves cannot be reduced by a negative count");
        var gear = new RaidKit.Cart();
        check(!RaidKit.mask(gear) && !RaidKit.nightVision(gear), "no default eyewear");
        for (int slot : new int[]{27, 39, 39, 27, 27, 39}) {
            gear.change(slot, true, 9);
            check(RaidKit.mask(gear) == (slot == 27) && RaidKit.nightVision(gear) == (slot == 39)
                    && RaidKit.cost(gear) == 300 && RaidKit.used(gear) == 0
                    && RaidKitMenu.purchasedSlots(gear).equals(java.util.List.of(slot)), "exclusive eyewear");
        }
        gear.change(27, false, 9);
        check(RaidKit.nightVision(gear), "unselected refund is harmless");
        gear.change(39, false, 9);
        check(RaidKit.cost(gear) == 0 && !RaidKit.nightVision(gear), "vision refund");
        var emptyCart = new RaidKit.Cart();
        check(RaidKitMenu.purchasedSlots(emptyCart).isEmpty(), "default free armor/pack excluded from purchased list");
        var shopCart = new RaidKit.Cart();
        for (int i : new int[]{6, 16, 20, 25, 27, 28, 35, 36, 38}) shopCart.change(i, true, 9);
        var bought = RaidKitMenu.purchasedSlots(shopCart);
        check(bought.equals(java.util.List.of(6, 16, 20, 25, 27, 28, 35, 36, 38)), "all paid slots listed in order");
        shopCart.change(6, false, 9);
        check(RaidKitMenu.purchasedSlots(shopCart).equals(java.util.List.of(16, 20, 25, 27, 28, 35, 38)), "refund removes gun and linked ammo");
        repairKit();
        armory(path.resolveSibling("raid_v3.json"));
        RaidRecordRegression.run();
        System.out.println("RaidKitRegression PASS (18 full kits, armor/pack, repair kits, reserve bounds and armory)");
    }
}
