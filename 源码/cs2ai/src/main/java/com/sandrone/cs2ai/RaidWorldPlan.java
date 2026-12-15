package com.sandrone.cs2ai;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.random.RandomGenerator;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

/** Validate the raid's block edits and ticket range before touching chunks or players. */
record RaidWorldPlan(List<Face> faces, List<Cache> caches, int minRolls, int maxRolls, ChunkTickets chunkTickets,
                     RaidShipDoors ship) {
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
    record Cache(BlockPos pos, List<String> pool) {}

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
            caches.add(new Cache(point, List.copyOf(pool)));
        }
        if (caches.isEmpty()) throw new IllegalArgumentException("Missing loot caches");
        return new RaidWorldPlan(List.copyOf(faces), List.copyOf(caches), min, max, tickets, ship);
    }

    List<String> roll(Cache cache, RandomGenerator random) {
        int n = random.nextInt(minRolls, maxRolls + 1);
        var result = new ArrayList<String>(n);
        for (int i = 0; i < n; i++) result.add(cache.pool.get(random.nextInt(cache.pool.size())));
        return result;
    }
}
