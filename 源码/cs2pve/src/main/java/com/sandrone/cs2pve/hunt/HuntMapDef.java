package com.sandrone.cs2pve.hunt;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Pure-Java JSON schema for Hunt maps with relative anchor offsets. */
public record HuntMapDef(
        String id,
        String name,
        int parSeconds,
        Vec3i anchorOrigin,
        Vec3i spawnOffset,
        List<StageDef> stages,
        List<DestructibleDef> destructibles,
        List<TrapDef> traps,
        Map<String, HuntBossDef> bosses,
        List<SafehouseDef> safehouses) {

    public record Vec3i(int x, int y, int z) {
        public static final Vec3i ZERO = new Vec3i(0, 0, 0);

        public Vec3i add(Vec3i other) {
            return new Vec3i(x + other.x, y + other.y, z + other.z);
        }

        public Vec3i sub(Vec3i other) {
            return new Vec3i(x - other.x, y - other.y, z - other.z);
        }

        public Vec3i resolve(Vec3i anchorOrigin, Vec3i placedAnchor) {
            return new Vec3i(
                    x - anchorOrigin.x + placedAnchor.x,
                    y - anchorOrigin.y + placedAnchor.y,
                    z - anchorOrigin.z + placedAnchor.z);
        }
    }

    public enum StageType {
        CLEAR_BREACH, HOLD_TIMER, ESCAPE_RUN, NEST_PURGE, BOSS_ARENA, BRANCH_CHOICE;

        public static StageType parse(String raw) {
            if (raw == null) return CLEAR_BREACH;
            try {
                return valueOf(raw.trim().toUpperCase(java.util.Locale.ROOT));
            } catch (IllegalArgumentException ignored) {
                return CLEAR_BREACH;
            }
        }
    }

    public record PortalDef(String id, Vec3i pos, List<String> enemyPool, int weight) {}

    public record StageDef(
            String id,
            String name,
            StageType type,
            List<String> next,
            int durationSeconds,
            int checkpointCoins,
            boolean isCheckpoint,
            String bossId,
            Vec3i objectivePos,
            int objectiveRadius,
            List<String> destructibleIds,
            List<String> trapIds,
            List<PortalDef> portals,
            int waveBudget,
            int spawnIntervalTicks,
            String branchPrompt,
            Vec3i teleportOffset) {}

    public record DestructibleDef(
            String id,
            String name,
            HuntDestructible.Kind kind,
            Vec3i pos,
            Vec3i boxMin,
            Vec3i boxMax,
            float maxHp,
            int coinReward,
            int frenzyReward,
            float aoeRadius,
            float aoeDamage,
            List<String> spawnPool,
            int spawnIntervalTicks) {}

    public enum TrapType {
        ELECTRIC_GRID, PURGE_GATE, JUMP_PAD, HEAVY_CRATE;

        public static TrapType parse(String raw) {
            if (raw == null) return ELECTRIC_GRID;
            try {
                return valueOf(raw.trim().toUpperCase(java.util.Locale.ROOT));
            } catch (IllegalArgumentException ignored) {
                return ELECTRIC_GRID;
            }
        }
    }

    public record TrapDef(String id, String name, TrapType type, Vec3i pos,
                          float radius, int cost, int durationTicks, int cooldownTicks,
                          float damagePerPulse, String weaponId) {}

    public record SafehouseDef(String id, Vec3i pos, int radius) {}

    public static HuntMapDef fromJson(String json) {
        JsonObject root = JsonParser.parseString(json).getAsJsonObject();
        String id = HuntConfig.str(root, "id", "unnamed");
        String name = HuntConfig.str(root, "name", id);
        int parSeconds = Math.max(60, HuntConfig.intVal(root, "parSeconds", 900));
        Vec3i anchorOrigin = readVec(root, "anchorOrigin", Vec3i.ZERO);
        Vec3i spawnOffset = readVec(root, "spawnOffset", Vec3i.ZERO);

        List<DestructibleDef> destructibles = new ArrayList<>();
        if (root.has("destructibles") && root.get("destructibles").isJsonArray()) {
            for (JsonElement el : root.getAsJsonArray("destructibles")) {
                JsonObject o = el.getAsJsonObject();
                Vec3i pos = readVec(o, "pos", Vec3i.ZERO);
                destructibles.add(new DestructibleDef(
                        HuntConfig.str(o, "id", ""),
                        HuntConfig.str(o, "name", "目标"),
                        HuntDestructible.Kind.parse(HuntConfig.str(o, "kind", "BARRICADE")),
                        pos,
                        readVec(o, "boxMin", pos),
                        readVec(o, "boxMax", pos),
                        Math.max(10f, HuntConfig.floatVal(o, "maxHp", 200f)),
                        Math.max(0, HuntConfig.intVal(o, "coinReward", 100)),
                        Math.max(0, HuntConfig.intVal(o, "frenzyReward", 10)),
                        Math.max(0f, HuntConfig.floatVal(o, "aoeRadius", 5f)),
                        Math.max(0f, HuntConfig.floatVal(o, "aoeDamage", 40f)),
                        readStrings(o, "spawnPool"),
                        Math.max(20, HuntConfig.intVal(o, "spawnIntervalTicks", 80))));
            }
        }

        List<TrapDef> traps = new ArrayList<>();
        if (root.has("traps") && root.get("traps").isJsonArray()) {
            for (JsonElement el : root.getAsJsonArray("traps")) {
                JsonObject o = el.getAsJsonObject();
                traps.add(new TrapDef(
                        HuntConfig.str(o, "id", ""),
                        HuntConfig.str(o, "name", "机关"),
                        TrapType.parse(HuntConfig.str(o, "type", "ELECTRIC_GRID")),
                        readVec(o, "pos", Vec3i.ZERO),
                        Math.max(1f, HuntConfig.floatVal(o, "radius", 5f)),
                        Math.max(0, HuntConfig.intVal(o, "cost", 200)),
                        Math.max(20, HuntConfig.intVal(o, "durationTicks", 200)),
                        Math.max(20, HuntConfig.intVal(o, "cooldownTicks", 400)),
                        Math.max(0f, HuntConfig.floatVal(o, "damagePerPulse", 6f)),
                        HuntConfig.str(o, "weaponId", "tacz:rpg7")));
            }
        }

        Map<String, HuntBossDef> bosses = new LinkedHashMap<>();
        if (root.has("bosses") && root.get("bosses").isJsonArray()) {
            for (JsonElement el : root.getAsJsonArray("bosses")) {
                HuntBossDef b = HuntBossDef.fromJson(el.getAsJsonObject());
                if (!b.id().isEmpty()) bosses.put(b.id(), b);
            }
        }

        List<SafehouseDef> safehouses = new ArrayList<>();
        if (root.has("safehouses") && root.get("safehouses").isJsonArray()) {
            for (JsonElement el : root.getAsJsonArray("safehouses")) {
                JsonObject o = el.getAsJsonObject();
                safehouses.add(new SafehouseDef(
                        HuntConfig.str(o, "id", "safe"),
                        readVec(o, "pos", Vec3i.ZERO),
                        Math.max(2, HuntConfig.intVal(o, "radius", 6))));
            }
        }

        List<StageDef> stages = new ArrayList<>();
        if (root.has("stages") && root.get("stages").isJsonArray()) {
            for (JsonElement el : root.getAsJsonArray("stages")) {
                JsonObject o = el.getAsJsonObject();
                List<PortalDef> portals = new ArrayList<>();
                if (o.has("portals") && o.get("portals").isJsonArray()) {
                    for (JsonElement pe : o.getAsJsonArray("portals")) {
                        JsonObject po = pe.getAsJsonObject();
                        portals.add(new PortalDef(
                                HuntConfig.str(po, "id", "p"),
                                readVec(po, "pos", Vec3i.ZERO),
                                readStrings(po, "enemyPool"),
                                Math.max(1, HuntConfig.intVal(po, "weight", 1))));
                    }
                }
                stages.add(new StageDef(
                        HuntConfig.str(o, "id", ""),
                        HuntConfig.str(o, "name", ""),
                        StageType.parse(HuntConfig.str(o, "type", "CLEAR_BREACH")),
                        readStrings(o, "next"),
                        Math.max(0, HuntConfig.intVal(o, "durationSeconds", 0)),
                        Math.max(0, HuntConfig.intVal(o, "checkpointCoins", 0)),
                        HuntConfig.boolVal(o, "isCheckpoint", false),
                        HuntConfig.str(o, "bossId", ""),
                        readVec(o, "objectivePos", Vec3i.ZERO),
                        Math.max(1, HuntConfig.intVal(o, "objectiveRadius", 4)),
                        readStrings(o, "destructibleIds"),
                        readStrings(o, "trapIds"),
                        List.copyOf(portals),
                        Math.max(0, HuntConfig.intVal(o, "waveBudget", 0)),
                        Math.max(10, HuntConfig.intVal(o, "spawnIntervalTicks", 40)),
                        HuntConfig.str(o, "branchPrompt", ""),
                        readVec(o, "teleportOffset", spawnOffset)));
            }
        }

        return new HuntMapDef(id, name, parSeconds, anchorOrigin, spawnOffset,
                List.copyOf(stages), List.copyOf(destructibles), List.copyOf(traps),
                Map.copyOf(bosses), List.copyOf(safehouses));
    }

    static Vec3i readVec(JsonObject o, String key, Vec3i fallback) {
        if (!o.has(key) || !o.get(key).isJsonArray()) return fallback;
        JsonArray a = o.getAsJsonArray(key);
        if (a.size() != 3) return fallback;
        return new Vec3i(a.get(0).getAsInt(), a.get(1).getAsInt(), a.get(2).getAsInt());
    }

    static List<String> readStrings(JsonObject o, String key) {
        List<String> out = new ArrayList<>();
        if (!o.has(key) || !o.get(key).isJsonArray()) return out;
        for (JsonElement el : o.getAsJsonArray(key)) {
            if (el.isJsonPrimitive()) out.add(el.getAsString());
        }
        return List.copyOf(out);
    }

    public DestructibleDef destructible(String id) {
        for (var d : destructibles) if (d.id().equals(id)) return d;
        return null;
    }

    public TrapDef trap(String id) {
        for (var t : traps) if (t.id().equals(id)) return t;
        return null;
    }
}
