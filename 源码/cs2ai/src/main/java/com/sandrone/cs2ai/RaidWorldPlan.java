package com.sandrone.cs2ai;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.random.RandomGenerator;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

/** Validate the raid's block edits and ticket range before touching chunks or players. */
record RaidWorldPlan(List<Face> faces, List<Cache> caches, int minRolls, int maxRolls, ChunkTickets chunkTickets,
                     RaidShipDoors ship, Odds ordinary, Odds captain) {
    private static final Set<String> SUPPLIES = Set.of("medkit", "bandage", "ammo", "he", "impact",
            "flash", "smoke", "teargas", "speed", "regeneration", "repair_kit");

    record ChunkTickets(int minChunkX, int maxChunkX, int minChunkZ, int maxChunkZ) {
        static final ChunkTickets DEFAULT = new ChunkTickets(-2, 1, -9, 8);

        ChunkTickets {
            int limit = Level.MAX_LEVEL_SIZE / 16;
            if (minChunkX > maxChunkX || minChunkZ > maxChunkZ || minChunkX < -limit || maxChunkX >= limit
                    || minChunkZ < -limit || maxChunkZ >= limit) {
                throw new IllegalArgumentException("Invalid chunk ticket range");
            }
        }

        static ChunkTickets read(JsonObject map) {
            if (!map.has("chunkTickets")) return DEFAULT;
            var range = map.getAsJsonObject("chunkTickets");
            return new ChunkTickets(RaidRules.integer(range.get("minChunkX")), RaidRules.integer(range.get("maxChunkX")),
                    RaidRules.integer(range.get("minChunkZ")), RaidRules.integer(range.get("maxChunkZ")));
        }
    }
    enum Use { GATE, COPPER_GATE, ORDINARY }
    record Face(String gate, BlockPos pos, String state, RaidRules.Box box, Use use) {
        boolean ordinary() { return use == Use.ORDINARY; }
    }
    // Coordinates (and whether an extra container is needed) can change each round.
    // Keep the configured identity through relocation, layout generation and stock.
    record Cache(BlockPos pos, List<String> pool, boolean temporary, boolean behindChain, String id) {
        boolean captainSite() { return "cache_33".equals(id); }
    }

    record Odds(int low, int medium, int high) {
        static final Odds NONE = new Odds(0, 0, 0);

        Odds {
            if (low < 0 || medium < 0 || high < 0 || (long) low + medium + high > 100)
                throw new IllegalArgumentException("Invalid collectible percentages");
        }

        static Odds read(JsonObject config, String name) {
            if (config == null) return NONE; // Older custom loot manifests retain their own pools.
            if (!config.has(name) || !config.get(name).isJsonObject())
                throw new IllegalArgumentException("Missing collectible percentages " + name);
            var rates = config.getAsJsonObject(name);
            return new Odds(RaidRules.integer(rates.get("low")), RaidRules.integer(rates.get("medium")),
                    RaidRules.integer(rates.get("high")));
        }

        String draw(RandomGenerator random, List<String> pool) {
            if (low + medium + high > 0) {
                int pick = random.nextInt(100);
                if (pick < low) return "collectible_low";
                if (pick < low + medium) return "collectible_medium";
                if (pick < low + medium + high) return "collectible_high";
            }
            return pool.get(random.nextInt(pool.size()));
        }
    }

    private static String text(JsonObject object, String key) {
        var value = object.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()
                || value.getAsString().isBlank()) throw new IllegalArgumentException("Missing or invalid " + key);
        return value.getAsString();
    }

    static RaidWorldPlan parse(JsonObject map, JsonObject loot) {
        String version = text(map, "mapVersion");
        boolean supported = switch (text(map, "mapId")) {
            case "Icebreaker-Raid-V3-Doors" -> version.equals("3.1-doors");
            case "Icebreaker-Raid-V4" -> version.equals("4.1");
            default -> false;
        };
        if (!supported || !text(map, "dimension").equals("minecraft:overworld")) {
            throw new IllegalArgumentException("Unsupported Icebreaker map, version or dimension");
        }
        var tickets = ChunkTickets.read(map);
        int min = RaidRules.integer(loot.get("minRolls"));
        int max = RaidRules.integer(loot.get("maxRolls"));
        if (min < 1 || max < min || max > 27) throw new IllegalArgumentException("Invalid loot rolls");
        var remaining = new HashSet<>(RaidRules.GATE_TICKS.keySet());
        var occupied = new HashSet<BlockPos>();
        var faces = new ArrayList<Face>();
        if (!map.has("gates")) throw new IllegalArgumentException("Missing gates");
        var ship = RaidShipDoors.read(map);
        for (var entry : map.getAsJsonArray("gates")) {
            var gate = RaidRules.Gate.read(entry.getAsJsonObject());
            var blocks = entry.getAsJsonObject().getAsJsonArray("blocks");
            if (!remaining.remove(gate.id()) || blocks == null || blocks.isEmpty()) {
                throw new IllegalArgumentException("Invalid gate " + gate.id());
            }
            for (var block : blocks) {
                var cell = block.getAsJsonObject();
                var point = RaidRules.pos(cell.getAsJsonArray("block"));
                if (!gate.onFace(point) || !occupied.add(point)) {
                    throw new IllegalArgumentException("Invalid face " + point);
                }
                var box = gate.faces().stream().filter(area -> area.has(point)).findFirst().orElseThrow();
                faces.add(new Face(gate.id(), point, text(cell, "state"), box,
                        ship == null ? Use.GATE : ship.use(gate.id(), box)));
            }
        }
        if (!RaidRules.lockerRequired(map)) remaining.remove("locker");
        if (!remaining.isEmpty()) throw new IllegalArgumentException("Missing gates " + remaining);
        var pools = loot.getAsJsonObject("pools");
        if (!map.has("loot") || pools == null) throw new IllegalArgumentException("Missing loot or pools");
        var caches = new ArrayList<Cache>();
        for (var entry : map.getAsJsonArray("loot")) {
            var cache = entry.getAsJsonObject();
            var point = RaidRules.pos(cache.getAsJsonArray("block"));
            var values = pools.get(text(cache, "pool"));
            if (values == null || !values.isJsonArray()) throw new IllegalArgumentException("Invalid loot pool " + point);
            var pool = new ArrayList<String>();
            for (var value : values.getAsJsonArray()) pool.add(value.getAsString());
            if (!occupied.add(point) || pool.isEmpty() || !SUPPLIES.containsAll(pool)) {
                throw new IllegalArgumentException("Invalid loot cache " + point);
            }
            // Legacy maps without stage metadata use the limited early pool.
            int stage = cache.has("stage") ? RaidRules.integer(cache.get("stage")) : 1;
            String id = cache.has("id") ? text(cache, "id") : "";
            caches.add(new Cache(point, List.copyOf(pool), false, stage >= RaidThrowables.WEDGE_STAGE, id));
        }
        if (caches.isEmpty()) throw new IllegalArgumentException("Missing loot caches");
        if (loot.has("collectibles") && !loot.get("collectibles").isJsonObject())
            throw new IllegalArgumentException("Invalid collectible table");
        var rates = loot.getAsJsonObject("collectibles");
        return new RaidWorldPlan(List.copyOf(faces), List.copyOf(caches), min, max, tickets, ship,
                Odds.read(rates, "ordinary"), Odds.read(rates, "captain"));
    }

    // The standard V3 captain's cabin has no barrel. Move one existing roll site for this
    // match only, including translated V3 copies. Occupied or customized sites stay untouched.
    RaidWorldPlan withCabin(JsonObject map, Predicate<BlockPos> vacant) {
        if (ship == null) return this;
        var source = ship.offset().offset(-4, 104, 57);
        var target = ship.offset().offset(-18, 104, 69);
        if (caches.stream().anyMatch(c -> c.pos.equals(target))
                || faces.stream().anyMatch(f -> f.pos.equals(target))
                || faces.stream().noneMatch(f -> f.gate.equals("captain")
                        && f.pos.equals(ship.offset().offset(-15, 104, 66)))) return this;
        for (int i = 0; i < caches.size(); i++) {
            var cache = caches.get(i);
            if (!cache.pos.equals(source)) continue;
            var row = map.getAsJsonArray("loot").get(i).getAsJsonObject();
            if (!cache.captainSite() || !row.has("id") || !cache.id.equals(row.get("id").getAsString())
                    || !vacant.test(target)) return this;
            // RaidRules reads this fresh, per-match manifest after the world checkpoint.
            row.add("block", coords(target));
            row.add("feet", coords(target.north()));
            var moved = new ArrayList<>(caches);
            moved.set(i, new Cache(target, cache.pool, true, cache.behindChain, cache.id));
            return new RaidWorldPlan(faces, List.copyOf(moved), minRolls, maxRolls, chunkTickets, ship, ordinary, captain);
        }
        return this;
    }

    // Validate the final plan before chunk changes or player snapshots. Never displace a
    // player block or an ordinary loot roll to satisfy the guarantee.
    void requireCaptainCache() {
        var sites = caches.stream().filter(Cache::captainSite).toList();
        if (sites.size() != 1) throw new IllegalArgumentException("船长室必须有且仅有一个 cache_33 补给点");
        if (ship != null) {
            var target = ship.offset().offset(-18, 104, 69);
            if (!sites.getFirst().pos.equals(target))
                throw RaidStagePlan.problem(target, "船长室通行证补给点被占用或位置不正确");
        }
        if (maxRolls >= 27) throw new IllegalArgumentException("船长室须为港口通行证预留一格，物资抽取上限为 26");
    }

    private static com.google.gson.JsonArray coords(BlockPos pos) {
        var xyz = new com.google.gson.JsonArray();
        xyz.add(pos.getX());
        xyz.add(pos.getY());
        xyz.add(pos.getZ());
        return xyz;
    }

    // Draw all slots before applying limits. Keep the original RNG sequence, including collisions.
    Map<Cache, Map<Integer, String>> stock(RandomGenerator random, RaidThrowables supply) {
        var result = new LinkedHashMap<Cache, Map<Integer, String>>();
        for (var cache : caches) {
            var slots = new LinkedHashMap<Integer, String>();
            for (var id : roll(cache, random)) {
                int slot = random.nextInt(27);
                while (slots.containsKey(slot)) slot = (slot + 1) % 27;
                slots.put(slot, id);
            }
            result.put(cache, slots);
        }
        supply.limitCaches(result, random);
        return result;
    }

    List<String> roll(Cache cache, RandomGenerator random) {
        int n = random.nextInt(minRolls, maxRolls + 1);
        var result = new ArrayList<String>(n);
        var odds = cache.captainSite() ? captain : ordinary;
        for (int i = 0; i < n; i++) result.add(odds.draw(random, cache.pool));
        return result;
    }
}
