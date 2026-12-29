package com.sandrone.cs2shop;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Marker;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

public final class LobbyMaps {
    static final ResourceLocation MAP = id("map");
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final Map<MinecraftServer, Map<String, MapEntry>> CACHE = new WeakHashMap<>();
    private static final Map<MinecraftServer, Map<java.util.UUID, Map<String, MapEntry>>> PREVIEWS = new WeakHashMap<>();
    private static final List<String> BOMB_ROLES = List.of("spawn_t", "spawn_ct", "site_a", "site_b", "lobby", "lobby_t", "lobby_ct");
    private static final Pattern CAMPAIGN_ROLE = Pattern.compile("exit|(?:stage|horde|relay)(?:[1-9][0-9]?|100)");

    private LobbyMaps() {}

    public record Vertex(double x, double z) {}

    public record PointRange(String shape, double x, double y, double z, double offsetY, List<Vertex> vertices) {
        public PointRange(String shape, double x, double y, double z) {
            this(shape, x, y, z, 0, List.of());
        }
        public PointRange {
            vertices = vertices == null ? List.of() : List.copyOf(vertices);
            if (!java.util.Set.of("sphere", "box", "cylinder", "polygon").contains(shape)
                    || !validExtent(x) || !validExtent(y) || !validExtent(z)
                    || shape.equals("sphere") && (x != y || x != z)
                    || shape.equals("cylinder") && x != z
                    || !Double.isFinite(offsetY) || Math.abs(offsetY) > 64
                    || shape.equals("polygon") && !MapPolygonTool.valid(vertices)
                    || !shape.equals("polygon") && (!vertices.isEmpty() || offsetY != 0)) throw new IllegalArgumentException("无效点位范围");
        }

        private static boolean validExtent(double extent) {
            return Double.isFinite(extent) && extent >= 0.25 && extent <= 64;
        }

        CompoundTag tag() {
            var tag = new CompoundTag();
            tag.putString("shape", shape);
            tag.putDouble("x", x);
            tag.putDouble("y", y);
            tag.putDouble("z", z);
            if (!vertices.isEmpty()) {
                tag.putDouble("offset_y", offsetY);
                var list = new ListTag();
                for (var vertex : vertices) {
                    var row = new CompoundTag();
                    row.putDouble("x", vertex.x());
                    row.putDouble("z", vertex.z());
                    list.add(row);
                }
                tag.put("vertices", list);
            }
            return tag;
        }
    }

    public record Point(String role, String dimension, double x, double y, double z, float yaw, float pitch, PointRange range, List<String> scopes) {
        public Point { scopes = scopes == null ? List.of() : List.copyOf(scopes); }

        public Point(String role, String dimension, double x, double y, double z, float yaw, float pitch, PointRange range) {
            this(role, dimension, x, y, z, yaw, pitch, range, List.of());
        }
        public Point(String role, String dimension, double x, double y, double z, float yaw, float pitch) {
            this(role, dimension, x, y, z, yaw, pitch, null);
        }

        Point withRange(PointRange range) {
            return new Point(role, dimension, x, y, z, yaw, pitch, range, scopes);
        }

        Point withScopes(List<String> scopes) {
            return new Point(role, dimension, x, y, z, yaw, pitch, range, scopes);
        }
        static Point of(String role, net.minecraft.world.entity.Entity entity) {
            return new Point(role, entity.level().dimension().location().toString(),
                    entity.getX(), entity.getY(), entity.getZ(), entity.getYRot(), entity.getXRot());
        }

        ServerLevel level(MinecraftServer server) {
            var id = ResourceLocation.tryParse(dimension);
            return id == null ? null : server.getLevel(ResourceKey.create(Registries.DIMENSION, id));
        }

        CompoundTag tag() {
            var tag = new CompoundTag();
            tag.putString("dimension", dimension);
            tag.putString("role", role);
            tag.putDouble("x", x);
            tag.putDouble("y", y);
            tag.putDouble("z", z);
            tag.putFloat("yaw", yaw);
            tag.putFloat("pitch", pitch);
            if (range != null) tag.put("range", range.tag());
            return tag;
        }
    }

    public record Region(String id, String name, String dimension, boolean boundary,
                         int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {}

    public record MapEntry(String name, String mode, String submode, List<Point> points, List<Region> regions) {
        public MapEntry(String name, String mode, String submode, List<Point> points) {
            this(name, mode, submode, points, List.of());
        }
        public MapEntry {
            points = List.copyOf(points);
            regions = regions == null ? List.of() : List.copyOf(regions);
        }
    }

    static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath("cs2", path);
    }

    private static Path path(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve("serverconfig/cs2/maps.json");
    }

    static Map<String, MapEntry> all(MinecraftServer server) {
        return CACHE.computeIfAbsent(server, key -> {
            try {
                return read(key).maps();
            } catch (IOException | RuntimeException error) {
                Cs2Shop.LOGGER.error("Could not load maps.json, using packaged maps", error);
                return Map.copyOf(packaged(key));
            }
        });
    }

    private static LinkedHashMap<String, MapEntry> packaged(MinecraftServer server) {
        var maps = new LinkedHashMap<String, MapEntry>();
        for (var resource : server.getResourceManager().listResources("cs2_maps",
                id -> id.getNamespace().equals("cs2") && id.getPath().matches("cs2_maps/[a-z0-9_-]{1,32}\\.json")).entrySet()) {
            String key = resource.getKey().getPath().substring("cs2_maps/".length()).replaceFirst("\\.json$", "");
            try (var reader = resource.getValue().openAsReader()) {
                var map = JSON.fromJson(reader, MapEntry.class);
                validate(key, map);
                maps.put(key, map);
            } catch (IOException | RuntimeException error) {
                Cs2Shop.LOGGER.warn("Skipping invalid packaged CS2 map {}", key, error);
            }
        }
        return maps;
    }

