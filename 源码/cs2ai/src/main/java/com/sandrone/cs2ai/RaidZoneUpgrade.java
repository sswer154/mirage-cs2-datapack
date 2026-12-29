package com.sandrone.cs2ai;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import java.io.IOException;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;

/** Older relocation packs shadow the entire manifest, including the shipped encounter data. */
final class RaidZoneUpgrade {
    private RaidZoneUpgrade() {}

    static void apply(ResourceManager resources, ResourceLocation key, JsonObject map) {
        var ship = RaidShipDoors.read(map);
        if (ship == null || !map.has("botZones")) return;
        var stack = resources.getResourceStack(key);
        // Read only a stock, lower-priority template. Never write back to a user's pack.
        for (int i = stack.size() - 2; i >= 0; --i) {
            try (var reader = stack.get(i).openAsReader()) {
                var base = JsonParser.parseReader(reader).getAsJsonObject();
                var source = RaidShipDoors.read(base);
                if (source == null || !source.offset().equals(BlockPos.ZERO) || !base.has("botZones")) continue;
                upgrade(map, base, ship.offset());
                return;
            } catch (IOException | RuntimeException ex) {
                // A broken *shadowed* pack must not invalidate the selected manifest.
                com.mojang.logging.LogUtils.getLogger().warn("[cs2raid] Ignoring legacy template from {}",
                        stack.get(i).sourcePackId(), ex);
            }
        }
    }

    static void upgrade(JsonObject map, JsonObject base, BlockPos offset) {
        var zones = map.getAsJsonArray("botZones");
        for (int i = 0; i < zones.size(); ++i) {
            var zone = zones.get(i).getAsJsonObject();
            var id = zone.get("zoneId").getAsString();
            if (!id.equals("BotZoneRooms") && !id.equals("BotZoneStern")
                    && !id.equals("BotZoneEngineCenter") && !id.equals("BotZoneWedge")) continue;
            for (var entry : base.getAsJsonArray("botZones")) {
                var stock = entry.getAsJsonObject();
                if (!id.equals(stock.get("zoneId").getAsString())) continue;
                var current = translated(stock, offset);
                if (!id.equals("BotZoneRooms")) {
                    if (id.equals("BotZoneWedge") && previousWedge(zone, current, offset)) {
                        zones.set(i, current);
                        break;
                    }
                    if (!zone.has("patrolPoints") && current.has("patrolPoints")
                            && oldPatrolLayout(current, offset).equals(zone)) zones.set(i, current);
                    break;
                }
                if (!current.getAsJsonArray("counts").equals(JsonParser.parseString("[5,5,5,5]"))) break;
                var legacy = current.deepCopy();
                legacy.add("counts", JsonParser.parseString("[4,5,6,6]"));
                if (!zone.equals(legacy)) {
                    legacy.addProperty("name", "会议室与船员舱");
                    legacy.getAsJsonObject("aabb").getAsJsonArray("min").set(1, new JsonPrimitive(offset.getY() + 88));
                    setSpawns(legacy, offset, new int[][] {
                            {11,88,49,180}, {-6,88,57,-120}, {-11,92,53,-170},
                            {11,96,57,180}, {11,92,63,130}, {-10,96,69,-110}
                    });
                }
                if (!zone.equals(legacy)) break; // Custom roles, spawns, bounds and extra fields stay intact.
                var totals = map.getAsJsonArray("enemyTotals");
                if (totals == null || totals.size() != 4) break;
                var adjusted = totals.deepCopy();
                for (int p = 0; p < 4; ++p) {
                    int delta = 5 - legacy.getAsJsonArray("counts").get(p).getAsInt();
                    adjusted.set(p, new JsonPrimitive(totals.get(p).getAsInt() + delta));
                }
                map.add("enemyTotals", adjusted);
                zones.set(i, current);
                break;
            }
        }
    }

