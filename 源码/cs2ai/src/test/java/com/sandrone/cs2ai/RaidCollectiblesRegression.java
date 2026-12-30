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
import net.minecraft.world.item.component.CustomData;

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
    static JsonObject translated(JsonObject base) {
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
        check(start.withCabin(map, p -> false) == start && original.captainSite()
                && start.caches().stream().filter(RaidWorldPlan.Cache::captainSite).count() == 1,
                "occupied site retains exactly one original captain cache");
        try {
            start.requireCaptainCache();
            throw new AssertionError("blocked cabin must prevent launch");
        } catch (IllegalStateException | IllegalArgumentException expected) {
            check(expected.getMessage().contains("船长室"), "identify blocked cabin");
        }
        var moved = start.withCabin(map, target::equals);
        moved.requireCaptainCache();
        var cabin = moved.caches().getLast();
        check(cabin.captainSite() && cabin.id().equals(original.id())
                && moved.caches().stream().filter(RaidWorldPlan.Cache::captainSite).count() == 1,
                "same captain cache after relocation");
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
        var stock = new RaidCollectibles.Stock(match);
        for (var tier : RaidCollectibles.values()) {
            var item = stock.next(tier);
            check(item.getMaxStackSize() == 1 && !item.has(DataComponents.FOOD)
                    && RaidLoop.token(item).isEmpty() && !RaidKit.isRepairKit(item), "inert souvenir");
            bag.setItem(tier == RaidCollectibles.HIGH ? Inventory.SLOT_OFFHAND : tier.ordinal(), item);
        }
        bag.setItem(2, RaidCollectibles.Relic.HEART.create(UUID.randomUUID()));
        bag.setItem(3, bag.getItem(0).copy());
        bag.setItem(4, new ItemStack(Items.HEART_OF_THE_SEA));
        bag.setItem(9, RaidCollectibles.Relic.HEART.create(match));
        check(RaidCollectibles.carried(bag, 9, match, credited).equals(new RaidCollectibles.Tally(3, 1200)),
                "credit only unique run souvenirs in usable slots and offhand");
        check(RaidCollectibles.carried(bag, 9, match, credited).equals(RaidCollectibles.Tally.EMPTY),
                "no second credit for copied items");
    }

    private static void varieties() {
        var names = new HashSet<String>();
        var icons = new HashSet<net.minecraft.world.item.Item>();
        var keys = new HashSet<String>();
        var match = new UUID(1179, 15);
        var stock = new RaidCollectibles.Stock(match);
        var bag = new Inventory(null);
        int slot = 0;
        for (var relic : RaidCollectibles.Relic.values()) {
            var stack = relic.create(match);
            check(keys.add(relic.key) && names.add(stack.getHoverName().getString())
                    && icons.add(stack.getItem()), "distinct key, label and icon for " + relic);
            check(stack.getMaxStackSize() == 1 && !(stack.getItem() instanceof net.minecraft.world.item.BlockItem)
                    && !stack.has(DataComponents.FOOD) && !stack.isDamageableItem()
                    && RaidLoop.token(stack).isEmpty() && !RaidKit.isRepairKit(stack), "inert " + relic);
            var lore = stack.get(DataComponents.LORE).lines();
            check(lore.getFirst().getString().equals(relic.story)
                    && lore.get(1).getString().contains("+" + relic.tier.points), "story and value " + relic);
            bag.setItem(slot++, stack);
        }
        check(slot == 15 && RaidCollectibles.carried(bag, 36, match, new HashSet<>())
                .equals(new RaidCollectibles.Tally(15, 6000)), "whole collection scores once");
        for (var tier : RaidCollectibles.values()) {
            var pool = new HashSet<net.minecraft.world.item.Item>();
            net.minecraft.world.item.Item previous = null;
            for (int i = 0; i < 500; i++) {
                var item = stock.next(tier);
                check(pool.add(item.getItem()) && previous != item.getItem(), "shuffle cycle " + tier);
                check(item.get(DataComponents.RARITY) == tier.rarity, "wrong tier " + tier);
                previous = item.getItem();
                if (i % 5 == 4) pool.clear();
            }
        }
        var forged = RaidCollectibles.Relic.SONAR.create(match);
        CustomData.update(DataComponents.CUSTOM_DATA, forged, tag -> tag.putString("cs2ai_collection_variant", "heart"));
        bag.setItem(0, forged);
        check(RaidCollectibles.carried(bag, 1, match, new HashSet<>()).equals(RaidCollectibles.Tally.EMPTY),
                "a mismatched variant must not score");
        var legacy = RaidCollectibles.Relic.HEART.create(match);
        CustomData.update(DataComponents.CUSTOM_DATA, legacy, tag -> tag.remove("cs2ai_collection_variant"));
        bag.setItem(0, legacy);
        check(RaidCollectibles.carried(bag, 1, match, new HashSet<>()).equals(new RaidCollectibles.Tally(1, 800)),
                "legacy heart still scores");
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
        var guaranteed = old.withCabin(base.deepCopy(), p -> true);
        guaranteed.requireCaptainCache();
        check(guaranteed.caches().getLast().temporary() && guaranteed.captain().equals(RaidWorldPlan.Odds.NONE),
                "legacy loot keeps the captain ticket without introducing collectibles");
        var journal = new CompoundTag();
        journal.putUUID("cs2ai_cabin_barrel", UUID.randomUUID());
        var foreign = new CompoundTag();
        foreign.putUUID("cs2ai_cabin_barrel", UUID.randomUUID());
        check(RaidWorld.ownsCabin(journal, journal.copy()) && !RaidWorld.ownsCabin(journal, foreign)
                && !RaidWorld.ownsCabin(journal, new CompoundTag()), "only restore our own temporary barrel");
        items();
        varieties();
        drops();
        System.out.println("RaidCollectiblesRegression passed (15 unique relics, shuffle, 6000 points, weights, shifted cache, ownership, cargo, drops)");
    }
}