    private static LobbyMapFile read(MinecraftServer server) throws IOException {
        var maps = packaged(server);
        if (Files.notExists(path(server))) return new LobbyMapFile(maps, Map.of(), Map.copyOf(maps));
        try (var reader = Files.newBufferedReader(path(server))) {
            return LobbyMapFile.read(reader, maps, LobbyMaps::validate,
                    (key, error) -> Cs2Shop.LOGGER.warn("Skipping invalid local CS2 map {}", key, error));
        }
    }

    static void invalidate(MinecraftServer server) {
        CACHE.remove(server);
    }

    static String mapJson(MapEntry map) {
        return JSON.toJson(map);
    }

    static void validate(String key, MapEntry map) {
        LobbyMenu.Mode mode = LobbyMenu.Mode.byId(map.mode);
        if (!key.matches("[a-z0-9_-]{1,32}") || map.name == null || map.name.isBlank() || map.name.length() > 48
                || mode == null || !mode.editableSubmodes.contains(map.submode)) throw new IllegalArgumentException("无效地图 " + key);
        var regionIds = new java.util.HashSet<String>();
        var regionNames = new java.util.HashSet<String>();
        if (map.regions.size() > 128) throw new IllegalArgumentException("区域数量超过上限 " + key);
        for (Region region : map.regions) {
            if (region.id == null || !regionIds.add(region.id) || region.name == null || region.name.isBlank()
                    || region.name.length() > 48 || !regionNames.add(region.name) || region.dimension == null
                    || ResourceLocation.tryParse(region.dimension) == null || region.minX > region.maxX
                    || region.minY > region.maxY || region.minZ > region.maxZ) {
                throw new IllegalArgumentException("无效或重复的地图区域 " + key);
            }
        }
        for (Point point : map.points) {
            boolean validRole = point.scopes.isEmpty() ? defaultRoleAllowed(mode, map.submode, point.role)
                    || legacyDeathmatchSpawnScope(point, mode.id + "/" + "legacy")
                    : point.scopes.stream().allMatch(scope -> scopeAllowed(point, scope)
                            || legacyDeathmatchSpawnScope(point, scope));
            if (!validRole || ResourceLocation.tryParse(point.dimension) == null
                    || !Double.isFinite(point.x) || !Double.isFinite(point.y) || !Double.isFinite(point.z)
                    || Math.abs(point.x) > 29_999_984 || Math.abs(point.z) > 29_999_984
                    || !Float.isFinite(point.yaw) || !Float.isFinite(point.pitch)) {
                throw new IllegalArgumentException("无效地图点 " + key);
            }
        }
    }

