package com.sandrone.cs2ai;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.WeekFields;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** One draw per raid. Coordinates in the optional file use the original ship's block grid. */
final class RaidDeployment {
    static final String ENGINE = "BotZoneEngineCenter", BEND = "BotZoneKorr_t2", BOW = "BotZoneMash_t1";
    static final List<String> FORMATIONS = List.of("forward", "deep", "cross");
    static final List<String> EVENTS = List.of("rescue", "blackout", "convoy");
    static final ResourceLocation FILE = ResourceLocation.fromNamespaceAndPath("cs2", "icebreaker/encounters.json");
    record Config(boolean enabled, boolean deployments, boolean events, Long seed, boolean weekly,
                  String forceFormation, List<String> forceEvents, int noEventPercent, int twoEventPercent,
                  int[] relay, List<int[]> breakers, List<int[]> lamps, List<int[]> convoyPath, Map<String, Map<String, List<int[]>>> zones) {}
    record Line(String name, List<RaidZones.Placement> units, Map<Integer, Vec3> first) {}
    record Signals(List<String> selected, BlockPos relay, List<BlockPos> breakers, List<BlockPos> lamps, List<Vec3> route) {
        static final Signals NONE = new Signals(List.of(), null, List.of(), List.of(), List.of());
    }

    private final Map<String, Line> lines = new LinkedHashMap<>();
    private final long seed;
    private final BlockPos offset;
    private Signals signals = Signals.NONE;
    private final Set<String> reverted = new HashSet<>();

    private RaidDeployment(long seed, BlockPos offset) {
        this.seed = seed;
        this.offset = offset;
    }

    static RaidDeployment original() { return new RaidDeployment(0, BlockPos.ZERO); }

    static RaidDeployment load(ServerLevel level, JsonObject map, List<RaidZones.Zone> zones, UUID match) {
        var resource = level.getServer().getResourceManager().getResource(FILE);
        if (resource.isEmpty() || match == null) return original();
        try (var reader = resource.get().openAsReader()) {
            Config config = new Gson().fromJson(reader, Config.class);
            return roll(config, map, zones, match, LocalDate.now(ZoneId.of("Asia/Shanghai")));
        } catch (IOException | RuntimeException ex) {
            LogUtils.getLogger().warn("[cs2raid] Invalid encounters.json, keeping original ship layout", ex);
            return original();
        }
    }

    static long drawSeed(Config c, UUID match, LocalDate today, String version) {
        if (c.seed != null) return c.seed;
        if (!c.weekly) return match.getMostSignificantBits() ^ match.getLeastSignificantBits();
        var iso = WeekFields.ISO;
        long week = today.get(iso.weekBasedYear()) * 100L + today.get(iso.weekOfWeekBasedYear());
        return week << 32 ^ Integer.toUnsignedLong(version.hashCode());
    }

    static List<String> events(Config c, long seed) {
        if (!c.events) return List.of();
        if (c.forceEvents != null) {
            if (c.forceEvents.size() > 2 || new HashSet<>(c.forceEvents).size() != c.forceEvents.size()
                    || !EVENTS.containsAll(c.forceEvents)) throw new IllegalArgumentException("forceEvents");
            return List.copyOf(c.forceEvents);
        }
        if (c.noEventPercent < 0 || c.noEventPercent > 100 || c.twoEventPercent < 0
                || c.twoEventPercent > 100 - c.noEventPercent) throw new IllegalArgumentException("event weights");
        var random = new Random(seed ^ 0x72a4c6e595L);
        int roll = random.nextInt(100);
        if (roll < c.noEventPercent) return List.of();
        var pool = new ArrayList<>(EVENTS);
        Collections.shuffle(pool, random);
        return List.copyOf(pool.subList(0, roll < c.noEventPercent + c.twoEventPercent ? 2 : 1));
    }

