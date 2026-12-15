package com.sandrone.cs2ai;

import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;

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
        check(RaidKit.cost(cart) == 2150 && RaidKit.used(cart) == 3, "full armor occupies no pack slots");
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

    public static void main(String[] args) throws Exception {
        var path = Path.of("../../数据包/cs2_bomb_datapack/data/cs2/icebreaker/loadout.json");
        var data = Files.readString(path);
        RaidKit.read(new StringReader(data));
        reject(data.replace("tacz:qbz_191", "tacz:aug"));
        reject(data.replace("tacz:qbz_191", "tacz:aa12"));
        reject(data.replace("AttachmentSCOPE", "MissingScope"));
        reject(data.replace("cs2:flash", "blowtorch"));
        reject(data.replace("repair_kit", "unexpected_tool"));
        int[] prices = {1000, 1100, 1200, 1350, 1450, 1650, 1700, 1100, 1250, 1750, 1850, 900, 1250,
                1600, 1700, 2000, 350, 500, 0, 300, 650, 1100, -1, 0, 200, 450, 800};
        for (int slot = 0; slot < prices.length; slot++) {
            if (slot == 22) continue;
            check(RaidKit.offer(slot).price() == prices[slot], "price " + slot);
        }
        check(RaidKit.offer(6).id().equals("tacz:qbz_191"), "191");
        check(RaidKit.offer(30).id().equals("cs2:impact"), "impact");
        var cart = new RaidKit.Cart();
        check(cart.pack() == 9 && RaidKit.used(cart) == 0 && RaidKit.cost(cart) == 0, "defaults");
        check(RaidKit.capacity(null, cart) == 36 && RaidKit.unlocked(null) == -1, "optional fallback");
        cart.change(36, true, 9);
        check(RaidKit.cost(cart) == 0, "no orphan ammo");
        for (int i : new int[]{0, 6, 16, 20, 25, 27, 28}) cart.change(i, true, 9);
        check(RaidKit.cost(cart) == 3900 && RaidKit.used(cart) == 5, "replacement + two guns + two boxes + C4");
        check(cart.pack() == 18 && RaidKit.mask(cart) && RaidKit.c4(cart), "independent options");
        cart.change(25, false, 9);
        check(cart.pack() == 9 && cart.count(20) == 1 && RaidKit.cost(cart) == 3450, "pack only");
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
        repairKit();
        RaidRecordRegression.run();
        System.out.println("RaidKitRegression PASS (18 full kits, armor/pack, repair kits, slot and reserve bounds)");
    }
}