    // A relocation pack can shadow raid_v3.json without shadowing encounters.json.
    // Upgrade only the exact previous stock layout. Preserve custom defenders and patrols.
    private static boolean previousWedge(JsonObject zone, JsonObject current, BlockPos offset) {
        if (!current.has("patrolPoints") || current.getAsJsonArray("patrolPoints").size() <= 3
                || !current.has("spawns") || current.getAsJsonArray("spawns").size() != 6) return false;
        var legacy = current.deepCopy();
        var spawn = legacy.getAsJsonArray("spawns").get(3).getAsJsonObject();
        if (!spawn.has("id") || !"BotZoneWedge_04".equals(spawn.get("id").getAsString())) return false;
        var feet = JsonParser.parseString("[11,80,46]").getAsJsonArray();
        var pos = JsonParser.parseString("[11.5,80,46.5]").getAsJsonArray();
        shift(feet, offset);
        shift(pos, offset);
        spawn.add("feet", feet);
        spawn.add("pos", pos);
        spawn.addProperty("yaw", 170);
        legacy.getAsJsonArray("patrolPoints").set(3, feet.deepCopy());
        return zone.equals(legacy);
    }

    private static JsonObject oldPatrolLayout(JsonObject current, BlockPos offset) {
        var legacy = current.deepCopy();
        legacy.remove("patrolPoints");
        switch (legacy.get("zoneId").getAsString()) {
            case "BotZoneStern" -> legacy.getAsJsonObject("aabb").getAsJsonArray("max")
                    .set(1, new JsonPrimitive(offset.getY() + 79));
            case "BotZoneEngineCenter" -> setSpawns(legacy, offset, new int[][] {
                    {10,68,-10,5}, {-10,64,-19,-10}, {0,60,-16,0}, {-6,68,-32,-40},
                    {10,64,-19,5}, {-9,60,-9,0}, {-10,68,-19,-5}, {10,60,-29,0}
            });
            case "BotZoneWedge" -> setSpawns(legacy, offset, new int[][] {
                    {0,80,50,-60}, {11,80,46,170}, {-5,80,56,-100}, {10,80,76,180},
                    {-11,84,58,-10}, {4,84,74,130}
            });
        }
        return legacy;
    }

    private static void setSpawns(JsonObject zone, BlockPos offset, int[][] points) {
        var spawns = zone.getAsJsonArray("spawns");
        if (spawns.size() != points.length) throw new IllegalArgumentException("Unexpected stock spawn count");
        for (int i = 0; i < points.length; ++i) {
            var s = spawns.get(i).getAsJsonObject();
            var p = points[i];
            var feet = offset.offset(p[0], p[1], p[2]);
            var block = new JsonArray();
            block.add(feet.getX());
            block.add(feet.getY());
            block.add(feet.getZ());
            s.add("feet", block);
            var pos = new JsonArray();
            pos.add(feet.getX() + 0.5);
            pos.add(feet.getY());
            pos.add(feet.getZ() + 0.5);
            s.add("pos", pos);
            s.addProperty("yaw", p[3]);
        }
    }

    static JsonObject translated(JsonObject stock, BlockPos offset) {
        var zone = stock.deepCopy();
        var bounds = zone.getAsJsonObject("aabb");
        shift(bounds.getAsJsonArray("min"), offset);
        shift(bounds.getAsJsonArray("max"), offset);
        for (var raw : zone.getAsJsonArray("spawns")) {
            var spawn = raw.getAsJsonObject();
            shift(spawn.getAsJsonArray("feet"), offset);
            shift(spawn.getAsJsonArray("pos"), offset);
        }
        if (zone.has("patrolPoints")) {
            for (var point : zone.getAsJsonArray("patrolPoints")) shift(point.getAsJsonArray(), offset);
        }
        return zone;
    }

    private static void shift(JsonArray v, BlockPos offset) {
        v.set(0, new JsonPrimitive(v.get(0).getAsDouble() + offset.getX()));
        v.set(1, new JsonPrimitive(v.get(1).getAsDouble() + offset.getY()));
        v.set(2, new JsonPrimitive(v.get(2).getAsDouble() + offset.getZ()));
    }
}
