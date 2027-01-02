package com.sandrone.cs2ai;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.core.Direction;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Survey-space points are translated once. A missing placement pack never defaults to overworld spawn. */
final class TerminalSite {
    private static final ResourceLocation SITE = ResourceLocation.parse("cs2:terminal/site.json");
    private static final ResourceLocation PLAN = ResourceLocation.parse("cs2:terminal/campaign.json");
    private static final String LAYOUT = "terminal-2.2";
    private final Map<String, BlockPos> points = new LinkedHashMap<>();
    private final Map<String, BlockPos> approaches = new HashMap<>();
    private final Map<String, List<BlockPos>> gates = new LinkedHashMap<>();
    private final Map<String, List<BlockPos>> fixtures = new LinkedHashMap<>();
    private final Map<BlockPos, String> original = new LinkedHashMap<>();
    private final Map<String, String> expected = new LinkedHashMap<>();
    private final List<BlockPos> pool, access, grilles = new ArrayList<>(), curtains = new ArrayList<>();
    private record Wire(AABB box, int lowZ, int lowY) {
        boolean contains(Vec3 feet) {
            if (!box.contains(feet)) return false;
            // Five stairs, then the level landing. The space below the
            // bridge is a separate lane, clear of the wire on the treads.
            int top = lowY + Math.min(5, Math.abs((int) Math.floor(feet.z) - lowZ));
            return feet.y >= top - 1 && feet.y < top + 1.5;
        }
    }
    private final List<Wire> wire = new ArrayList<>();
    private final int[][] regions = new int[736][];
    private final BlockPos offset;
    final List<Group> groups = new ArrayList<>();
    final Map<String, List<TerminalFittings.Part>> fittings;
    final int ticks, boardingTicks, cap, armoryCardPercent, scavSurgePercent;
    final List<TerminalBossSquad.Encounter> bosses;
    record Group(String id, String side, String zone, BlockPos center, List<BlockPos> spawn,
                 TerminalMission.Step phase, int radius, int delay, List<List<BlockPos>> paths) {
        int index() { return Integer.parseInt(zone.substring(1)); }
    }

