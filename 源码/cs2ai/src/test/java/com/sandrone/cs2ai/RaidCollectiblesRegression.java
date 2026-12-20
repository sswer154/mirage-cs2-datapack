package com.sandrone.cs2ai;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

final class RaidCollectiblesRegression {
    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }

    private static void shift(JsonArray xyz) {
        var delta = new int[]{1028, -19, -2912};
        for (int i = 0; i < 3; i++) xyz.set(i, new JsonPrimitive(xyz.get(i).getAsInt() + delta[i]));
    }

    private static void shiftBox(JsonObject box) {
        shift(box.getAsJsonArray("min"));
        shift(box.getAsJsonArray("max"));
    }

    // Move the fields used to validate the V3 footprint. No new map keys are required.
    private static JsonObject translated(JsonObject base) {
        var map = base.deepCopy();
        shift(map.getAsJsonObject("interactions").getAsJsonObject("engine_keycard").getAsJsonArray("block"));
        for (var raw : map.getAsJsonArray("gates")) {
            var gate = raw.getAsJsonObject();
            if (gate.has("face")) shiftBox(gate.getAsJsonObject("face"));
            if (gate.has("faces"))
                for (var box : gate.getAsJsonArray("faces")) shiftBox(box.getAsJsonObject());
            for (var cell : gate.getAsJsonArray("blocks")) shift(cell.getAsJsonObject().getAsJsonArray("block"));
        }
        for (var raw : map.getAsJsonArray("loot")) shift(raw.getAsJsonObject().getAsJsonArray("block"));
        return map;
    }

    private static void distribution(RaidWorldPlan plan, RaidWorldPlan.Cache cache, int... expected) {
        int[] counts = new int[4];
        var rng = new Random(1179);
        int draws = 0;
        for (int i = 0; i < 40000; i++) {
            var items = plan.roll(cache, rng);
            check(items.size() == 1 || items.size() == 2, "same per-cache roll count");
            for (var id : items) {
                var tier = RaidCollectibles.tier(id);
                check(tier != null || cache.pool().contains(id), "existing supply pool");
                counts[tier == null ? 3 : tier.ordinal()]++;
                draws++;
            }
        }
        for (int i = 0; i < 4; i++)
            check(Math.abs(100.0 * counts[i] / draws - expected[i]) < 0.8, "roll weight " + i);
    }

    private static void cabin(JsonObject map, JsonObject loot, BlockPos target) {
        var start = RaidWorldPlan.parse(map, loot);
        var original = start.caches().getLast();
        check(start.withCabin(map, p -> false) == start, "occupied site retained");
        var moved = start.withCabin(map, target::equals);
        var cabin = moved.caches().getLast();
        check(cabin.temporary() && cabin.pos().equals(target) && cabin.pool().equals(original.pool())
                && moved.caches().size() == 33 && moved.caches().stream().filter(RaidWorldPlan.Cache::temporary).count() == 1,
                "move one intact cache into captain's room");
        var rules = new RaidRules(map, 0);
        check(rules.caches.contains(target) && !rules.caches.contains(original.pos()), "live interactable cache");
        distribution(moved, cabin, 12, 16, 20, 52);
        distribution(moved, moved.caches().getFirst(), 10, 4, 1, 85);
    }

    private static void items() {
        var match = UUID.randomUUID();
        var bag = new Inventory(null);
        var credited = new HashSet<UUID>();
        for (var tier : RaidCollectibles.values()) {
            var item = tier.create(match);
            check(item.getMaxStackSize() == 1 && !item.has(DataComponents.FOOD)
                    && RaidLoop.token(item).isEmpty() && !RaidKit.isRepairKit(item), "inert souvenir");
            bag.setItem(tier == RaidCollectibles.HIGH ? Inventory.SLOT_OFFHAND : tier.ordinal(), item);
        }
        bag.setItem(2, RaidCollectibles.HIGH.create(UUID.randomUUID()));
        bag.setItem(3, bag.getItem(0).copy());
        bag.setItem(4, new ItemStack(Items.HEART_OF_THE_SEA));
        bag.setItem(9, RaidCollectibles.HIGH.create(match));
        check(RaidCollectibles.carried(bag, 9, match, credited).equals(new RaidCollectibles.Tally(3, 1200)),
                "credit only unique run souvenirs in usable slots and offhand");
        check(RaidCollectibles.carried(bag, 9, match, credited).equals(RaidCollectibles.Tally.EMPTY),
                "no second credit for copied items");
    }

    private static void drops() {
        for (var role : List.of(BotRole.BLACK_DIV, BotRole.BLACK_DIV_ELITE, BotRole.WEDGE)) {
            for (boolean raid : List.of(true, false)) {
                var stock = new ArrayDeque<ItemStack>();
                for (int i = 0; i < 5; i++) stock.add(new ItemStack(Items.PAPER));
                boolean chance = raid && role == BotRole.BLACK_DIV;
                int[] checks = {0};
                CorpseLoot.rollDrops(stock, role, raid, () -> ++checks[0] % 2 == 0);
                check(stock.size() == (chance ? 2 : 5) && checks[0] == (chance ? 5 : 0), "individual role drops");
                CorpseLoot.rollDrops(stock, role, raid, () -> false);
                check(stock.isEmpty() == chance, "empty bag possible only for ordinary raid black fox");
            }
        }
    }

    static void verify(JsonObject base, JsonObject loot) {
        cabin(base.deepCopy(), loot, new BlockPos(-18, 104, 69));
        cabin(translated(base), loot, new BlockPos(1010, 85, -2843));
        var legacy = loot.deepCopy();
        legacy.remove("collectibles");
        var old = RaidWorldPlan.parse(base, legacy);
        check(old.withCabin(base, p -> true) == old, "legacy loot does not create a temporary barrel");
        var journal = new CompoundTag();
        journal.putUUID("cs2ai_cabin_barrel", UUID.randomUUID());
        var foreign = new CompoundTag();
        foreign.putUUID("cs2ai_cabin_barrel", UUID.randomUUID());
        check(RaidWorld.ownsCabin(journal, journal.copy()) && !RaidWorld.ownsCabin(journal, foreign)
                && !RaidWorld.ownsCabin(journal, new CompoundTag()), "only restore our own temporary barrel");
        items();
        drops();
        System.out.println("RaidCollectiblesRegression passed (weights, shifted cache, ownership, cargo, drops)");
    }
}
