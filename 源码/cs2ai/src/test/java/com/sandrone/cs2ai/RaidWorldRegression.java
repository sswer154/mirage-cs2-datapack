package com.sandrone.cs2ai;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;

/** Exercise the shipped files and their production validation without bootstrapping a game server. */
public final class RaidWorldRegression {
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static JsonObject read(String name) throws Exception {
        var path = Path.of("../../数据包/cs2_bomb_datapack/data/cs2/icebreaker", name);
        return JsonParser.parseString(Files.readString(path)).getAsJsonObject();
    }

    private static void reject(JsonObject map, JsonObject loot, String message) {
        try {
            RaidWorldPlan.parse(map, loot);
            throw new AssertionError(message);
        } catch (IllegalArgumentException expected) {
            // Rejection happens before the first player or world write.
        }
    }

    public static void main(String[] args) throws Exception {
        var map = read("raid_v4.json");
        var loot = read("loot.json");
        var plan = RaidWorldPlan.parse(map, loot);
        check(plan.faces().size() == 69 && plan.caches().size() == 33, "V4.1 coverage");
        check(plan.faces().stream().filter(f -> f.gate().equals("frozen") && f.pos().y() == 109
                && f.state().equals("minecraft:blue_ice")).count() == 15, "horizontal ice");
        check(plan.faces().stream().filter(f -> f.gate().equals("return") && f.pos().x() == 6).count() == 9,
                "bridge shortcut");
        var random = new Random(411);
        var seen = new HashSet<String>();
        for (var cache : plan.caches()) {
            for (int i = 0; i < 64; i++) {
                var items = plan.roll(cache, random);
                check(!items.isEmpty() && items.size() <= 2 && cache.pool().containsAll(items), "invalid cache");
                seen.addAll(items);
            }
        }
        check(seen.containsAll(Set.of("speed", "regeneration", "ammo", "medkit", "bandage", "impact")),
                "missing supplies");
        var duplicate = map.deepCopy();
        var caches = duplicate.getAsJsonArray("loot");
        caches.set(1, caches.get(0));
        reject(duplicate, loot, "duplicate barrel");
        var damaged = map.deepCopy();
        damaged.getAsJsonArray("gates").get(0).getAsJsonObject().getAsJsonArray("blocks").remove(1);
        reject(damaged, loot, "incomplete gate");
        var invalid = loot.deepCopy();
        invalid.addProperty("minRolls", 0);
        reject(map, invalid, "empty caches");
        invalid = loot.deepCopy();
        invalid.getAsJsonObject("pools").getAsJsonArray("medical").add("blowtorch");
        reject(map, invalid, "quest item in loot");
        System.out.println("V4.1 world plan regression passed: 69 gates cells, 33 barrels, " + seen.size() + " items");
    }
}
