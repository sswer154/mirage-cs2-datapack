package com.sandrone.cs2shop;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerPlayer;

/** Entry point for the optional CS2 AI client editor. */
public final class RegionEditorAccess {
    private RegionEditorAccess() {}

    public static boolean canEdit(ServerPlayer player) { return LobbyMapEditor.canEdit(player); }

    public static CompoundTag snapshot(ServerPlayer player) {
        if (!LobbyMapEditor.canEdit(player)) return null;
        var result = new CompoundTag();
        var maps = new ListTag();
        LobbyMaps.all(player.server).entrySet().stream().sorted(Comparator.comparing(java.util.Map.Entry::getKey))
                .forEach(entry -> {
                    var row = new CompoundTag();
                    row.putString("key", entry.getKey());
                    row.putString("name", entry.getValue().name());
                    row.putString("mode", entry.getValue().mode());
                    row.putString("submode", entry.getValue().submode());
                    row.putBoolean("expedition", LobbyMaps.supports(entry.getValue(), LobbyMenu.Mode.PVE, "expedition"));
                    row.putInt("regions", entry.getValue().regions().size());
                    maps.add(row);
                });
        result.put("maps", maps);
        return result;
    }

    public static CompoundTag runtimeRegions(net.minecraft.server.MinecraftServer server, String key) {
        var map = LobbyMaps.all(server).get(key);
        if (map == null || !LobbyMaps.supports(map, LobbyMenu.Mode.PVE, "expedition")) return null;
        var result = new CompoundTag();
        for (var region : map.regions()) {
            var row = box(region.minX(), region.minY(), region.minZ(), region.maxX() + 1d,
                    region.maxY() + 1d, region.maxZ() + 1d, 1);
            row.putString("dimension", region.dimension());
            row.putString("name", region.name());
            result.put(region.id(), row);
        }
        return result;
    }

    public static CompoundTag preview(ServerPlayer player, String key) {
        if (!LobbyMapEditor.canEdit(player)) return null;
        var map = LobbyMaps.all(player.server).get(key);
        if (map == null) return null;
        var result = new CompoundTag();
        String dimension = player.serverLevel().dimension().location().toString();
        result.putString("preview_dimension", dimension);
        var boxes = new ListTag();
        for (var region : map.regions()) {
            if (!dimension.equals(region.dimension())) continue;
            var box = box(region.minX(), region.minY(), region.minZ(),
                    region.maxX() + 1d, region.maxY() + 1d, region.maxZ() + 1d, region.boundary() ? 0 : 1);
            box.putString("region_id", region.id());
            box.putString("region_name", region.name());
            boxes.add(box);
        }
        var scoped = LobbyMaps.forMode(map, LobbyMenu.mode(player.server), LobbyMenu.submode(player.server));
        scoped.points().stream().filter(point -> dimension.equals(point.dimension())).limit(512).forEach(point ->
                boxes.add(box(point.x() - .22, point.y(), point.z() - .22, point.x() + .22, point.y() + .6,
                        point.z() + .22, point.role().equals("bot_cover") ? 3 : 2)));
        result.put("boxes", boxes);
        return result;
    }

    private static CompoundTag box(double x, double y, double z, double endX, double endY, double endZ, int role) {
        var data = new CompoundTag();
        data.putDouble("x", x);
        data.putDouble("y", y);
        data.putDouble("z", z);
        data.putDouble("endX", endX);
        data.putDouble("endY", endY);
        data.putDouble("endZ", endZ);
        data.putInt("role", role);
        return data;
    }

    public static boolean add(ServerPlayer player, String key, String name, boolean boundary, BlockPos first, BlockPos second)
            throws IOException {
        if (!LobbyMapEditor.canEdit(player) || !key.matches("[a-z0-9_-]{1,32}")
                || name.isBlank() || name.length() > 48 || name.codePoints().anyMatch(Character::isISOControl)) return false;
        var level = player.serverLevel();
        if (level.isOutsideBuildHeight(first) || level.isOutsideBuildHeight(second)
                || !level.getWorldBorder().isWithinBounds(first) || !level.getWorldBorder().isWithinBounds(second)) return false;
        var region = new LobbyMaps.Region(UUID.randomUUID().toString(), name, level.dimension().location().toString(),
                boundary, Math.min(first.getX(), second.getX()), Math.min(first.getY(), second.getY()),
                Math.min(first.getZ(), second.getZ()), Math.max(first.getX(), second.getX()),
                Math.max(first.getY(), second.getY()), Math.max(first.getZ(), second.getZ()));
        try {
            return LobbyMaps.update(player.server, key, old -> {
                if (old.regions().size() >= 128 || old.regions().stream().anyMatch(r -> r.name().equals(region.name()))) {
                    throw new IllegalArgumentException("Invalid region name or limit");
                }
                var merged = new ArrayList<>(old.regions());
                merged.add(region);
                return new LobbyMaps.MapEntry(old.name(), old.mode(), old.submode(), old.points(), merged);
            });
        } catch (IllegalArgumentException rejected) {
            return false;
        }
    }
}