    static RaidDeployment roll(Config c, JsonObject map, List<RaidZones.Zone> zones, UUID match, LocalDate today) {
        var ship = RaidShipDoors.read(map);
        if (c == null || !c.enabled || ship == null) return original();
        long seed = drawSeed(c, match, today, map.get("mapVersion").getAsString());
        var plan = new RaidDeployment(seed, ship.offset());
        var bounds = new LinkedHashMap<String, AABB>();
        for (var zone : zones) {
            bounds.put(zone.id(), zone.bounds());
            if (!c.deployments || c.zones == null || !c.zones.containsKey(zone.id())) continue;
            try {
                var rng = new Random(seed ^ (0x9E3779B97F4A7C15L * zone.id().hashCode()));
                String variant = c.forceFormation == null || c.forceFormation.isBlank()
                        ? FORMATIONS.get(rng.nextInt(FORMATIONS.size())) : c.forceFormation;
                if (!FORMATIONS.contains(variant)) throw new IllegalArgumentException("forceFormation");
                var presets = c.zones.get(zone.id());
                plan.lines.put(zone.id(), plan.line(zone, variant, presets.get("original"),
                        presets.get(variant), ship.wedgeRoamExcluded()));
            } catch (RuntimeException bad) {
                LogUtils.getLogger().warn("[cs2raid] Original deployment for {}: {}", zone.id(), bad.toString());
            }
        }
        try {
            var chosen = events(c, seed);
            if (!chosen.isEmpty()) {
                BlockPos radio = chosen.contains("rescue") ? plan.cell(c.relay, bounds.get(BOW)) : null;
                var switches = chosen.contains("blackout") ? plan.cells(c.breakers, bounds.get(ENGINE), 4) : List.<BlockPos>of();
                var lamps = chosen.contains("blackout") ? plan.cells(c.lamps, bounds.get(ENGINE), RaidLighting.LIMIT) : List.<BlockPos>of();
                var route = chosen.contains("convoy")
                        ? plan.cells(c.convoyPath, bounds.get(BEND), 8).stream().map(Vec3::atBottomCenterOf).toList()
                        : List.<Vec3>of();
                plan.signals = new Signals(chosen, radio, switches, lamps, route);
            }
        } catch (RuntimeException bad) {
            LogUtils.getLogger().warn("[cs2raid] Skipping invalid event configuration: {}", bad.toString());
        }
        return plan;
    }

    private BlockPos at(int x, int y, int z, AABB bounds) {
        var p = offset.offset(x, y, z);
        if (!bounds.contains(Vec3.atBottomCenterOf(p))) throw new IllegalArgumentException("outside sector " + p);
        return p;
    }

    private BlockPos cell(int[] row, AABB bounds) {
        if (row.length != 3) throw new IllegalArgumentException("expect xyz");
        return at(row[0], row[1], row[2], bounds);
    }

    private List<BlockPos> cells(List<int[]> rows, AABB bounds, int limit) {
        if (rows.isEmpty() || rows.size() > limit) throw new IllegalArgumentException("fixture count");
        return rows.stream().map(row -> cell(row, bounds)).distinct().toList();
    }

    private Line line(RaidZones.Zone zone, String name, List<int[]> original, List<int[]> rows, List<AABB> excluded) {
        var units = new ArrayList<RaidZones.Placement>();
        var first = new LinkedHashMap<Integer, Vec3>();
        var seen = new HashSet<BlockPos>();
        if (rows.size() != original.size() || rows.size() < zone.placements().size())
            throw new IllegalArgumentException("incomplete formation");
        for (int i = 0; i < zone.placements().size(); i++) {
            var base = zone.placements().get(i);
            var row = rows.get(i);
            if ((row.length != 4 && row.length != 6) || row[3] < -180 || row[3] > 180)
                throw new IllegalArgumentException("invalid post");
            var old = cell(original.get(i), zone.bounds());
            var feet = at(row[0], row[1], row[2], zone.bounds());
            if (!Vec3.atBottomCenterOf(old).equals(base.pos()) || old.getY() != feet.getY() || !seen.add(feet)
                    || ((base.role() == BotRole.WEDGE || base.role() == BotRole.KNIGHT) && !feet.equals(old)))
                throw new IllegalArgumentException("custom spawn, deck change, duplicate or displaced boss");
            units.add(new RaidZones.Placement(base.role(), Vec3.atBottomCenterOf(feet), row[3], base.faction()));
            if (row.length == 6) {
                var goal = Vec3.atBottomCenterOf(at(row[4], row[1], row[5], zone.bounds()));
                if (base.role() == BotRole.WEDGE && excluded.stream().anyMatch(box -> box.contains(goal)))
                    throw new IllegalArgumentException("Wedge exclusion");
                first.put(i, goal);
            }
        }
        return new Line(name, List.copyOf(units), Map.copyOf(first));
    }

    static boolean clear(ServerLevel level, BlockPos p) {
        return level.getWorldBorder().isWithinBounds(p) && level.getBlockState(p).isAir()
                && level.getBlockState(p.above()).isAir()
                && level.getBlockState(p.below()).isFaceSturdy(level, p.below(), Direction.UP);
    }

    Line resolve(ServerLevel level, RaidZones.Zone zone) {
        var picked = lines.get(zone.id());
        if (picked != null) {
            for (var slot : picked.units) {
                var p = BlockPos.containing(slot.pos());
                level.getChunkAt(p);
                if (clear(level, p)) continue;
                reverted.add(zone.id());
                LogUtils.getLogger().warn("[cs2raid] Blocked post {} in {}, using original formation", p, zone.id());
                break;
            }
            if (!reverted.contains(zone.id())) return picked;
        }
        return new Line("original", zone.placements(), Map.of());
    }

    Signals signals() { return signals; }
    Line selected(String zone) { return lines.get(zone); }

    String describe() {
        var labels = new LinkedHashMap<String, String>();
        lines.forEach((id, line) -> labels.put(id, reverted.contains(id) ? "original" : line.name));
        return "seed=" + seed + " deployments=" + labels + " events=" + signals.selected;
    }
}
