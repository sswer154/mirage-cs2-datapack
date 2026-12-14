package com.sandrone.cs2ai;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.random.RandomGenerator;

/** Validate the entire V4.1 manifest before touching chunks or players. */
record RaidWorldPlan(List<Face> faces, List<Cache> caches, int minRolls, int maxRolls) {
    private static final Set<String> GATES = Set.of("engine", "chain", "code_1", "code_2",
            "frozen", "captain", "return");
    private static final Set<String> SUPPLIES = Set.of("medkit", "bandage", "ammo", "he", "impact",
            "flash", "smoke", "teargas", "speed", "regeneration");

    record Point(int x, int y, int z) {
        static Point read(JsonArray xyz) {
            if (xyz.size() != 3) throw new IllegalArgumentException("Expected XYZ");
            return new Point(xyz.get(0).getAsInt(), xyz.get(1).getAsInt(), xyz.get(2).getAsInt());
        }

        boolean inside(Point min, Point max) {
            return x >= min.x && x <= max.x && y >= min.y && y <= max.y && z >= min.z && z <= max.z;
        }
    }
    record Face(String gate, Point pos, String state) {}
    record Cache(Point pos, List<String> pool) {}

    static RaidWorldPlan parse(JsonObject map, JsonObject loot) {
        if (!"Icebreaker-Raid-V4".equals(map.get("mapId").getAsString())
                || !"4.1".equals(map.get("mapVersion").getAsString())
                || !"minecraft:overworld".equals(map.get("dimension").getAsString())) {
            throw new IllegalArgumentException("Expected Icebreaker V4.1 in the overworld");
        }
        int min = loot.get("minRolls").getAsInt();
        int max = loot.get("maxRolls").getAsInt();
        if (min < 1 || max < min || max > 27) throw new IllegalArgumentException("Invalid loot rolls");
        var remaining = new HashSet<>(GATES);
        var occupied = new HashSet<Point>();
        var faces = new ArrayList<Face>();
        for (var entry : map.getAsJsonArray("gates")) {
            var gate = entry.getAsJsonObject();
            String id = gate.get("id").getAsString();
            var aabb = gate.getAsJsonObject("face");
            var low = Point.read(aabb.getAsJsonArray("min"));
            var high = Point.read(aabb.getAsJsonArray("max"));
            var blocks = gate.getAsJsonArray("blocks");
            if (!remaining.remove(id) || blocks.size() != ("frozen".equals(id) ? 15 : 9)) {
                throw new IllegalArgumentException("Invalid gate " + id);
            }
            for (var block : blocks) {
                var cell = block.getAsJsonObject();
                var point = Point.read(cell.getAsJsonArray("block"));
                if (!point.inside(low, high) || !occupied.add(point)) {
                    throw new IllegalArgumentException("Invalid face " + point);
                }
                faces.add(new Face(id, point, cell.get("state").getAsString()));
            }
        }
        var caches = new ArrayList<Cache>();
        for (var entry : map.getAsJsonArray("loot")) {
            var cache = entry.getAsJsonObject();
            var point = Point.read(cache.getAsJsonArray("block"));
            var values = loot.getAsJsonObject("pools").getAsJsonArray(cache.get("pool").getAsString());
            var pool = new ArrayList<String>();
            if (values != null) for (var value : values) pool.add(value.getAsString());
            if (!occupied.add(point) || pool.isEmpty() || !SUPPLIES.containsAll(pool)) {
                throw new IllegalArgumentException("Invalid loot cache " + point);
            }
            caches.add(new Cache(point, List.copyOf(pool)));
        }
        if (!remaining.isEmpty() || faces.size() != 69 || caches.size() != 33) {
            throw new IllegalArgumentException("Expected 69 gate blocks and 33 caches");
        }
        return new RaidWorldPlan(List.copyOf(faces), List.copyOf(caches), min, max);
    }

    List<String> roll(Cache cache, RandomGenerator random) {
        int n = random.nextInt(minRolls, maxRolls + 1);
        var result = new ArrayList<String>(n);
        for (int i = 0; i < n; i++) result.add(cache.pool.get(random.nextInt(cache.pool.size())));
        return result;
    }
}
