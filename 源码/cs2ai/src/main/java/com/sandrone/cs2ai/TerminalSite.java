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
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Survey-space points are translated once. A missing placement pack never defaults to overworld spawn. */
final class TerminalSite {
    private static final ResourceLocation SITE = ResourceLocation.parse("cs2:terminal/site.json");
    private static final ResourceLocation PLAN = ResourceLocation.parse("cs2:terminal/campaign.json");
    private static final String LAYOUT = "terminal-2.1";
    private final Map<String, BlockPos> points = new LinkedHashMap<>();
    private final Map<String, BlockPos> approaches = new HashMap<>();
    private final Map<String, List<BlockPos>> gates = new LinkedHashMap<>();
    private final Map<String, List<BlockPos>> fixtures = new LinkedHashMap<>();
    private final Map<BlockPos, String> original = new LinkedHashMap<>();
    private final Map<String, String> expected = new LinkedHashMap<>();
    private final List<BlockPos> pool, access, grilles = new ArrayList<>(), curtains = new ArrayList<>();
    private final List<AABB> wire = new ArrayList<>();
    private final int[][] regions = new int[736][];
    private final BlockPos offset;
    final List<Group> groups = new ArrayList<>();
    final int ticks, boardingTicks, cap;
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
        cap = bounded(plan, "actorCap", 10, 30);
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
        // Terminal 2.1 has an empty tabletop three blocks north of the entry.
        // Older placement packs have no ration marker. Never edit the adjacent barrel.
        if (!points.containsKey("rations")) {
            points.put("rations", point("spawn").north(3));
            expected.put("rations", "spruce_planks");
        }
        approaches.putIfAbsent("rations", point("rations").south());
        plan.getAsJsonObject("gates").entrySet().forEach(e -> gates.put(e.getKey(), volume(e.getValue(), 45)));
        pool = volume(plan.get("pool"), 1960);
        access = volume(plan.get("access"), 9);
        for (var p : plan.getAsJsonArray("grilles")) {
            grilles.add(pos(p));
            grilles.add(pos(p).above());
        }
        for (var curtain : plan.getAsJsonArray("curtains")) curtains.addAll(volume(curtain, 54));
        for (var row : plan.getAsJsonArray("wire")) {
            var s = row.getAsJsonObject();
            wire.add(AABB.encapsulatingFullBlocks(pos(s.get("start")), pos(s.get("end"))).inflate(1.3, 0.5, 0.5));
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
                if (path.isEmpty() || path.size() > 8) throw new IllegalArgumentException("终点站巡逻路径无效");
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
                    if (zone(to) != group.index() || from.distManhattan(to) > 10 || from.getY() != to.getY())
                        throw new IllegalArgumentException("终点站巡逻路径断开 " + group.id());
                    from = to;
                }
                if (!from.equals(group.center())) throw new IllegalArgumentException("终点站巡逻终点无效 " + group.id());
            }
            groups.add(group);
        }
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
        if (!fixtures.keySet().equals(java.util.Set.of("seal", "cage", "mesh", "window", "crate", "table"))
                || fixtures.get("cage").size() != 4 || fixtures.get("mesh").size() != 9)
            throw new IllegalArgumentException("终点站临时机关不完整");
        for (var name : List.of("aid", "body", "cage", "cage_side", "mesh", "kit2", "kit3", "diagram")) point(name);
        for (int i = 1; i <= 10; i++) point("locker" + i);
        for (int i = 1; i <= 6; i++) point("sz" + i);
        for (int i = 1; i <= 10; i++) point("ep" + i);
        if (!point("spawn").equals(raw(site.get("anchor"))) || grilles.size() != 14 || curtains.size() != 108
                || !gates.keySet().equals(java.util.Set.of("armory_lock", "armory_rear", "d3", "heavy", "pump_gate", "evac"))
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

    boolean aboard(Vec3 p) {
        var to = feet("exit");
        return p.distanceToSqr(to) <= 3.2 * 3.2 && p.y >= to.y - .25 && p.y < to.y + 2;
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
        int water = 0;
        for (var p : pool) {
            if (p.getY() > offset.getY() + 59 && level.getBlockState(p).is(Blocks.WATER)) {
                changed.add(p);
                water++;
            }
        }
        check(level, point("drain"), water == 711 && level.getBlockState(lamp()).is(Blocks.RED_CONCRETE)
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
        open(level, "armory_lock");
        fixtures.forEach((kind, cells) -> {
            var block = switch (kind) {
                case "window" -> Blocks.AIR;
                case "seal" -> Blocks.IRON_BLOCK;
                case "table" -> Blocks.SPRUCE_PLANKS;
                case "crate" -> Blocks.STRIPPED_SPRUCE_WOOD;
                case "mesh", "cage" -> Blocks.IRON_BARS;
                default -> throw new IllegalArgumentException(kind);
            };
            for (var p : cells) RaidWorld.write(level, p, block.defaultBlockState());
        });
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
        for (var p : gates.get(key)) {
            if (key.equals("heavy")) RaidWorld.write(level, p, Blocks.AIR.defaultBlockState());
            else RaidWorld.write(level, p, level.getBlockState(p).setValue(DoorBlock.OPEN, true));
        }
        if (key.equals("evac")) {
            for (var p : curtains) {
                RaidWorld.write(level, p, (p.getY() < offset.getY() + 60 ? Blocks.WATER : Blocks.AIR).defaultBlockState());
            }
        }
    }

    void pump(ServerLevel level, int age) {
        if (age == 0) {
            RaidWorld.write(level, lever(), level.getBlockState(lever()).setValue(LeverBlock.POWERED, true));
            RaidWorld.write(level, lamp(), Blocks.LIME_CONCRETE.defaultBlockState());
        } else if (age % 12 == 0 && age <= 48) {
            int y = offset.getY() + 64 - age / 12;
            for (var p : pool) {
                if (p.getY() == y && level.getBlockState(p).is(Blocks.WATER)) RaidWorld.write(level, p, Blocks.AIR.defaultBlockState());
            }
            if (age == 48) for (var p : access) RaidWorld.write(level, p, Blocks.AIR.defaultBlockState());
        }
    }

    void openGrilles(ServerLevel level) {
        for (var p : grilles) RaidWorld.write(level, p, Blocks.AIR.defaultBlockState());
    }
}
