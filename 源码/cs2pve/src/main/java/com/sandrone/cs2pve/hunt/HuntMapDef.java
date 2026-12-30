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
        List<SafehouseDef> safehouses,
        List<InteractionDef> interactions) {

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

    /** Inclusive map-space block/foot coordinates, before applying the deployment anchor. */
    public record Box(Vec3i min, Vec3i max) {
        public Box {
            if (max.x < min.x || max.y < min.y || max.z < min.z) {
                throw new IllegalArgumentException("区域坐标逆序 " + min + " ~ " + max);
            }
        }

        public boolean contains(Vec3i p) {
            return p.x >= min.x && p.x <= max.x && p.y >= min.y && p.y <= max.y && p.z >= min.z && p.z <= max.z;
        }

        public boolean intersects(Box other) {
            return max.x >= other.min.x && min.x <= other.max.x
                    && max.y >= other.min.y && min.y <= other.max.y
                    && max.z >= other.min.z && min.z <= other.max.z;
        }

        public long volume() {
            return Math.multiplyExact(Math.multiplyExact(max.x - (long) min.x + 1,
                    max.y - (long) min.y + 1), max.z - (long) min.z + 1);
        }

        public Vec3i floorCenter() {
            return new Vec3i(min.x + (max.x - min.x) / 2, min.y, min.z + (max.z - min.z) / 2);
        }
    }

    public record PortalDef(String id, Vec3i pos, List<String> enemyPool, int weight, String requiresNest) {
        public PortalDef(String id, Vec3i pos, List<String> enemyPool, int weight) {
            this(id, pos, enemyPool, weight, "");
        }
    }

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
            Vec3i teleportOffset,
            int act,
            Box arrival,
            boolean assembly,
            boolean confirm,
            List<Box> gates,
            List<Box> entryGates,
            Box arena,
            int supplyRounds,
            String briefing) {
        /** Boss fights transfer the whole squad through a still-solid wall; charges must hit it too. */
        public boolean openEntryOnActivation() { return arena == null; }

        public Vec3i regroupPoint() {
            return arena != null && arrival != null ? arrival.floorCenter() : teleportOffset;
        }
    }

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
        ELECTRIC_GRID, PURGE_GATE, JUMP_PAD, HEAVY_CRATE, AMMO_STATION;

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

    public enum InteractionAction { READY, SHOP, TRAP }

    public record InteractionDef(InteractionAction action, Box area, List<String> blocks,
                                 String stageId, String trapId, boolean safeOnly) {}

    public InteractionDef interactionAt(Vec3i pos, String block, String stageId) {
        for (var point : interactions) {
            if ((point.stageId().isEmpty() || point.stageId().equals(stageId))
                    && point.area().contains(pos) && point.blocks().contains(block)) return point;
        }
        return null;
    }

    public static boolean isMetroZero(String mapId) {
        return HuntDeployment.METRO.equals(mapId);
    }

    static boolean canSelect(String mapId, boolean operator) {
        return isMetroZero(mapId) || operator;
    }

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
                if (b.id().isBlank() || bosses.putIfAbsent(b.id(), b) != null) {
                    throw new IllegalArgumentException("Boss ID 为空或重复 " + b.id());
                }
            }
        }

        List<InteractionDef> interactions = new ArrayList<>();
        if (root.has("interactions")) {
            for (var el : root.getAsJsonArray("interactions")) {
                var point = el.getAsJsonObject();
                var action = InteractionAction.valueOf(HuntConfig.str(point, "action", ""));
                var blocks = readStrings(point, "blocks");
                if (blocks.isEmpty() || blocks.stream().anyMatch(idStr -> !idStr.matches("[a-z0-9_.-]+:[a-z0-9_./-]+"))) {
                    throw new IllegalArgumentException("交互点必须指定完整方块 ID");
                }
                interactions.add(new InteractionDef(action, readBox(point.get("area")), List.copyOf(blocks),
                        HuntConfig.str(point, "stageId", ""), HuntConfig.str(point, "trapId", ""),
                        point.has("safeOnly") && point.get("safeOnly").getAsBoolean()));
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
                                Math.clamp(HuntConfig.intVal(po, "weight", 1), 1, 10000),
                                HuntConfig.str(po, "requiresNest", "")));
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
                        readVec(o, "teleportOffset", spawnOffset),
                        HuntConfig.intVal(o, "act", 0),
                        o.has("arrival") ? readBox(o.get("arrival")) : null,
                        HuntConfig.boolVal(o, "assembly", false),
                        HuntConfig.boolVal(o, "confirm", false),
                        readBoxes(o, "gates"),
                        readBoxes(o, "entryGates"),
                        o.has("arena") ? readBox(o.get("arena")) : null,
                        Math.clamp(HuntConfig.intVal(o, "supplyRounds", 0), 0, 500),
                        HuntConfig.str(o, "briefing", "")));
            }
        }

        return new HuntMapDef(id, name, parSeconds, anchorOrigin, spawnOffset,
                List.copyOf(stages), List.copyOf(destructibles), List.copyOf(traps),
                Map.copyOf(bosses), List.copyOf(safehouses), List.copyOf(interactions));
    }

    static Vec3i readVec(JsonObject o, String key, Vec3i fallback) {
        if (!o.has(key)) return fallback;
        JsonArray a = o.getAsJsonArray(key);
        if (a.size() != 3) throw new IllegalArgumentException(key + " 需要三个整数坐标");
        return readPoint(a, 0);
    }

    private static Vec3i readPoint(JsonArray a, int start) {
        return new Vec3i(a.get(start).getAsBigDecimal().intValueExact(),
                a.get(start + 1).getAsBigDecimal().intValueExact(),
                a.get(start + 2).getAsBigDecimal().intValueExact());
    }

    private static Box readBox(JsonElement el) {
        JsonArray a = el.getAsJsonArray();
        if (a.size() != 6) throw new IllegalArgumentException("区域需要六个整数坐标");
        return new Box(readPoint(a, 0), readPoint(a, 3));
    }

    private static List<Box> readBoxes(JsonObject o, String key) {
        if (!o.has(key)) return List.of();
        List<Box> boxes = new ArrayList<>();
        for (JsonElement el : o.getAsJsonArray(key)) boxes.add(readBox(el));
        return List.copyOf(boxes);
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
