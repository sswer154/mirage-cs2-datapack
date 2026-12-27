package com.sandrone.cs2ai;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

/** Compile in memory. The manifest owns absolute gameplay coordinates, the layout only materials and ship-local props. */
final class RaidStagePlan {
    record Anchor(int[] at, String block) {}
    record Config(boolean enabled, int version, List<Anchor> anchors, Map<String, List<String>> gates,
                  String foyer, Map<String, List<String>> stations, boolean eventFixtures, Map<String, String> barrelFacing) {}
    record Cell(String label, String state, String gate, boolean lintel, boolean cache) {}
    record Prop(BlockPos local, String state) {}
    @FunctionalInterface
    interface Scene {
        List<Prop> select(UUID match);
        Scene NONE = match -> List.of();
    }

    private final BlockPos offset;
    private final RaidWorldPlan.ChunkTickets chunks;
    final Map<BlockPos, String> anchors = new LinkedHashMap<>();
    final Map<BlockPos, Cell> cells = new LinkedHashMap<>();

    static Config config(JsonObject data) {
        if (data == null) return null;
        if (!data.has("enabled") || !data.get("enabled").isJsonPrimitive()
                || !data.getAsJsonPrimitive("enabled").isBoolean()) throw new IllegalArgumentException("stage_layout.enabled");
        if (!data.get("enabled").getAsBoolean()) return null;
        var c = new Gson().fromJson(data, Config.class);
        if (c.version != 1 || c.anchors == null || c.anchors.size() < 3 || c.anchors.size() > 16
                || c.gates == null || c.stations == null || c.barrelFacing == null)
            throw new IllegalArgumentException("stage_layout.json 版本或必填字段不符");
        return c;
    }

    RaidStagePlan(RaidWorldPlan plan, Config config) {
        offset = plan.ship().offset();
        chunks = plan.chunkTickets();
        if (chunks.maxChunkX() - chunks.minChunkX() > 5 || chunks.maxChunkZ() - chunks.minChunkZ() > 19)
            throw new IllegalArgumentException("船体区块范围异常");
        for (var a : config.anchors) {
            var pos = local(a.at);
            if (a.block == null || a.block.isBlank() || anchors.putIfAbsent(pos, a.block) != null)
                throw problem(pos, "地标重复或无效");
        }
    }

    private BlockPos local(int[] xyz) {
        if (xyz == null || xyz.length != 3) throw new IllegalArgumentException("需要三维船体坐标");
        return check(offset.offset(xyz[0], xyz[1], xyz[2]));
    }

    private BlockPos check(BlockPos p) {
        var q = p.subtract(offset);
        int x = p.getX() >> 4, z = p.getZ() >> 4;
        if (Math.abs((long)p.getX()) >= 30000000 || Math.abs((long)p.getZ()) >= 30000000
                || p.getY() < -64 || p.getY() > 319 || q.getX() < -32 || q.getX() > 31
                || q.getY() < 55 || q.getY() > 111 || q.getZ() < -144 || q.getZ() > 143
                || x < chunks.minChunkX() || x > chunks.maxChunkX() || z < chunks.minChunkZ() || z > chunks.maxChunkZ())
            throw problem(p, "超出船体、世界或区块票范围");
        for (var box : RaidShipDoors.legacyLowerEntrances(offset))
            if (box.has(p)) throw problem(p, "D044/D045 已取消托管");
        return p;
    }

    static IllegalArgumentException problem(BlockPos p, String text) {
        return new IllegalArgumentException(text + " (" + p.toShortString() + ")");
    }

    private void put(BlockPos p, Cell cell) {
        check(p);
        if (anchors.containsKey(p) || cells.putIfAbsent(p, cell) != null)
            throw problem(p, "布置点冲突 " + cell.label);
    }

    private void prop(BlockPos pos, String name, String state) {
        if (state == null || state.contains("_door") || state.contains("barrel"))
            throw problem(pos, "设施不可冒充门或补给桶");
        put(pos, new Cell(name, state, null, false, false));
    }

    // Explicit opposite hinges. A real double door always consumes exactly the bottom four cells.
    private static String door(String spec, RaidRules.Box box, BlockPos p) {
        var args = spec.split(" ", -1);
        var facing = args.length == 2 ? Direction.byName(args[1]) : null;
        if (facing == null || facing.getAxis() == Direction.Axis.Y
                || !Set.of("waxed_copper_door", "iron_door", "birch_door").contains(args[0]))
            throw problem(p, "门材质或朝向无效 " + spec);
        var span = box.max().subtract(box.min());
        var along = facing.getClockWise();
        if (span.get(facing.getAxis()) != 0 || span.get(along.getAxis()) != 1 || span.getY() < 1 || span.getY() > 2)
            throw problem(p, "门朝向与双扇门面不符");
        boolean left = box.has(p.relative(along));
        return args[0] + "[facing=" + args[1] + ",hinge=" + (left ? "left" : "right")
                + ",half=" + (p.getY() == box.min().getY() ? "lower" : "upper") + ",open=false,powered=false]";
    }

