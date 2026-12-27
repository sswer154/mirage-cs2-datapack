package com.sandrone.cs2shop;

import com.mojang.brigadier.arguments.StringArgumentType;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Locale;
import net.minecraft.commands.Commands;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerPlayer;

public final class MapPointRanges {
    private MapPointRanges() {}

    static void register(net.neoforged.neoforge.event.RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("cs2pointrange")
                .requires(source -> source.getEntity() instanceof ServerPlayer player && LobbyMapEditor.canEdit(player))
                .then(Commands.argument("parameters", StringArgumentType.greedyString()).executes(ctx -> {
                    var player = ctx.getSource().getPlayerOrException();
                    var args = StringArgumentType.getString(ctx, "parameters").strip().split("\\s+");
                    try {
                        if (args.length == 2 && args[0].equals("export")) return export(player, args[1]);
                        var map = LobbyMaps.all(player.server).get(args[0]);
                        int index = Integer.parseInt(args[1]) - 1;
                        if (map == null || index < 0 || index >= map.points().size()) throw new IllegalArgumentException();
                        var point = map.points().get(index);
                        if (args.length == 3 && args[2].equals("preview")) return preview(player, point);
                        if (args.length == 3 && args[2].equals("default")) return set(player, args[0], index, point, null);
                        if (args.length == 8 && args[2].equals("move")) {
                            var changed = new LobbyMaps.Point(point.role(), point.dimension(), Double.parseDouble(args[3]),
                                    Double.parseDouble(args[4]), Double.parseDouble(args[5]), Float.parseFloat(args[6]),
                                    Float.parseFloat(args[7]), point.range());
                            var level = changed.level(player.server);
                            if (level == null || !(changed.y() >= level.getMinBuildHeight() && changed.y() < level.getMaxBuildHeight())) {
                                throw new IllegalArgumentException();
                            }
                            return savePoint(player, args[0], index, point, changed);
                        }
                        if (args.length != 6) throw new IllegalArgumentException();
                        var range = new LobbyMaps.PointRange(args[2], Double.parseDouble(args[3]),
                                Double.parseDouble(args[4]), Double.parseDouble(args[5]));
                        return set(player, args[0], index, point, range);
                    } catch (IllegalArgumentException | IndexOutOfBoundsException invalid) {
                        return LobbyMaps.reply(ctx.getSource(), "用法：/cs2pointrange 地图 点位编号 形状 X Y Z，或使用 preview / default", 0);
                    }
                })));
    }

    private static int export(ServerPlayer player, String key) {
        var map = key.matches("[a-z0-9_-]{1,32}") ? LobbyMaps.all(player.server).get(key) : null;
        if (map == null) return LobbyMaps.reply(player.createCommandSourceStack(), "找不到地图。", 0);
        var directory = player.server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)
                .resolve("serverconfig/cs2/exports");
        try {
            java.nio.file.Files.createDirectories(directory);
            var target = directory.resolve(key + ".zip");
            var temporary = java.nio.file.Files.createTempFile(directory, key + "-", ".zip");
            try {
                try (var zip = new java.util.zip.ZipOutputStream(java.nio.file.Files.newOutputStream(temporary))) {
                    put(zip, "pack.mcmeta", "{\"pack\":{\"pack_format\":48,\"description\":\"CS2 map configuration\"}}");
                    put(zip, "data/cs2/cs2_maps/" + key + ".json", LobbyMaps.mapJson(map));
                }
                java.nio.file.Files.move(temporary, target);
            } finally {
                java.nio.file.Files.deleteIfExists(temporary);
            }
            return LobbyMaps.reply(player.createCommandSourceStack(), "地图配置已导出到 serverconfig/cs2/exports/" + key + ".zip", 1);
        } catch (java.nio.file.FileAlreadyExistsException existing) {
            return LobbyMaps.reply(player.createCommandSourceStack(), "同名导出已存在，请先备份或移走旧 ZIP。", 0);
        } catch (IOException error) {
            Cs2Shop.LOGGER.warn("Could not export map {}", key, error);
            return LobbyMaps.reply(player.createCommandSourceStack(), "地图导出失败，请检查服务端日志。", 0);
        }
    }

    private static void put(java.util.zip.ZipOutputStream zip, String path, String content) throws IOException {
        zip.putNextEntry(new java.util.zip.ZipEntry(path));
        zip.write(content.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    static int set(ServerPlayer player, String key, int index, LobbyMaps.Point expected, LobbyMaps.PointRange range) {
        return savePoint(player, key, index, expected, expected.withRange(range));
    }

    private static int savePoint(ServerPlayer player, String key, int index, LobbyMaps.Point expected, LobbyMaps.Point replacement) {
        if (!LobbyMapEditor.canEdit(player)) return LobbyMapEditor.denied(player);
        try {
            boolean saved = LobbyMaps.update(player.server, key, old -> {
                if (index < 0 || index >= old.points().size() || !old.points().get(index).equals(expected)) {
                    throw new IllegalArgumentException("点位已变更，请刷新列表。");
                }
                var points = new ArrayList<>(old.points());
                points.set(index, replacement);
                return new LobbyMaps.MapEntry(old.name(), old.mode(), old.submode(), points, old.regions());
            });
            return LobbyMaps.reply(player.createCommandSourceStack(), saved ? "已保存点位范围，下场生效。" : "找不到地图。", saved ? 1 : 0);
        } catch (IOException | IllegalArgumentException error) {
            return LobbyMaps.reply(player.createCommandSourceStack(), "无法保存点位范围，请刷新列表或检查日志。", 0);
        }
    }

    private static LobbyMaps.PointRange defaultRange(LobbyMaps.Point point) {
        double size = point.role().startsWith("site_") ? 7 : 0.5;
        return new LobbyMaps.PointRange("sphere", size, size, size);
    }

    static String describe(LobbyMaps.Point point) {
        var r = point.range();
        if (r == null && !point.role().startsWith("site_")) return "未配置范围";
        if (r == null) r = defaultRange(point);
        String name = switch (r.shape()) {
            case "box" -> "长方体";
            case "cylinder" -> "圆柱";
            case "polygon" -> "多边形 · " + r.vertices().size() + " 点";
            default -> "球形";
        };
        return String.format(Locale.ROOT, "%s · 半尺寸 %.2f / %.2f / %.2f", name, r.x(), r.y(), r.z());
    }

    public static boolean contains(LobbyMaps.PointRange range, double dx, double dy, double dz) {
        return switch (range.shape()) {
            case "polygon" -> Math.abs(dy - range.offsetY()) <= range.y()
                    && MapPolygonTool.contains(range.vertices(), dx, dz);
            case "box" -> Math.abs(dx) <= range.x() && Math.abs(dy) <= range.y() && Math.abs(dz) <= range.z();
            case "cylinder" -> Math.abs(dy) <= range.y() && dx * dx + dz * dz <= range.x() * range.x();
            default -> dx * dx + dy * dy + dz * dz <= range.x() * range.x();
        };
    }

    // 0 lets older and manually placed marker maps keep their native lookup.
    public static int bombSite(ServerPlayer player) {
        var config = player.server.getCommandStorage().get(LobbyMaps.MAP);
        if (!config.getString("active").equals(config.getString("lobby_points_map"))) return 0;
        var points = config.getCompound("lobby_points");
        if (!points.getCompound("site_a").contains("range") && !points.getCompound("site_b").contains("range")) return 0;
        String dimension = player.serverLevel().dimension().location().toString();
        for (int i = 0; i < 2; i++) {
            var point = points.getCompound(i == 0 ? "site_a" : "site_b");
            if (!dimension.equals(point.getString("dimension"))) continue;
            var r = point.getCompound("range");
            double dx = player.getX() - point.getDouble("x");
            double dy = player.getY() - point.getDouble("y");
            double dz = player.getZ() - point.getDouble("z");
            if (r.getString("shape").equals("polygon")) {
                if (Math.abs(dy - r.getDouble("offset_y")) > r.getDouble("y")
                        || Math.abs(dx) > r.getDouble("x") || Math.abs(dz) > r.getDouble("z")) continue;
                var vertices = r.getList("vertices", net.minecraft.nbt.Tag.TAG_COMPOUND).stream()
                        .map(value -> (net.minecraft.nbt.CompoundTag)value)
                        .map(value -> new LobbyMaps.Vertex(value.getDouble("x"), value.getDouble("z"))).toList();
                if (MapPolygonTool.contains(vertices, dx, dz)) return i + 1;
            } else {
                var range = r.isEmpty() ? new LobbyMaps.PointRange("sphere", 7, 7, 7)
                        : new LobbyMaps.PointRange(r.getString("shape"), r.getDouble("x"), r.getDouble("y"), r.getDouble("z"));
                if (contains(range, dx, dy, dz)) return i + 1;
            }
        }
        return -1;
    }

    static int preview(ServerPlayer player, LobbyMaps.Point point) {
        return preview(player, point, true);
    }

    static int preview(ServerPlayer player, LobbyMaps.Point point, boolean message) {
        if (LobbyMenu.state(player.server) == 8 && point.role().startsWith("site_")) return 0;
        if (!LobbyMapEditor.canEdit(player)) return LobbyMapEditor.denied(player);
        var level = player.serverLevel();
        if (point.level(player.server) != level) return LobbyMaps.reply(player.createCommandSourceStack(), "请先到点位所在维度。", 0);
        var r = point.range() == null ? defaultRange(point) : point.range();
        if (r.shape().equals("polygon")) {
            var floor = new ArrayList<net.minecraft.world.phys.Vec3>();
            var ceiling = new ArrayList<net.minecraft.world.phys.Vec3>();
            for (var vertex : r.vertices()) {
                double x = point.x() + vertex.x();
                double z = point.z() + vertex.z();
                floor.add(new net.minecraft.world.phys.Vec3(x, point.y() + r.offsetY() - r.y(), z));
                ceiling.add(new net.minecraft.world.phys.Vec3(x, point.y() + r.offsetY() + r.y(), z));
                MapPolygonTool.line(player, floor.getLast(), ceiling.getLast());
            }
            MapPolygonTool.outline(player, floor, true);
            MapPolygonTool.outline(player, ceiling, true);
            return message ? LobbyMaps.reply(player.createCommandSourceStack(), describe(point), 1) : 1;
        }
        int samples = 36;
        for (int i = 0; i < samples; i++) {
            double u = 2 * Math.PI * i / samples;
            double x = Math.cos(u) * r.x();
            double z = Math.sin(u) * r.z();
            if (r.shape().equals("box")) {
                double t = 2d * i / (samples - 1) - 1;
                for (int sign : new int[]{-1, 1}) {
                    dot(player, point, t * r.x(), sign * r.y(), -r.z());
                    dot(player, point, t * r.x(), sign * r.y(), r.z());
                    dot(player, point, sign * r.x(), -r.y(), t * r.z());
                    dot(player, point, sign * r.x(), r.y(), t * r.z());
                    if (i % 4 == 0) {
                        dot(player, point, sign * r.x(), t * r.y(), -r.z());
                        dot(player, point, sign * r.x(), t * r.y(), r.z());
                    }
                }
            } else if (r.shape().equals("cylinder")) {
                dot(player, point, x, r.y(), z);
                dot(player, point, x, -r.y(), z);
            } else {
                dot(player, point, x, 0, z);
                dot(player, point, x, z, 0);
                dot(player, point, 0, x, z);
            }
        }
        return message ? LobbyMaps.reply(player.createCommandSourceStack(), describe(point), 1) : 1;
    }

    private static void dot(ServerPlayer player, LobbyMaps.Point point, double x, double y, double z) {
        player.serverLevel().sendParticles(player, ParticleTypes.END_ROD, true,
                point.x() + x, point.y() + y, point.z() + z, 1, 0, 0, 0, 0);
    }
}