    private static void save(MinecraftServer server, LobbyMapFile file, Map<String, MapEntry> maps) throws IOException {
        maps.forEach(LobbyMaps::validate);
        String json = file.edited(maps);
        Path target = path(server);
        Files.createDirectories(target.getParent());
        Path temp = Files.createTempFile(target.getParent(), "maps-", ".tmp");
        try {
            Files.writeString(temp, json);
            try {
                Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (java.nio.file.AtomicMoveNotSupportedException ignored) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
        CACHE.put(server, Map.copyOf(maps));
    }

    /** Server-thread API used by the command and data-pack entry points. */
    public static boolean register(MinecraftServer server, String key, MapEntry map) throws IOException {
        if (!server.isSameThread() || !LobbyMenu.idle(server)) return false;
        var file = read(server);
        var maps = new LinkedHashMap<>(file.maps());
        if (maps.putIfAbsent(key, map) != null) return false;
        save(server, file, maps);
        return true;
    }

    public static boolean update(MinecraftServer server, String key, UnaryOperator<MapEntry> change) throws IOException {
        if (!server.isSameThread() || !LobbyMenu.idle(server)) return false;
        var file = read(server);
        var maps = new LinkedHashMap<>(file.maps());
        MapEntry old = maps.get(key);
        if (old == null) return false;
        MapEntry next = change.apply(old);
        if (next == null) maps.remove(key);
        else maps.put(key, next);
        save(server, file, maps);
        return true;
    }

    static boolean campaignRole(String role) {
        return role != null && CAMPAIGN_ROLE.matcher(role).matches();
    }

    private static boolean defaultRoleAllowed(LobbyMenu.Mode mode, String submode, String role) {
        return roles(mode).contains(role) || mode == LobbyMenu.Mode.PVE
                && ("standard".equals(submode) || "campaign".equals(submode)) && campaignRole(role);
    }

    static boolean scopeAllowed(Point point, String scope) {
        if (campaignRole(point.role)) return "pve/campaign".equals(scope);
        String[] parts = scope.split("/", -1);
        if (parts.length != 2) return false;
        var mode = LobbyMenu.Mode.byId(parts[0]);
        return mode != null && mode.editableSubmodes.contains(parts[1]) && roles(mode).contains(point.role);
    }

    private static boolean legacyDeathmatchSpawnScope(Point point, String scope) {
        return point.role().equals("spawn") && scope.startsWith("team_dm/")
                || (point.role().equals("spawn_t") || point.role().equals("spawn_ct")) && scope.startsWith("solo_dm/");
    }

    static List<String> scopes(MapEntry map, Point point) {
        if (!point.scopes().isEmpty()) return point.scopes();
        if (campaignRole(point.role)) return List.of("pve/campaign");
        if (map.mode().equals("bomb") && map.submode().equals("standard")) return List.of("bomb/standard", "bomb/training");
        if (map.mode().equals("pve") && map.submode().equals("standard")) {
            return List.of("pve/standard", "pve/campaign", "pve/endless", "pve/weekly");
        }
        return List.of(map.mode() + "/" + map.submode());
    }

    static MapEntry forMode(MapEntry map, LobbyMenu.Mode mode, String submode) {
        if (map == null) return null;
        String scope = mode.id + "/" + submode;
        var points = map.points().stream().filter(point -> scopes(map, point).contains(scope))
                .filter(point -> scopeAllowed(point, scope)).toList();
        return new MapEntry(map.name(), mode.id, submode, points, map.regions());
    }

    static boolean supports(MapEntry map, LobbyMenu.Mode mode, String submode) {
        String scope = mode.id + "/" + submode;
        return map.points().stream().anyMatch(point -> scopes(map, point).contains(scope))
                || map.mode().equals(mode.id) && map.submode().equals(submode);
    }

    static List<String> supportedScopes(MapEntry map) {
        var supported = new LinkedHashSet<String>();
        supported.add(map.mode() + "/" + map.submode());
        for (var point : map.points()) supported.addAll(scopes(map, point));
        return List.copyOf(supported);
    }

    public static Region coverBoundary(MinecraftServer server, String key) {
        var map = all(server).get(key);
        return map == null ? null : boundary(map);
    }

    static Region boundary(MapEntry map) {
        return map.regions().stream().filter(Region::boundary).findFirst().orElse(null);
    }

    private static boolean sameBoundary(Region a, Region b) {
        return a != null && b != null && a.dimension().equals(b.dimension())
                && a.minX()==b.minX() && a.minY()==b.minY() && a.minZ()==b.minZ()
                && a.maxX()==b.maxX() && a.maxY()==b.maxY() && a.maxZ()==b.maxZ();
    }

    static String saveBoundary(ServerPlayer player, String key, Region region) throws IOException {
        if (!LobbyMapEditor.canEdit(player)) return null;
        var server = player.server;
        var file = read(server);
        var maps = new LinkedHashMap<>(file.maps());
        var old = maps.get(key);
        if (old == null) return null;
        var collisions = maps.entrySet().stream()
                .filter(entry -> !entry.getKey().equals(key) && sameBoundary(boundary(entry.getValue()), region))
                .sorted(Map.Entry.comparingByKey()).toList();
        String active = server.getCommandStorage().get(MAP).getString("active");
        String selected = LobbyMenu.configuration(server).getString("map");
        // Keep a key that is in use, so saved match and editor references do not move unnecessarily.
        String target = collisions.stream().map(Map.Entry::getKey).filter(other -> other.equals(active)).findFirst()
                .orElseGet(() -> collisions.stream().map(Map.Entry::getKey).filter(other -> other.equals(selected)).findFirst().orElse(key));
        var canonical = maps.get(target);
        var points = new ArrayList<Point>();
        var regions = new ArrayList<Region>();
        regions.add(region);
        var sources = new ArrayList<MapEntry>();
        sources.add(canonical);
        if (!target.equals(key)) sources.add(old);
        collisions.stream().filter(entry -> !entry.getKey().equals(target)).map(Map.Entry::getValue).forEach(sources::add);
        if (sources.size() == 1) points.addAll(old.points());
        else for (var source : sources) {
            for (var point : source.points()) {
                var bare = point.withScopes(List.of());
                int duplicate = -1;
                for (int i = 0; i < points.size(); i++) {
                    if (points.get(i).withScopes(List.of()).equals(bare)) { duplicate = i; break; }
                }
                if (duplicate < 0) points.add(point.withScopes(scopes(source, point)));
                else {
                    var scope = new java.util.LinkedHashSet<>(points.get(duplicate).scopes());
                    scope.addAll(scopes(source, point));
                    points.set(duplicate, bare.withScopes(List.copyOf(scope)));
                }
            }
        }
        for (var source : sources) for (var other : source.regions()) {
            if (other.boundary() || regions.contains(other)) continue;
            if (regions.stream().anyMatch(saved -> saved.id().equals(other.id()))) {
                throw new IllegalArgumentException("合并地图时发现重名的区域 ID，请先解决区域冲突");
            }
            String name = other.name();
            int suffix = 2;
            while (hasRegionName(regions, name)) {
                name = other.name().substring(0, Math.min(41, other.name().length())) + " " + suffix++;
            }
            regions.add(new Region(other.id(), name, other.dimension(), false, other.minX(), other.minY(),
                    other.minZ(), other.maxX(), other.maxY(), other.maxZ()));
        }
        var oldKeys = new java.util.HashSet<>(collisions.stream().map(Map.Entry::getKey).toList());
        oldKeys.add(key);
        oldKeys.remove(target);
        var authoringId = ResourceLocation.fromNamespaceAndPath("cs2ai", "map_authoring");
        var authoring = server.getCommandStorage().get(authoringId).copy();
        var replacedBoundaries = new java.util.HashMap<String, String>();
        for (var entry : maps.entrySet()) {
            var previous = boundary(entry.getValue());
            if ((entry.getKey().equals(target) || oldKeys.contains(entry.getKey()))
                    && previous != null && !previous.id().equals(region.id())) {
                replacedBoundaries.put(entry.getKey(), previous.id());
            }
        }
        for (String section : List.of("groups", "interactions")) {
            var rows = authoring.getCompound(section);
            for (String id : rows.getAllKeys()) {
                var row = rows.getCompound(id);
                String previous = replacedBoundaries.get(row.getString("map"));
                for (String field : List.of("region", "spawn_area", "patrol_area", "chase_area")) {
                    if (previous != null && previous.equals(row.getString(field))) row.putString(field, region.id());
                }
            }
        }
        if (!oldKeys.isEmpty()) rekeyAuthoring(authoring, oldKeys, target);
        collisions.forEach(entry -> maps.remove(entry.getKey()));
        maps.remove(key);
        maps.put(target, new MapEntry(canonical.name(), canonical.mode(), canonical.submode(), points, regions));
        save(server, file, maps);
        if ((!oldKeys.isEmpty() || !replacedBoundaries.isEmpty()) && !authoring.isEmpty()) server.getCommandStorage().set(authoringId, authoring);
        if (!selected.isEmpty() && !maps.containsKey(selected)) {
            var config = LobbyMenu.configuration(server).copy();
            config.putString("map", target);
            LobbyMenu.save(server, config);
        }
        if (!active.isEmpty() && !maps.containsKey(active)) {
            var storage = server.getCommandStorage().get(MAP).copy();
            storage.putString("active", target);
            server.getCommandStorage().set(MAP, storage);
        }
        return target;
    }

    private static boolean hasRegionName(List<Region> regions, String name) {
        return regions.stream().anyMatch(region -> region.name().equals(name));
    }

    private static void rekeyAuthoring(CompoundTag layout, java.util.Set<String> oldKeys, String target) {
        var phaseSets = layout.getCompound("expedition_phases");
        var all = layout.getCompound("expedition_plans");
        var selections = layout.getCompound("active_expedition_plan");
        var targetPlans = plansForMerge(layout, target);
        String active = selections.getString(target);
        if (!targetPlans.contains(active)) active = targetPlans.getAllKeys().stream().sorted().findFirst().orElse("");
        for (String old : oldKeys.stream().sorted().toList()) {
            var source = plansForMerge(layout, old);
            String sourceActive = selections.getString(old);
            if (!source.contains(sourceActive)) sourceActive = source.getAllKeys().stream().sorted().findFirst().orElse("");
            for (String id : source.getAllKeys().stream().sorted().toList()) {
                var plan = source.getCompound(id).copy();
                String name = plan.getString("name");
                if (hasPlanName(targetPlans, name)) {
                    String prefix = name.substring(0, name.offsetByCodePoints(0, Math.min(40, name.codePointCount(0, name.length()))));
                    int suffix = 2;
                    do { name = prefix + " " + suffix++; } while (hasPlanName(targetPlans, name));
                    plan.putString("name", name);
                }
                String destination = targetPlans.contains(id) ? java.util.UUID.randomUUID().toString() : id;
                targetPlans.put(destination, plan);
                if (active.isEmpty() && sourceActive.equals(id)) active = destination;
            }
            all.remove(old);
            selections.remove(old);
            phaseSets.remove(old);
        }
        if (!targetPlans.isEmpty()) {
            all.put(target, targetPlans);
            selections.putString(target, active);
            phaseSets.remove(target);
            layout.put("expedition_plans", all);
            layout.put("active_expedition_plan", selections);
        }
        for (String key : List.of("placements", "groups", "interactions")) {
            var rows = layout.getCompound(key);
            for (String id : rows.getAllKeys()) {
                var row = rows.getCompound(id);
                if (oldKeys.contains(row.getString("map"))) row.putString("map", target);
            }
        }
    }

    private static boolean hasPlanName(CompoundTag plans, String name) {
        return plans.getAllKeys().stream().map(plans::getCompound).anyMatch(plan -> name.equals(plan.getString("name")));
    }

    private static CompoundTag plansForMerge(CompoundTag layout, String map) {
        var plans = layout.getCompound("expedition_plans").getCompound(map);
        if (!plans.isEmpty()) return plans.copy();
        var phases = layout.getCompound("expedition_phases").getCompound(map);
        var bindings = layout.getCompound("interactions");
        var rules = new CompoundTag();
        for (String id : bindings.getAllKeys()) {
            var row = bindings.getCompound(id);
            if (!map.equals(row.getString("map"))) continue;
            var rule = new CompoundTag();
            for (String key : List.of("action", "group", "phase", "next", "cleared", "requires", "sets", "event", "hold", "players")) {
                if (row.contains(key)) rule.put(key, row.get(key).copy());
            }
            rules.put(id, rule);
        }
        if (phases.isEmpty() && rules.isEmpty()) return plans;
        var defaults = new CompoundTag();
        defaults.putString("name", "默认方案");
        defaults.put("phases", phases.copy());
        defaults.put("rules", rules);
        var result = new CompoundTag();
        result.put("default", defaults);
        return result;
    }

    static int toggleScope(ServerPlayer player, String key, int index, Point expected, String scope) {
        if (!LobbyMapEditor.canEdit(player) || !scopeAllowed(expected, scope)) return 0;
        return change(player.createCommandSourceStack(), source -> update(player.server, key, old -> {
            if (index < 0 || index >= old.points().size() || !expected.equals(old.points().get(index))) {
                throw new IllegalArgumentException("点位已变更，请刷新列表");
            }
            var scopes = new ArrayList<>(scopes(old, expected));
            if (!scopes.remove(scope)) scopes.add(scope);
            if (scopes.isEmpty()) throw new IllegalArgumentException("至少保留一种点位用途");
            var points = new ArrayList<>(old.points());
            points.set(index, expected.withScopes(scopes));
            return new MapEntry(old.name(), old.mode(), old.submode(), points, old.regions());
        }) ? reply(source, "点位用途已更新", 1) : 0);
    }

    static List<String> roles(LobbyMenu.Mode mode) {
        return switch (mode) {
            case BOMB -> BOMB_ROLES;
            case TEAM_DM -> List.of("spawn_t", "spawn_ct", "lobby", "bot_patrol", "bot_route", "bot_route_alt", "bot_cover");
            case SOLO_DM -> List.of("spawn", "lobby", "bot_patrol", "bot_route", "bot_route_alt", "bot_cover");
            case PVE -> List.of("player", "enemy", "lobby");
        };
    }

    static String issue(MinecraftServer server, MapEntry map) {
        if (map == null) return "请先选择地图";
        if (map.points.stream().anyMatch(point -> point.level(server) == null || point.y < point.level(server).getMinBuildHeight()
                || point.y >= point.level(server).getMaxBuildHeight())) return "地图含有不可用的维度或高度";
        var roles = map.points.stream().map(Point::role).toList();
        return switch (LobbyMenu.Mode.byId(map.mode)) {
            case BOMB -> !roles.containsAll(BOMB_ROLES.subList(0, 5)) ? "缺少出生点、包点或大厅"
                    : map.points.stream().map(Point::dimension).distinct().count() > 1 ? "爆破点位必须在同一维度" : "";
            case TEAM_DM -> roles.containsAll(List.of("spawn_t", "spawn_ct")) ? "" : "缺少 T 或 CT 的团队死斗出生点";
            case SOLO_DM -> roles.contains("spawn") ? "" : "缺少个人死斗出生点";
            case PVE -> !roles.contains("player") ? "缺少玩家出生点"
                    : map.submode.equals("expedition") || roles.contains("enemy") ? "" : "缺少敌人出生点";
        };
    }

    static void activate(MinecraftServer server, String key, MapEntry entry) {
        var storage = server.getCommandStorage();
        var map = storage.get(MAP).copy();
        map.putString("active", key);
        map.putString("submode", entry.submode());
        // Keep the named dimension available to consumers of the current map storage.
        var runtimePoints = new CompoundTag();
        for (Point point : entry.points) {
            if (!runtimePoints.contains(point.role)) runtimePoints.put(point.role, point.tag());
        }
        map.put("lobby_points", runtimePoints);
        map.putString("lobby_points_map", key);
        map.putString("lobby_map_name", entry.name());
        storage.set(MAP, map);

        switch (LobbyMenu.Mode.byId(entry.mode)) {
            case BOMB -> activateBomb(server, key, entry);
            case TEAM_DM, SOLO_DM -> {
                storePoints(server, id("deathmatch_spawns"), key, entry.points, point -> point.role.startsWith("spawn"));
                storePoints(server, id("bot_map_points"), key, entry.points, point -> point.role.startsWith("bot_"));
            }
            case PVE -> {
                var challenge = id("challenge_points");
                var root = storage.get(challenge).copy();
                exportChallengePoints(root, key, entry);
                storage.set(challenge, root);
            }
        }
    }

    static void exportChallengePoints(CompoundTag root, String key, MapEntry entry) {
        // Preserve command-authored points. Older lobby exports had a role but no ownership flag.
        boolean campaign = "campaign".equals(entry.submode());
        String prefix = key + "/";
        for (String name : List.copyOf(root.getAllKeys())) {
            if (!name.startsWith(prefix)) continue;
            String role = name.substring(prefix.length());
            boolean base = role.equals("player") || role.equals("enemy");
            if (!base && !(campaign && campaignRole(role))) continue;
            var list = root.getList(name, Tag.TAG_COMPOUND);
            list.removeIf(tag -> tag instanceof CompoundTag saved && (saved.getBoolean("cs2_lobby_managed")
                    || base && role.equals(saved.getString("role"))));
            if (list.isEmpty()) root.remove(name);
        }
        for (var point : entry.points) {
            if (!point.role.equals("player") && !point.role.equals("enemy")
                    && !(campaign && campaignRole(point.role))) continue;
            String name = prefix + point.role;
            var list = root.getList(name, Tag.TAG_COMPOUND);
            if (list.stream().anyMatch(t -> t instanceof CompoundTag old
                    && point.dimension.equals(old.getString("dimension"))
                    && point.x == old.getDouble("x") && point.y == old.getDouble("y") && point.z == old.getDouble("z")
                    && point.yaw == old.getFloat("yaw") && point.pitch == old.getFloat("pitch"))) continue;
            var tag = point.tag();
            tag.putBoolean("cs2_lobby_managed", true);
            list.add(tag);
            root.put(name, list);
        }
    }

    private static void storePoints(MinecraftServer server, ResourceLocation storageId, String key,
                                    List<Point> points, java.util.function.Predicate<Point> predicate) {
        var storage = server.getCommandStorage();
        var root = storage.get(storageId).copy();
        var positions = new ListTag();
        points.stream().filter(predicate).forEach(point -> positions.add(point.tag()));
        root.put(key, positions);
        storage.set(storageId, root);
    }

    private static void activateBomb(MinecraftServer server, String key, MapEntry entry) {
        for (ServerLevel level : server.getAllLevels()) {
            for (Marker marker : level.getEntities(EntityType.MARKER, m -> m.getTags().contains("cs2_lobby_managed")
                    || BOMB_ROLES.stream().anyMatch(role -> m.getTags().contains("cs2_" + role)))) {
                if (marker.getTags().contains("cs2_lobby_managed")) marker.discard();
                else BOMB_ROLES.forEach(role -> marker.removeTag("cs2_" + role));
            }
        }
        for (Point point : entry.points) {
            var level = point.level(server);
            level.getChunk(net.minecraft.core.BlockPos.containing(point.x, point.y, point.z));
            var marker = new Marker(EntityType.MARKER, level);
            marker.moveTo(point.x, point.y, point.z, point.yaw, point.pitch);
            marker.addTag("cs2_lobby_managed");
            String role = point.role;
            boolean primary = entry.points.stream().filter(p -> p.role.equals(role)).findFirst().orElseThrow() == point;
            if (primary || role.startsWith("spawn_")) marker.addTag("cs2_" + role);
            marker.addTag("cs2_map_" + key + "_" + role);
            level.addFreshEntity(marker);
            if (server.getCommands().getDispatcher().findNode(List.of("cs2chunks", "retain")) != null) {
                LobbyMenu.run(server.createCommandSourceStack().withLevel(level).withSuppressedOutput(),
                        "cs2chunks retain " + marker.blockPosition().getX() + " " + marker.blockPosition().getZ());
            }
        }
    }

    private static Map<String, MapEntry> legacy(MinecraftServer server) {
        var storage = server.getCommandStorage().get(MAP);
        var known = storage.getCompound("points");
        // Load only the remembered marker chunks. Legacy storage contains X/Z, while the marker has Y and rotation.
        for (String name : known.getAllKeys()) {
            var roles = known.getCompound(name);
            for (String role : roles.getAllKeys()) {
                var tag = roles.getCompound(role);
                String dimension = tag.getString("dimension");
                var id = ResourceLocation.tryParse(dimension.isEmpty() ? "minecraft:overworld" : dimension);
                ServerLevel level = id == null ? null : server.getLevel(ResourceKey.create(Registries.DIMENSION, id));
                if (level != null) level.getChunk(tag.getInt("x") >> 4, tag.getInt("z") >> 4);
            }
        }
        var maps = new HashMap<String, List<Point>>();
        var active = storage.getString("active");
        for (var level : server.getAllLevels()) {
            for (var marker : level.getEntities(EntityType.MARKER, m -> !m.getTags().contains("cs2_lobby_managed"))) {
                for (String tag : marker.getTags()) {
                    for (String role : BOMB_ROLES) {
                        if (tag.startsWith("cs2_map_") && tag.endsWith("_" + role)) {
                            String key = tag.substring(8, tag.length() - role.length() - 1);
                            if (key.matches("[a-z0-9_-]{1,32}")) {
                                maps.computeIfAbsent(key, unused -> new ArrayList<>()).add(Point.of(role, marker));
                            }
                        } else if (active.isEmpty() && tag.equals("cs2_" + role)) {
                            maps.computeIfAbsent("legacy", unused -> new ArrayList<>()).add(Point.of(role, marker));
                        }
                    }
                }
            }
        }
        var result = new LinkedHashMap<String, MapEntry>();
        maps.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry ->
                result.put(entry.getKey(), new MapEntry(entry.getKey(), "bomb", "standard", entry.getValue())));
        return result;
    }

    private static int importLegacy(CommandSourceStack source, boolean confirm) throws IOException {
        var server = source.getServer();
        var file = read(server);
        var existing = new LinkedHashMap<>(file.maps());
        java.util.UUID owner = source.getEntity() == null ? new java.util.UUID(0, 0) : source.getEntity().getUUID();
        var previews = PREVIEWS.computeIfAbsent(server, unused -> new HashMap<>());
        if (!confirm) {
            var preview = legacy(server);
            preview.keySet().removeAll(existing.keySet());
            previews.put(owner, preview);
            for (var entry : preview.entrySet()) {
                String issue = issue(server, entry.getValue());
                source.sendSuccess(() -> Component.literal(entry.getKey() + " · " + entry.getValue().points.size()
                        + " 点" + (issue.isEmpty() ? "" : " · " + issue)), false);
            }
            return reply(source, preview.isEmpty() ? "没有可导入的旧地图" : "确认清单后执行 /cs2map import legacy confirm", preview.size());
        }
        var preview = previews.remove(owner);
        if (preview == null) return reply(source, "请先预览 /cs2map import legacy", 0);
        int previous = existing.size();
        preview.forEach(existing::putIfAbsent);
        save(server, file, existing);
        return reply(source, "已导入 " + (existing.size() - previous) + " 张旧地图", existing.size() - previous);
    }

    static void commands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("cs2map").requires(source -> source.hasPermission(2))
                .then(Commands.literal("whitelist").then(Commands.literal("reload").executes(ctx -> {
                    boolean ok = MapWhitelist.reload(ctx.getSource().getServer());
                    ctx.getSource().sendSuccess(() -> net.minecraft.network.chat.Component.literal(
                            ok ? "地图白名单已重载 · " + MapWhitelist.file() : "地图白名单读取失败"), false);
                    return ok ? 1 : 0;
                })))
                .then(Commands.literal("list").executes(ctx -> {
                    var src = ctx.getSource();
                    all(src.getServer()).entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry ->
                            reply(src, entry.getKey() + " · " + entry.getValue().name + " · "
                                    + (issue(src.getServer(), entry.getValue()).isEmpty() ? "可用" : issue(src.getServer(), entry.getValue())), 1));
                    return all(src.getServer()).size();
                }))
                .then(Commands.literal("reload").executes(ctx -> change(ctx.getSource(), source -> {
                    var maps = read(source.getServer()).maps();
                    CACHE.put(source.getServer(), maps);
                    return reply(source, "已加载 " + maps.size() + " 张地图", 1);
                })))
                .then(addCommand("add", true))
                .then(addCommand("add_empty", false))
                .then(Commands.literal("remove").then(Commands.argument("key", StringArgumentType.word()).executes(ctx ->
                        reply(ctx.getSource(), "删除地图请在 ID 后加 confirm 确认。", 0))
                        .then(Commands.literal("confirm").executes(ctx -> removeMap(ctx.getSource().getPlayerOrException(),
                                StringArgumentType.getString(ctx, "key"), null)))))
                .then(Commands.literal("import").then(Commands.literal("legacy")
                        .executes(ctx -> change(ctx.getSource(), source -> importLegacy(source, false)))
                        .then(Commands.literal("confirm").executes(ctx -> change(ctx.getSource(), source -> importLegacy(source, true))))))
                .then(Commands.literal("spawn")
                        .then(Commands.literal("add").then(Commands.argument("key", StringArgumentType.word())
                                .then(Commands.argument("role", StringArgumentType.word()).executes(ctx -> {
                                    var player = ctx.getSource().getPlayerOrException();
                                    return change(ctx.getSource(), source -> editPoint(source, StringArgumentType.getString(ctx, "key"),
                                            Point.of(spawnRole(StringArgumentType.getString(ctx, "role")), player), -1));
                                }))))
                        .then(Commands.literal("remove").then(Commands.argument("key", StringArgumentType.word())
                                .then(Commands.argument("index", IntegerArgumentType.integer(1)).executes(ctx ->
                                        change(ctx.getSource(), source -> editPoint(source, StringArgumentType.getString(ctx, "key"),
                                                null, IntegerArgumentType.getInteger(ctx, "index") - 1))))))
                        .then(Commands.literal("list").then(Commands.argument("key", StringArgumentType.word()).executes(ctx -> {
                            var source = ctx.getSource();
                            var map = all(source.getServer()).get(StringArgumentType.getString(ctx, "key"));
                            if (map == null) return reply(source, "找不到地图", 0);
                            for (int i = 0; i < map.points.size(); ++i) {
                                var p = map.points.get(i);
                                reply(source, (i + 1) + ". " + p.role + " " + p.dimension + " " + p.x + " " + p.y + " " + p.z, 1);
                            }
                            return map.points.size();
                        })))));
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> addCommand(
            String name, boolean inherit) {
        return Commands.literal(name).then(Commands.argument("key", StringArgumentType.word())
                .then(Commands.argument("mode", StringArgumentType.word())
                        .executes(ctx -> change(ctx.getSource(), source -> add(source,
                                StringArgumentType.getString(ctx, "key"), StringArgumentType.getString(ctx, "mode"),
                                "standard", inherit)))
                        .then(Commands.argument("submode", StringArgumentType.word())
                                .executes(ctx -> change(ctx.getSource(), source -> add(source,
                                        StringArgumentType.getString(ctx, "key"), StringArgumentType.getString(ctx, "mode"),
                                        StringArgumentType.getString(ctx, "submode"), inherit))))));
    }

    private static int add(CommandSourceStack source, String key, String mode, String submode, boolean inherit) throws IOException {
        var server = source.getServer();
        var type = LobbyMenu.Mode.byId(mode);
        if (type == null) return reply(source, "模式可选 bomb、team_dm、solo_dm、pve", 0);
        String active = server.getCommandStorage().get(MAP).getString("active");
        var current = all(server).get(active);
        List<Point> points = List.of();
        if (inherit && current != null) {
            points = current.points.stream().filter(point -> defaultRoleAllowed(type, submode, point.role)).toList();
        } else if (inherit && type == LobbyMenu.Mode.BOMB) {
            points = legacy(server).getOrDefault(active.isEmpty() ? "legacy" : active,
                    new MapEntry(key, mode, submode, List.of())).points;
        }
        return register(server, key, new MapEntry(key, mode, submode, points))
                ? reply(source, "已登记地图 " + key + "，点位 " + points.size(), 1) : reply(source, "地图已存在", 0);
    }

    private static String spawnRole(String role) {
        return switch (role.toLowerCase(java.util.Locale.ROOT)) {
            case "t" -> "spawn_t";
            case "ct" -> "spawn_ct";
            default -> role;
        };
    }

    private static int editPoint(CommandSourceStack source, String key, Point point, int remove) throws IOException {
        return update(source.getServer(), key, old -> {
            var points = new ArrayList<>(old.points);
            if (point != null) points.add(point);
            else if (remove < points.size()) points.remove(remove);
            else throw new IllegalArgumentException("没有这个点位序号");
            return new MapEntry(old.name, old.mode, old.submode, points, old.regions);
        }) ? reply(source, "地图点位已更新", 1) : reply(source, "找不到地图", 0);
    }

    static int rename(ServerPlayer player, String key, String raw) {
        if (!LobbyMapEditor.canEdit(player)) return LobbyMapEditor.denied(player);
        var source = player.createCommandSourceStack();
        String name = raw.strip();
        if (name.isBlank() || name.length() > 48) return reply(source, "地图名称须为 1 至 48 字符", 0);
        return change(source, command -> update(command.getServer(), key,
                old -> new MapEntry(name, old.mode, old.submode, old.points, old.regions))
                ? reply(command, "地图已更名为 " + name, 1) : reply(command, "找不到地图", 0));
    }

    static int addPoint(ServerPlayer player, String key, String role) {
        if (!LobbyMapEditor.canEdit(player)) return LobbyMapEditor.denied(player);
        return change(player.createCommandSourceStack(), source -> editPoint(source, key, Point.of(role, player), -1));
    }

    static int replacePoint(ServerPlayer player, String key, int index, Point expected) {
        if (!LobbyMapEditor.canEdit(player)) return LobbyMapEditor.denied(player);
        return change(player.createCommandSourceStack(), source -> update(source.getServer(), key, old -> {
            if (index < 0 || index >= old.points.size() || !old.points.get(index).equals(expected)) {
                throw new IllegalArgumentException("点位已变更，请刷新列表");
            }
            var points = new ArrayList<>(old.points);
            points.set(index, Point.of(expected.role, player).withRange(expected.range).withScopes(expected.scopes));
            return new MapEntry(old.name, old.mode, old.submode, points, old.regions);
        }) ? reply(source, "地图点位已更新", 1) : reply(source, "找不到地图", 0));
    }

    static int changeMode(ServerPlayer player, String key, LobbyMenu.Mode mode, String submode) {
        if (!LobbyMapEditor.canEdit(player)) return LobbyMapEditor.denied(player);
        var source = player.createCommandSourceStack();
        if (mode == null || !mode.editableSubmodes.contains(submode)) return reply(source, "模式或子模式无效", 0);
        var server = player.server;
        int result = change(source, command -> update(server, key, old -> {
            if (old.mode().equals(mode.id) && old.submode().equals(submode)) return old;
            // Store the previous defaults for legacy points before changing the map default.
            var points = old.points().stream()
                    .map(point -> point.scopes().isEmpty() ? point.withScopes(scopes(old, point)) : point)
                    .toList();
            return new MapEntry(old.name, mode.id, submode, points, old.regions);
        }) ? reply(command, "地图模式已更新", 1) : reply(command, "找不到地图", 0));
        if (result != 0 && !LobbyMenu.mapMatches(all(server).get(key), LobbyMenu.mode(server), LobbyMenu.submode(server))) {
            clearSelection(server, source, key);
        }
        return result;
    }

    static boolean canDelete(ServerPlayer player) {
        return LobbyMapEditor.canEdit(player) && MapWhitelist.canDelete(player);
    }

    static int removeMap(ServerPlayer player, String key, MapEntry expected) {
        if (packaged(player.server).containsKey(key)) {
            return reply(player.createCommandSourceStack(), "该地图来自地图包，请停用对应数据包后再删除。", 0);
        }
        var source = player.createCommandSourceStack();
        if (!canDelete(player)) return reply(source, "仅限白名单管理员在大厅删除地图", 0);
        var server = player.server;
        if (server.getCommandStorage().get(MAP).getString("active").equals(key)) {
            return reply(source, "不能删除当前已激活的地图", 0);
        }
        int result = change(source, command -> update(server, key, old -> {
            if (expected != null && !expected.equals(old)) throw new IllegalArgumentException("地图已变更，请返回列表");
            return null;
        }) ? reply(command, "地图已删除", 1) : reply(command, "找不到地图", 0));
        if (result != 0) clearSelection(server, source, key);
        return result;
    }

    static int removePoint(ServerPlayer player, String key, int index, Point expected) {
        var source = player.createCommandSourceStack();
        if (!canDelete(player)) return reply(source, "仅限白名单管理员在大厅删除点位", 0);
        return change(source, command -> update(player.server, key, old -> {
            if (index < 0 || index >= old.points.size() || !expected.equals(old.points.get(index))) {
                throw new IllegalArgumentException("点位已变更，请返回列表");
            }
            var points = new ArrayList<>(old.points);
            points.remove(index);
            return new MapEntry(old.name, old.mode, old.submode, points, old.regions);
        }) ? reply(command, "点位已删除", 1) : reply(command, "找不到地图", 0));
    }

    private static void clearSelection(MinecraftServer server, CommandSourceStack source, String key) {
        var config = LobbyMenu.configuration(server).copy();
        if (!key.equals(config.getString("map"))) return;
        config.remove("map");
        LobbyMenu.save(server, config);
        LobbyMenu.resetReady(server);
        reply(source, "已取消选择这张地图", 1);
    }

    static int reply(CommandSourceStack source, String message, int result) {
        if (result == 0) source.sendFailure(Component.literal(message));
        else source.sendSuccess(() -> Component.literal(message), false);
        return result;
    }

    private interface MapCommand {
        int run(CommandSourceStack source) throws IOException;
    }

    private static int change(CommandSourceStack source, MapCommand command) {
        if (!LobbyMenu.idle(source.getServer())) return reply(source, "请先结束当前比赛", 0);
        try {
            return command.run(source);
        } catch (IOException | RuntimeException e) {
            return reply(source, "地图配置未修改 · " + e.getMessage(), 0);
        }
    }
}