    static TerminalSite load(ResourceManager resources) {
        if (resources.getResource(SITE).isEmpty()) return null;
        try (var a = resources.openAsReader(SITE); var b = resources.openAsReader(PLAN)) {
            return new TerminalSite(JsonParser.parseReader(b).getAsJsonObject(), JsonParser.parseReader(a).getAsJsonObject());
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    TerminalSite(JsonObject plan, JsonObject site) {
        if (!LAYOUT.equals(plan.get("layout").getAsString()) || !LAYOUT.equals(site.get("layout").getAsString())
                || !"minecraft:overworld".equals(site.get("dimension").getAsString()))
            throw new IllegalArgumentException("终点站地图版本或维度不匹配");
        offset = raw(site.get("anchor")).subtract(raw(plan.get("anchor")));
        if (Math.abs((long) offset.getX()) > 29_998_000 || Math.abs((long) offset.getZ()) > 29_998_000
                || offset.getY() < -116 || offset.getY() > 174) throw new IllegalArgumentException("终点站坐标超出主世界");
        ticks = bounded(plan, "minutes", 1, 180) * 1200;
        boardingTicks = bounded(plan, "boardingSeconds", 10, 600) * 20;
        cap = Math.min(26, bounded(plan, "actorCap", 10, 30));
        var surge = plan.get("scavSurgePercent");
        if (surge == null || !surge.isJsonPrimitive() || !surge.getAsJsonPrimitive().isNumber()
                || !surge.getAsString().matches("[0-9]{1,3}"))
            throw new IllegalArgumentException("请同步终点站战役数据包并检查 scavSurgePercent");
        scavSurgePercent = bounded(plan, "scavSurgePercent", 0, 100);
        armoryCardPercent = bounded(plan, "armoryCardPercent", 0, 100);
        var choices = new ArrayList<TerminalBossSquad.Encounter>();
        for (var row : plan.getAsJsonArray("bosses")) {
            choices.add(TerminalBossSquad.Encounter.valueOf(row.getAsString().toUpperCase(java.util.Locale.ROOT)));
        }
        if (choices.size() != TerminalBossSquad.Z08_POOL.size() || !choices.containsAll(TerminalBossSquad.Z08_POOL))
            throw new IllegalArgumentException("货场首领池必须包含五种不同的首领");
        bosses = List.copyOf(choices);
        plan.getAsJsonObject("points").entrySet().forEach(e -> points.put(e.getKey(), pos(e.getValue())));
        plan.getAsJsonObject("approaches").entrySet().forEach(e -> approaches.put(e.getKey(), pos(e.getValue())));
        plan.getAsJsonObject("blocks").entrySet().forEach(e -> expected.put(e.getKey(), e.getValue().getAsString()));
        plan.getAsJsonObject("gates").entrySet().forEach(e -> gates.put(e.getKey(), volume(e.getValue(), 45)));
        fittings = TerminalFittings.parse(plan.getAsJsonObject("fittings"));
        fittings.keySet().forEach(this::point);
        pool = volume(plan.get("pool"), 1960);
        access = volume(plan.get("access"), 9);
        for (var p : plan.getAsJsonArray("grilles")) {
            grilles.add(pos(p));
            grilles.add(pos(p).above());
        }
        for (var curtain : plan.getAsJsonArray("curtains")) curtains.addAll(volume(curtain, 54));
        // Only measured tread-to-tread transitions can change a fuel
        // waypoint's height. A service stair carries no barbed wire.
        var rises = new HashMap<BlockPos, BlockPos>();
        for (var row : plan.getAsJsonArray("bundStairs")) {
            var s = row.getAsJsonObject();
            var start = pos(s.get("start"));
            var end = pos(s.get("end"));
            var delta = end.subtract(start);
            if (bounded(s, "width", 1, 1) != 1 || local(start).getY() != 65 || delta.getY() != 3
                    || Math.max(Math.abs(delta.getX()), Math.abs(delta.getZ())) != 4
                    || Math.min(Math.abs(delta.getX()), Math.abs(delta.getZ())) != 0)
                throw new IllegalArgumentException("罐区折返梯尺寸无效");
            addSteps(rises, start, end);
        }
        if (rises.size() != 24 * 3) throw new IllegalArgumentException("罐区折返梯缺失");
        for (var row : plan.getAsJsonArray("wire")) {
            var s = row.getAsJsonObject();
            var start = pos(s.get("start"));
            var end = pos(s.get("end"));
            int width = bounded(s, "width", 1, 5);
            if (start.getX() != end.getX() || Math.abs(start.getZ() - end.getZ()) != 6
                    || end.getY() - start.getY() != 5 || width != 3)
                throw new IllegalArgumentException("过管梯的尺寸与铁丝网不匹配");
            for (int i = 0; i < width; i++) addSteps(rises, start.east(i), end.east(i));
            wire.add(new Wire(AABB.encapsulatingFullBlocks(start, end.east(width - 1)).inflate(0, .5, 0),
                    start.getZ(), start.getY()));
        }
        var spans = new ArrayList<List<Integer>>();
        for (int z = 0; z < regions.length; z++) spans.add(new ArrayList<>());
        for (var entry : plan.getAsJsonObject("zones").entrySet()) {
            int zone = Integer.parseInt(entry.getKey().substring(1));
            for (var row : entry.getValue().getAsJsonArray()) {
                var r = row.getAsJsonArray();
                for (int z = r.get(1).getAsInt(); z <= r.get(3).getAsInt(); z++)
                    spans.get(z).addAll(List.of(r.get(0).getAsInt(), r.get(2).getAsInt(), zone));
            }
        }
        for (int z = 0; z < regions.length; z++) regions[z] = spans.get(z).stream().mapToInt(Integer::intValue).toArray();
        var ids = new java.util.HashSet<String>();
        var occupied = new java.util.HashSet<BlockPos>();
        for (var row : plan.getAsJsonArray("groups")) {
            var g = row.getAsJsonObject();
            var spawns = new ArrayList<BlockPos>();
            for (var p : g.getAsJsonArray("spawn")) spawns.add(pos(p));
            var paths = new ArrayList<List<BlockPos>>();
            for (var route : g.getAsJsonArray("paths")) {
                var path = new ArrayList<BlockPos>();
                for (var waypoint : route.getAsJsonArray()) path.add(pos(waypoint));
                // The pier transfer patrol uses the last and third-to-last points.
                if (path.isEmpty() || path.size() > 96 || path.size() < 3 && "pier".equals(g.get("id").getAsString()))
                    throw new IllegalArgumentException("终点站巡逻路径无效");
                paths.add(List.copyOf(path));
            }
            var group = new Group(g.get("id").getAsString(), g.get("faction").getAsString(), g.get("zone").getAsString(),
                    pos(g.get("center")), List.copyOf(spawns),
                    TerminalMission.Step.valueOf(g.get("phase").getAsString()),
                    bounded(g, "radius", 12, 96), bounded(g, "delay", 0, 1200), List.copyOf(paths));
            if (spawns.isEmpty() || spawns.size() > 10 || !ids.add(group.id()) || paths.size() != spawns.size()
                    || zone(group.center()) != group.index() || occupied.size() + spawns.size() > 160
                    || spawns.stream().anyMatch(p -> !occupied.add(p) || zone(p) != group.index() || p.distSqr(group.center()) > 62 * 62)
                    || !List.of("fox", "scav", "civilian", "garrison", "boss").contains(group.side())
                    || "boss".equals(group.side()) && (spawns.size() < 7 || !group.zone().equals("Z08")))
                throw new IllegalArgumentException("战区刷点无效 " + group.id());
            for (int i = 0; i < paths.size(); i++) {
                var from = spawns.get(i);
                for (var to : paths.get(i)) {
                    boolean fuel = group.id().equals("fuel") && group.index() == 6;
                    boolean stair = from.getY() != to.getY();
                    boolean landing = fuel && (to.equals(rises.get(from)) || from.equals(rises.get(to)))
                            || group.id().equals("armory") && group.index() == 2 && stair && officeStep(from, to)
                            || group.id().equals("pier") && group.index() == 10 && Math.min(from.getX(), to.getX()) - offset.getX() == 125;
                    if ((zone(to) != group.index() && !(fuel && zone(to) == 7))
                            || from.distManhattan(to) > 10
                            || stair && (!landing || from.distManhattan(to) != 2 || Math.abs(from.getY() - to.getY()) != 1))
                        throw new IllegalArgumentException("终点站巡逻路径断开 " + group.id());
                    from = to;
                }
                if (!from.equals(group.center()) && !TerminalRoutes.authored(group.id()))
                    throw new IllegalArgumentException("终点站巡逻终点无效 " + group.id());
                if (TerminalRoutes.authored(group.id())) {
                    var range = TerminalRoutes.bounds(this, group);
                    if (!range.contains(spawns.get(i).getBottomCenter())
                            || paths.get(i).stream().anyMatch(p -> !range.contains(p.getBottomCenter())))
                        throw new IllegalArgumentException("终点站巡逻点越界 " + group.id());
                }
            }
            groups.add(group);
        }
        TerminalHorde.validate(groups);
        for (var entry : plan.getAsJsonObject("fixtures").entrySet()) {
            var cells = new ArrayList<BlockPos>();
            for (var row : entry.getValue().getAsJsonArray()) {
                var cell = row.getAsJsonObject();
                var p = pos(cell.get("at"));
                if (original.put(p, cell.get("from").getAsString()) != null || original.size() > 96)
                    throw new IllegalArgumentException("终点站场景方块重复或超限");
                cells.add(p);
            }
            if (cells.isEmpty()) throw new IllegalArgumentException("终点站机关为空");
            fixtures.put(entry.getKey(), List.copyOf(cells));
        }
        if (!fixtures.keySet().equals(java.util.Set.of("start", "signal", "lobby", "side", "mesh", "window", "crate"))
                || fixtures.get("lobby").size() != 4 || fixtures.get("mesh").size() != 9
                || fixtures.get("side").size() != 2
                || !fixtures.get("side").getLast().equals(fixtures.get("side").getFirst().above())
                || fixtures.get("start").size() != 2 || fixtures.get("signal").size() != 1
                || access.size() != 6 || wire.size() != 2)
            throw new IllegalArgumentException("终点站临时机关不完整");
        for (var name : List.of("aid", "rations", "body", "start", "reader", "mesh", "kit2", "kit3", "diagram", "workshop",
                "armory_a", "armory_c", "note1", "note2", "note3", "note4")) point(name);
        for (int i = 1; i <= 10; i++) point("locker" + i);
        for (int i = 1; i <= 6; i++) point("sz" + i);
        for (int i = 1; i <= 10; i++) point("ep" + i);
        if (!point("spawn").equals(raw(site.get("anchor"))) || grilles.size() != 14 || curtains.size() != 108
                || !gates.keySet().equals(java.util.Set.of("armory_lock", "d3", "heavy", "pump_gate", "evac", "evac_exit"))
                || !points.keySet().containsAll(java.util.Set.of("spawn", "key1", "key2", "key3", "gear", "alpha1", "card",
                        "d3", "second", "kit", "drain", "pier_key", "fork", "ramp", "exit"))
                || !points.keySet().containsAll(gates.keySet())
                || !points.keySet().equals(expected.keySet()) || groups.stream().filter(g -> "boss".equals(g.side())).count() != 1)
            throw new IllegalArgumentException("终点站配置不完整");
    }

    private static int bounded(JsonObject data, String key, int min, int max) {
        int n = data.get(key).getAsInt();
        if (n < min || n > max) throw new IllegalArgumentException(key);
        return n;
    }

    private static BlockPos raw(JsonElement point) {
        var a = point.getAsJsonArray();
        return new BlockPos(a.get(0).getAsInt(), a.get(1).getAsInt(), a.get(2).getAsInt());
    }

    private boolean officeStep(BlockPos from, BlockPos to) {
        var foot = local(from.getY() < to.getY() ? from : to);
        var tread = local(from.getY() < to.getY() ? to : from);
        if (foot.getY() != 65 || tread.getY() != 66 || foot.getZ() != tread.getZ()) return false;
        if (foot.getZ() == 256 || foot.getZ() == 257) {
            if (foot.getX() == 730 && tread.getX() == 731 || foot.getX() == 734 && tread.getX() == 733) return true;
        }
        return foot.getX() == 752 && tread.getX() == 753 && foot.getZ() >= 251 && foot.getZ() <= 252
                || foot.getX() == 757 && tread.getX() == 756 && foot.getZ() >= 245 && foot.getZ() <= 257;
    }

    private static void addSteps(Map<BlockPos, BlockPos> rises, BlockPos start, BlockPos end) {
        int dx = Integer.signum(end.getX() - start.getX());
        int dz = Integer.signum(end.getZ() - start.getZ());
        for (var p = start; p.getY() < end.getY(); p = p.offset(dx, 1, dz)) {
            if (rises.put(p, p.offset(dx, 1, dz)) != null)
                throw new IllegalArgumentException("终点站梯段重叠 " + p);
        }
    }

    private BlockPos pos(JsonElement point) {
        var local = raw(point);
        if (local.getX() < 0 || local.getX() >= 1056 || local.getZ() < 0 || local.getZ() >= 736
                || local.getY() < 52 || local.getY() > 145) throw new IllegalArgumentException("点位越界 " + local);
        return offset.offset(local);
    }

    private List<BlockPos> volume(JsonElement row, int limit) {
        var a = row.getAsJsonArray();
        var lo = pos(a.get(0));
        var hi = pos(a.get(1));
        if (BlockPos.betweenClosedStream(lo, hi).limit(limit + 1).count() > limit)
            throw new IllegalArgumentException("机关范围越界");
        return BlockPos.betweenClosedStream(lo, hi).map(BlockPos::immutable).toList();
    }

    BlockPos point(String key) { return java.util.Objects.requireNonNull(points.get(key), key); }
    BlockPos approach(String key) { return approaches.getOrDefault(key, point(key)); }
    Vec3 feet(String key) { return Vec3.atBottomCenterOf(approach(key)); }
    boolean barbed(Vec3 p) { return wire.stream().anyMatch(box -> box.contains(p)); }

    int zone(BlockPos p) {
        int z = p.getZ() - offset.getZ(), x = p.getX() - offset.getX();
        if (z < 0 || z >= regions.length || p.getY() < offset.getY() + 58 || p.getY() > offset.getY() + 98) return 0;
        var spans = regions[z];
        for (int i = 0; i < spans.length; i += 3)
            if (x >= spans[i] && x <= spans[i + 1]) return spans[i + 2];
        return 0;
    }

    BlockPos local(BlockPos p) { return p.subtract(offset); }
    Vec3 local(Vec3 p) { return p.subtract(offset.getX(), offset.getY(), offset.getZ()); }
    AABB bounds(double x, double y, double z, double u, double v, double w) {
        return new AABB(x, y, z, u, v, w).move(offset);
    }

    boolean dock(Vec3 p) {
        var q = local(p);
        return q.x >= 317.50 && q.x < 331.86 && q.y >= 63.97 && q.y < 68.41
                && q.z >= 655.07 && q.z < 660.87;
    }

    boolean aboard(Vec3 p) {
        var to = feet("exit");
        return p.x >= to.x - 2.5 && p.x < to.x + 2.5 && p.z >= to.z - 2.5 && p.z < to.z + 2.5
                && p.y >= to.y - .25 && p.y < to.y + 2;
    }

    private static void check(ServerLevel level, BlockPos p, boolean ok) {
        if (!ok) throw new IllegalStateException("终点站机关与地图不符 " + p + " " + level.getBlockState(p));
    }

    private BlockPos lamp() { return point("drain").offset(1, 1, 0); }
    private BlockPos lever() { return point("drain").above(2); }

    // Even getBlockState can generate terrain. Check loaded chunks or existing Anvil
    // location tables first, so an early admin check cannot occupy an empty map site.
    private void requireTerrain(ServerLevel level) {
        var chunks = new java.util.LinkedHashSet<ChunkPos>();
        java.util.function.Consumer<BlockPos> collect = p -> {
            if (!level.getWorldBorder().isWithinBounds(p))
                throw new IllegalStateException("终点站超出世界边界 " + p);
            chunks.add(new ChunkPos(p));
        };
        points.values().forEach(collect);
        original.keySet().forEach(collect);
        approaches.values().forEach(collect);
        for (var group : groups) group.spawn().forEach(collect);
        gates.values().forEach(ps -> ps.forEach(collect));
        for (var blocks : List.of(pool, access, curtains, grilles)) blocks.forEach(collect);
        collect.accept(point("spawn").west());
        collect.accept(point("spawn").east());
        collect.accept(lamp());
        var root = level.getServer().getWorldPath(LevelResource.ROOT).resolve("region");
        var headers = new HashMap<String, ByteBuffer>();
        for (var chunk : chunks) {
            if (level.getChunkSource().getChunkNow(chunk.x, chunk.z) != null) continue;
            var file = "r." + chunk.getRegionX() + "." + chunk.getRegionZ() + ".mca";
            var offsets = headers.get(file);
            if (offsets == null) {
                try (var in = Files.newInputStream(root.resolve(file), StandardOpenOption.READ)) {
                    offsets = ByteBuffer.wrap(in.readNBytes(4096));
                    headers.put(file, offsets);
                } catch (IOException error) {
                    throw new IllegalStateException("终点站地图未就绪 " + file, error);
                }
            }
            int slot = chunk.getRegionLocalX() + 32 * chunk.getRegionLocalZ();
            if (offsets.limit() != 4096 || (offsets.getInt(4 * slot) >>> 8) < 2)
                throw new IllegalStateException("终点站缺少区块 " + chunk);
        }
    }

    ListTag snapshot(ServerLevel level) {
        requireTerrain(level);
        var spawn = point("spawn");
        check(level, spawn, level.getWorldBorder().isWithinBounds(spawn)
                && level.getBlockState(spawn.below()).is(Blocks.CHISELED_QUARTZ_BLOCK));
        for (int i = -1; i <= 1; i++) {
            var p = spawn.offset(i, 0, 0);
            check(level, p, level.isEmptyBlock(p) && level.isEmptyBlock(p.above())
                    && !level.getBlockState(p.below()).isAir());
        }
        // Verify mission fixtures before spending any passes. Never write to a container.
        for (var entry : expected.entrySet()) {
            var p = point(entry.getKey());
            var id = BuiltInRegistries.BLOCK.getKey(level.getBlockState(p).getBlock());
            check(level, p, level.getWorldBorder().isWithinBounds(p)
                    && id.equals(ResourceLocation.withDefaultNamespace(entry.getValue())));
        }
        var changed = new java.util.LinkedHashSet<BlockPos>();
        for (var gate : gates.entrySet()) {
            for (var p : gate.getValue()) {
                var s = level.getBlockState(p);
                boolean heavy = gate.getKey().equals("heavy");
                check(level, p, heavy ? s.is(Blocks.IRON_BARS) || s.is(Blocks.CYAN_TERRACOTTA)
                        || s.is(Blocks.LIGHT_GRAY_CONCRETE) || s.is(Blocks.SMOOTH_STONE)
                        : s.is(Blocks.IRON_DOOR) && !s.getValue(DoorBlock.OPEN));
                changed.add(p);
            }
        }
        for (var p : grilles) check(level, p, level.getBlockState(p).is(Blocks.IRON_BLOCK));
        for (var p : access) check(level, p, level.getBlockState(p).is(Blocks.IRON_BLOCK));
        for (var p : curtains) check(level, p, level.getBlockState(p).is(Blocks.BARRIER));
        changed.addAll(grilles);
        changed.addAll(access);
        changed.addAll(curtains);
        int low = 0, high = 0;
        for (var p : pool) {
            if (level.getBlockState(p).is(Blocks.WATER)) {
                changed.add(p);
                if (p.getY() == offset.getY() + 63) low++;
                if (p.getY() == offset.getY() + 64) high++;
            }
        }
        check(level, point("drain"), low == 269 && high == 269 && level.getBlockState(lamp()).is(Blocks.RED_CONCRETE)
                && level.getBlockState(lever()).is(Blocks.LEVER));
        changed.add(lever());
        changed.add(lamp());
        for (int i = 1; i <= 10; i++) {
            var p = point("ep" + i).above();
            check(level, p, level.getBlockState(p).is(i == 2 ? Blocks.RED_CONCRETE : Blocks.LIME_CONCRETE));
            changed.add(p);
        }
        for (var cell : original.entrySet()) {
            var p = cell.getKey();
            var block = level.getBlockState(p).getBlock();
            check(level, p, changed.add(p) && block != Blocks.BEDROCK && block != Blocks.BARRIER
                    && BuiltInRegistries.BLOCK.getKey(block).equals(ResourceLocation.withDefaultNamespace(cell.getValue())));
        }
        var records = new ListTag();
        for (var p : changed) {
            check(level, p, level.getBlockEntity(p) == null);
            records.add(RaidWorld.cell(level, p));
        }
        return records;
    }

    // All edits are in the durable rollback journal before the first block is touched.
    void dress(ServerLevel level) {
        for (var p : fixtures.get("window")) RaidWorld.write(level, p, Blocks.AIR.defaultBlockState());
        for (var p : fixtures.get("crate")) RaidWorld.write(level, p, Blocks.STRIPPED_SPRUCE_WOOD.defaultBlockState());
        var bottom = point("start");
        for (var p : fixtures.get("start")) {
            RaidWorld.write(level, p, Blocks.IRON_DOOR.defaultBlockState().setValue(DoorBlock.FACING, Direction.WEST)
                    .setValue(DoorBlock.HALF, p.equals(bottom) ? DoubleBlockHalf.LOWER : DoubleBlockHalf.UPPER));
        }
        RaidWorld.write(level, bottom.above(2), Blocks.RED_CONCRETE.defaultBlockState());
    }

    void dispatch(ServerLevel level) {
        setDoors(level, fixtures.get("start"), true);
        RaidWorld.write(level, point("start").above(2), Blocks.LIME_CONCRETE.defaultBlockState());
    }

    void unlockArmory(ServerLevel level) {
        // Replace the locked core with one real, closable wooden leaf.
        // Both halves are covered by the original gate journal entry.
        for (var p : gates.get("armory_lock")) {
            var state = Blocks.DARK_OAK_DOOR.defaultBlockState()
                    .setValue(DoorBlock.FACING, Direction.EAST)
                    .setValue(DoorBlock.HALF, p.equals(point("armory_lock")) ? DoubleBlockHalf.LOWER : DoubleBlockHalf.UPPER)
                    .setValue(DoorBlock.OPEN, true);
            RaidWorld.write(level, p, state);
        }
    }

    boolean meshPanel(BlockPos pos) {
        return fixtures.get("mesh").contains(pos);
    }

    boolean innerDoor(BlockPos pos) {
        return fixtures.get("lobby").contains(pos) || fixtures.get("side").contains(pos);
    }

    void toggle(ServerLevel level, BlockPos pos) {
        var state = level.getBlockState(pos);
        if (!state.is(Blocks.DARK_OAK_DOOR) && !state.is(Blocks.SPRUCE_DOOR)
                && !state.is(Blocks.WAXED_WEATHERED_COPPER_DOOR)) return;
        var base = state.getValue(DoorBlock.HALF) == DoubleBlockHalf.UPPER ? pos.below() : pos;
        setDoors(level, List.of(base, base.above()), !state.getValue(DoorBlock.OPEN));
    }

    private void setDoors(ServerLevel level, List<BlockPos> cells, boolean open) {
        for (var p : cells) {
            var state = level.getBlockState(p);
            check(level, p, state.getBlock() instanceof DoorBlock);
            RaidWorld.write(level, p, state.setValue(DoorBlock.OPEN, open));
        }
    }

    void breach(ServerLevel level) {
        var hatch = point("heavy");
        for (var p : List.of(hatch, hatch.above())) {
            check(level, p, gates.get("heavy").contains(p) && level.getBlockState(p).is(Blocks.CYAN_TERRACOTTA));
            RaidWorld.write(level, p, Blocks.AIR.defaultBlockState());
        }
    }

    void release(ServerLevel level, String kind) {
        for (var p : fixtures.get(kind)) RaidWorld.write(level, p, Blocks.AIR.defaultBlockState());
    }

    boolean perimeter(BlockPos p) {
        if (zone(p) != 0 || p.getY() < offset.getY() + 60 || p.getY() > offset.getY() + 76) return false;
        int x = p.getX() - offset.getX(), z = p.getZ() - offset.getZ();
        // Only the outer shore and the back of the railway. Never interior voids or the pier.
        return x >= 677 && x <= 832 && z >= 475 && z <= 485
                || x >= 133 && x <= 377 && z >= 533 && z <= 543;
    }

    void panel(ServerLevel level, String key, boolean fixed) {
        RaidWorld.write(level, point(key).above(), (fixed ? Blocks.LIME_CONCRETE : Blocks.RED_CONCRETE).defaultBlockState());
    }

    void open(ServerLevel level, String key) {
        if (key.equals("heavy")) {
            for (var p : gates.get(key)) RaidWorld.write(level, p, Blocks.AIR.defaultBlockState());
        } else setDoors(level, gates.get(key), true);
        if (key.equals("evac")) {
            setDoors(level, gates.get("evac_exit"), true);
            for (var p : curtains) {
                RaidWorld.write(level, p, (p.getY() < offset.getY() + 60 ? Blocks.WATER : Blocks.AIR).defaultBlockState());
            }
        }
    }

    void reopenCheckpoint(ServerLevel level) {
        setDoors(level, gates.get("evac"), true);
        setDoors(level, gates.get("evac_exit"), true);
    }

    void closeCheckpoint(ServerLevel level) {
        setDoors(level, gates.get("evac"), false);
        setDoors(level, gates.get("evac_exit"), false);
    }

    void pump(ServerLevel level, int age) {
        if (age == 0) {
            RaidWorld.write(level, lever(), level.getBlockState(lever()).setValue(LeverBlock.POWERED, true));
            RaidWorld.write(level, lamp(), Blocks.LIME_CONCRETE.defaultBlockState());
        } else if (age == TerminalGates.LAYER_TICKS || age == TerminalGates.DRAIN_TICKS) {
            int y = offset.getY() + (age == TerminalGates.LAYER_TICKS ? 64 : 63);
            for (var p : pool) {
                if (p.getY() == y && level.getBlockState(p).is(Blocks.WATER)) RaidWorld.write(level, p, Blocks.AIR.defaultBlockState());
            }
            if (age == TerminalGates.DRAIN_TICKS) for (var p : access) RaidWorld.write(level, p, Blocks.AIR.defaultBlockState());
        }
    }

    void openGrilles(ServerLevel level) {
        for (var p : grilles) RaidWorld.write(level, p, Blocks.AIR.defaultBlockState());
    }
}
