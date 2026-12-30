package com.sandrone.cs2ai;

import com.google.gson.JsonObject;
import com.sandrone.cs2grenade.GrenadeManager;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

final class RaidThrowablesRegression {
    private static final Set<String> DAMAGE = Set.of("he", "impact");
    private static final Set<String> TACTICAL = Set.of("flash", "smoke", "teargas");

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static void route(RaidWorldPlan plan, RaidThrowables.Limit limit, int seeds) {
        var retained = new HashSet<BlockPos>();
        for (int seed = 0; seed < seeds; seed++) {
            var supply = new RaidThrowables(limit);
            var stocked = plan.stock(new Random(seed), supply);
            var old = new Random(seed);
            int damage = 0, tactical = 0;
            for (var cache : plan.caches()) {
                var slots = stocked.get(cache);
                check(!slots.isEmpty(), "never empty a cache");
                check(supply.locked(cache.pos(), 4) == cache.behindChain()
                        && !supply.locked(cache.pos(), 5), "chain transition");
                var occupied = new HashSet<Integer>();
                for (var id : plan.roll(cache, old)) {
                    int slot = old.nextInt(27);
                    while (!occupied.add(slot)) slot = (slot + 1) % 27;
                    var actual = slots.get(slot);
                    if (cache.behindChain() || !DAMAGE.contains(id) && !TACTICAL.contains(id)) {
                        check(id.equals(actual), "late loot, equipment and collectibles retain exact slots");
                    } else if (id.equals(actual)) {
                        retained.add(cache.pos());
                        if (DAMAGE.contains(id)) damage++;
                        else tactical++;
                    } else {
                        check(actual == null || slots.size() == 1 && actual.equals(RaidThrowables.LOOSE_AMMO),
                                "only an otherwise empty cache can get loose rounds");
                    }
                }
                check(occupied.containsAll(slots.keySet()), "no extra loot rolls");
            }
            check(damage <= 1 && tactical <= 2, "reserve a share for enemies");

            var stock = new ArrayDeque<ItemStack>();
            var other = new ItemStack(Items.IRON_INGOT, 7);
            stock.add(other);
            stock.add(GrenadeManager.raidItem("he", 8));
            stock.add(GrenadeManager.raidItem("flash", 8));
            supply.limitDrops(stock);
            check(stock.removeFirst() == other && other.getCount() == 7, "other drops untouched");
            for (var stack : stock) {
                if (GrenadeManager.utilityGrenadeId(stack).getPath().equals("he")) damage += stack.getCount();
                else tactical += stack.getCount();
            }
            check(damage == limit.damage() && tactical == limit.tactical(), "shared caps counted per unit");
            stock.clear();
            for (var id : List.of("he", "impact", "flash", "smoke", "teargas")) stock.add(RaidKit.supply(id));
            supply.limitDrops(stock);
            check(stock.isEmpty(), "later kills cannot refill either allowance");
        }
        check(retained.size() == 12, "every early supply point can retain a grenade");
    }

    static void verify(JsonObject map, JsonObject loot, JsonObject loadout) {
        var original = RaidWorldPlan.parse(map, loot);
        var limits = RaidThrowables.limits(loadout);
        check(limits.equals(RaidThrowables.limits(new JsonObject())), "old loadout override defaults");
        check(original.caches().stream().filter(c -> !c.behindChain()).count() == 18, "early barrel count");
        for (var limit : limits) route(original, limit, 128);
        var moved = RaidCollectiblesRegression.translated(map);
        route(RaidWorldPlan.parse(moved, loot).withCabin(moved, pos -> true), limits.getLast(), 128);

        var zero = new RaidThrowables(new RaidThrowables.Limit(0, 0));
        var early = new RaidWorldPlan.Cache(BlockPos.ZERO, List.of("impact"), false, false, "test");
        var slots = new java.util.HashMap<Integer, String>();
        slots.put(3, "impact");
        slots.put(12, "flash");
        zero.limitCaches(java.util.Map.of(early, slots), new Random(1284));
        check(slots.size() == 1 && slots.containsValue(RaidThrowables.LOOSE_AMMO), "one fallback per empty barrel");
        System.out.println("RaidThrowablesRegression passed (4 party sizes, 640 runs, translated map, limits and overflow)");
    }
}