    private void gates(JsonObject map, RaidWorldPlan plan, Config config) {
        var found = new HashSet<String>();
        var templates = new LinkedHashMap<RaidRules.Box, String>();
        for (var entry : map.getAsJsonArray("gates")) {
            var gate = RaidRules.Gate.read(entry.getAsJsonObject());
            var styles = config.gates.get(gate.id());
            if (!found.add(gate.id()) || styles == null || styles.size() != gate.faces().size())
                throw new IllegalArgumentException("门面数量与布置不符 " + gate.id());
            for (int i = 0; i < styles.size(); ++i) {
                var box = gate.faces().get(i);
                check(box.min());
                check(box.max());
                String style = styles.get(i);
                if (style == null || templates.putIfAbsent(box, style) != null) throw problem(box.min(), "重叠或缺失的门面");
                if ((gate.id().equals("chain") || gate.id().equals("frozen")) && !style.equals("panel"))
                    throw problem(box.min(), "锁链门与冰封舱口须保留实心结构");
            }
        }
        if (!found.equals(config.gates.keySet())) throw new IllegalArgumentException("门禁列表与布置不符");
        for (var face : plan.faces()) {
            var pos = face.pos();
            String spec = templates.get(face.box());
            boolean panel = "panel".equals(spec);
            boolean lintel = !panel && pos.getY() == face.box().min().getY() + 2;
            if (face.ordinary() && (panel || spec.startsWith("iron_door "))) throw problem(pos, "普通门必须可手动开关");
            String state = panel || lintel ? face.state() : door(spec, face.box(), pos);
            put(pos, new Cell(face.gate(), state, face.ordinary() ? null : face.gate(), lintel, false));
        }
        for (var box : templates.keySet()) {
            var span = box.max().subtract(box.min());
            if ((span.getX() + 1) * (span.getY() + 1) * (span.getZ() + 1) > 64)
                throw problem(box.min(), "门面范围过大");
            for (var p : BlockPos.betweenClosed(box.min(), box.max()))
                if (!cells.containsKey(p)) throw problem(p, "门面缺格");
        }
        var feet = plan.ship().eastFoyerDoors();
        var foyer = new RaidRules.Box(feet.getFirst(), feet.getLast().above());
        for (var foot : feet) for (var p : List.of(foot, foot.above())) {
            put(p, new Cell("D117", door(config.foyer, foyer, p), null, false, false));
        }
    }

    void populate(JsonObject map, RaidWorldPlan plan, Config config, JsonObject events, List<BlockPos> oldStairs,
                  Scene scene, UUID match) {
        gates(map, plan, config);
        for (var p : oldStairs) prop(p, "旧楼梯门", "air");

        var stations = new LinkedHashMap<String, List<BlockPos>>();
        var rules = new RaidRules(map, 0);
        rules.stations.forEach((p, s) -> stations.computeIfAbsent(s.id(), k -> new ArrayList<>()).add(p));
        for (var id : stations.keySet()) {
            var points = stations.get(id);
            var materials = config.stations.get(id);
            if (materials == null || materials.size() != points.size()) throw problem(points.getFirst(), "交互点数量不符 " + id);
            for (int i = 0; i < points.size(); ++i) prop(points.get(i), id, materials.get(i));
        }
        if (!stations.keySet().containsAll(Set.of("green_flare", "engine_keycard", "armory", "repair_bench",
                "blowtorch_kitchen", "blowtorch_crew"))) throw new IllegalArgumentException("缺少破冰船任务交互点");

        // The captain relocation changes the coordinates in both plan and manifest, not the roll count.
        var ids = new HashSet<String>();
        for (int i = 0; i < plan.caches().size(); ++i) {
            var cache = plan.caches().get(i);
            var row = map.getAsJsonArray("loot").get(i).getAsJsonObject();
            String id = row.get("id").getAsString();
            String facing = cache.temporary() ? "up" : config.barrelFacing.getOrDefault(id, "up");
            if (!ids.add(id) || facing == null || Direction.byName(facing) == null) throw problem(cache.pos(), "物资点重复或朝向无效 " + id);
            put(cache.pos(), new Cell(id, "barrel[facing=" + facing + ",open=false]", null, false, true));
        }
        if (config.eventFixtures && events != null && events.has("enabled") && events.get("enabled").getAsBoolean()
                && events.has("events") && events.get("events").getAsBoolean()) {
            if (events.has("relay")) prop(offset.offset(RaidRules.pos(events.getAsJsonArray("relay"))), "rescue", "cartography_table");
            if (events.has("breakers")) for (var raw : events.getAsJsonArray("breakers")) {
                var xyz = RaidRules.pos(raw.getAsJsonArray());
                prop(offset.offset(xyz), "blackout", "blast_furnace[facing=" + (xyz.getX() < 0 ? "east" : "west") + "]");
            }
        }
        // A future scene contributes to the very same validation, journal and rollback as fixed props.
        for (var prop : scene.select(match)) prop(offset.offset(prop.local), "scene", prop.state);
        if (events != null && events.has("lamps")) for (var raw : events.getAsJsonArray("lamps")) {
            var p = offset.offset(RaidRules.pos(raw.getAsJsonArray()));
            if (cells.containsKey(p)) throw problem(p, "不能与停电灯位重叠");
        }
    }
}
