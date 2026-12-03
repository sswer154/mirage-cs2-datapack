package com.sandrone.cs2shop;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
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
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.UnaryOperator;

public final class LobbyMaps {
    static final ResourceLocation MAP = id("map");
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final Map<MinecraftServer, Map<String, MapEntry>> CACHE = new WeakHashMap<>();
    private static final Map<MinecraftServer, Map<java.util.UUID, Map<String, MapEntry>>> PREVIEWS = new WeakHashMap<>();
    private static final List<String> BOMB_ROLES = List.of("spawn_t", "spawn_ct", "site_a", "site_b", "lobby", "lobby_t", "lobby_ct");

    private LobbyMaps() {}

    public record Point(String role, String dimension, double x, double y, double z, float yaw, float pitch) {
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
            return tag;
        }
    }

    public record MapEntry(String name, String mode, String submode, List<Point> points) {
        public MapEntry {
            points = List.copyOf(points);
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
                return read(key);
            } catch (IOException | RuntimeException error) {
                Cs2Shop.LOGGER.error("Could not load lobby maps", error);
                return Map.of();
            }
        });
    }

    private static Map<String, MapEntry> read(MinecraftServer server) throws IOException {
        if (!Files.exists(path(server))) return Map.of();
        try (var reader = Files.newBufferedReader(path(server))) {
            Map<String, MapEntry> loaded = JSON.fromJson(reader, new TypeToken<LinkedHashMap<String, MapEntry>>() {}.getType());
            if (loaded == null) throw new IllegalArgumentException("maps.json needs a JSON object");
            loaded.forEach(LobbyMaps::validate);
            return Map.copyOf(loaded);
        }
    }

    private static void validate(String key, MapEntry map) {
        LobbyMenu.Mode mode = LobbyMenu.Mode.byId(map.mode);
        if (!key.matches("[a-z0-9_-]{1,32}") || map.name == null || map.name.isBlank() || map.name.length() > 48
                || mode == null || !mode.submodes.contains(map.submode)) throw new IllegalArgumentException("无效地图 " + key);
        for (Point point : map.points) {
            if (!roles(mode).contains(point.role) || ResourceLocation.tryParse(point.dimension) == null
                    || !Double.isFinite(point.x) || !Double.isFinite(point.y) || !Double.isFinite(point.z)
                    || Math.abs(point.x) > 29_999_984 || Math.abs(point.z) > 29_999_984
                    || !Float.isFinite(point.yaw) || !Float.isFinite(point.pitch)) {
                throw new IllegalArgumentException("无效地图点 " + key);
            }
        }
    }

    private static void save(MinecraftServer server, Map<String, MapEntry> maps) throws IOException {
        maps.forEach(LobbyMaps::validate);
        Path target = path(server);
        Files.createDirectories(target.getParent());
        Path temp = Files.createTempFile(target.getParent(), "maps-", ".tmp");
        try {
            Files.writeString(temp, JSON.toJson(maps));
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
        var maps = new LinkedHashMap<>(read(server));
        if (maps.putIfAbsent(key, map) != null) return false;
        save(server, maps);
        return true;
    }

    public static boolean update(MinecraftServer server, String key, UnaryOperator<MapEntry> change) throws IOException {
        if (!server.isSameThread() || !LobbyMenu.idle(server)) return false;
        var maps = new LinkedHashMap<>(read(server));
        MapEntry old = maps.get(key);
        if (old == null) return false;
        MapEntry next = change.apply(old);
        if (next == null) maps.remove(key);
        else maps.put(key, next);
        save(server, maps);
        return true;
    }

    static List<String> roles(LobbyMenu.Mode mode) {
        return switch (mode) {
            case BOMB -> BOMB_ROLES;
            case TEAM_DM, SOLO_DM -> List.of("spawn", "spawn_t", "spawn_ct", "lobby");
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
            case TEAM_DM, SOLO_DM -> roles.stream().anyMatch(role -> role.startsWith("spawn")) ? "" : "缺少死斗出生点";
            case PVE -> roles.containsAll(List.of("player", "enemy")) ? "" : "缺少玩家点或敌人点";
        };
    }

    static void activate(MinecraftServer server, String key, MapEntry entry) {
        var storage = server.getCommandStorage();
        var map = storage.get(MAP).copy();
        map.putString("active", key);
        // Keep the named dimension available to consumers of the current map storage.
        var runtimePoints = new CompoundTag();
        for (Point point : entry.points) {
            if (!runtimePoints.contains(point.role)) runtimePoints.put(point.role, point.tag());
        }
        map.put("lobby_points", runtimePoints);
        storage.set(MAP, map);

        switch (LobbyMenu.Mode.byId(entry.mode)) {
            case BOMB -> activateBomb(server, key, entry);
            case TEAM_DM, SOLO_DM -> storePoints(server, id("deathmatch_spawns"), key, entry.points,
                    point -> point.role.startsWith("spawn"));
            case PVE -> {
                storePoints(server, id("challenge_points"), key + "/player", entry.points, point -> point.role.equals("player"));
                storePoints(server, id("challenge_points"), key + "/enemy", entry.points, point -> point.role.equals("enemy"));
            }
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
        var existing = new LinkedHashMap<>(read(server));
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
        save(server, existing);
        return reply(source, "已导入 " + (existing.size() - previous) + " 张旧地图", existing.size() - previous);
    }

    static void commands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("cs2map").requires(source -> source.hasPermission(2))
                .then(Commands.literal("list").executes(ctx -> {
                    var src = ctx.getSource();
                    all(src.getServer()).entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry ->
                            reply(src, entry.getKey() + " · " + entry.getValue().name + " · "
                                    + (issue(src.getServer(), entry.getValue()).isEmpty() ? "可用" : issue(src.getServer(), entry.getValue())), 1));
                    return all(src.getServer()).size();
                }))
                .then(Commands.literal("reload").executes(ctx -> change(ctx.getSource(), source -> {
                    var maps = read(source.getServer());
                    CACHE.put(source.getServer(), maps);
                    return reply(source, "已加载 " + maps.size() + " 张地图", 1);
                })))
                .then(Commands.literal("add").then(Commands.argument("key", StringArgumentType.word())
                        .then(Commands.argument("mode", StringArgumentType.word()).executes(ctx ->
                                change(ctx.getSource(), source -> add(source, StringArgumentType.getString(ctx, "key"),
                                        StringArgumentType.getString(ctx, "mode"), "standard")))
                                .then(Commands.argument("submode", StringArgumentType.word()).executes(ctx ->
                                        change(ctx.getSource(), source -> add(source, StringArgumentType.getString(ctx, "key"),
                                                StringArgumentType.getString(ctx, "mode"), StringArgumentType.getString(ctx, "submode"))))))))
                .then(Commands.literal("remove").then(Commands.argument("key", StringArgumentType.word()).executes(ctx ->
                        change(ctx.getSource(), source -> update(source.getServer(), StringArgumentType.getString(ctx, "key"), map -> null)
                                ? reply(source, "地图已移除", 1) : reply(source, "找不到地图", 0)))))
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

    private static int add(CommandSourceStack source, String key, String mode, String submode) throws IOException {
        var server = source.getServer();
        var type = LobbyMenu.Mode.byId(mode);
        if (type == null) return reply(source, "模式可选 bomb、team_dm、solo_dm、pve", 0);
        String active = server.getCommandStorage().get(MAP).getString("active");
        var current = all(server).get(active);
        List<Point> points = type == LobbyMenu.Mode.BOMB ? legacy(server).getOrDefault(active.isEmpty() ? "legacy" : active,
                new MapEntry(key, mode, submode, List.of())).points : List.of();
        if (current != null) points = current.points.stream().filter(point -> roles(type).contains(point.role)).toList();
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
            return new MapEntry(old.name, old.mode, old.submode, points);
        }) ? reply(source, "地图点位已更新", 1) : reply(source, "找不到地图", 0);
    }

    static int rename(ServerPlayer player, String key, String raw) {
        if (!LobbyMapEditor.canEdit(player)) return LobbyMapEditor.denied(player);
        var source = player.createCommandSourceStack();
        String name = raw.strip();
        if (name.isBlank() || name.length() > 48) return reply(source, "地图名称须为 1 至 48 字符", 0);
        return change(source, command -> update(command.getServer(), key,
                old -> new MapEntry(name, old.mode, old.submode, old.points))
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
            points.set(index, Point.of(expected.role, player));
            return new MapEntry(old.name, old.mode, old.submode, points);
        }) ? reply(source, "地图点位已更新", 1) : reply(source, "找不到地图", 0));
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
