package com.sandrone.cs2shop;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.server.MinecraftServer;
import net.neoforged.fml.loading.FMLPaths;

/** 地图编辑与删除白名单，存放在 config/cs2map-whitelist.json，改完执行 /cs2map whitelist reload。 */
final class MapWhitelist {
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path FILE = FMLPaths.CONFIGDIR.get().resolve("cs2map-whitelist.json");
    private static final Set<String> EDITOR = new HashSet<>();
    private static final Set<String> DELETE = new HashSet<>();
    private static boolean loaded;

    private MapWhitelist() {}

    static void ensureLoaded() {
        if (!loaded) reload(null);
    }

    static boolean reload(MinecraftServer server) {
        EDITOR.clear();
        DELETE.clear();
        try {
            if (!Files.exists(FILE)) {
                var root = new JsonObject();
                root.add("editor", JSON.toJsonTree(java.util.List.of()));
                root.add("delete", JSON.toJsonTree(java.util.List.of()));
                Files.createDirectories(FILE.getParent());
                Files.writeString(FILE, JSON.toJson(root));
            }
            var root = JSON.fromJson(Files.readString(FILE), JsonObject.class);
            if (root != null) {
                if (root.has("editor")) root.getAsJsonArray("editor").forEach(id -> EDITOR.add(id.getAsString().toLowerCase()));
                if (root.has("delete")) root.getAsJsonArray("delete").forEach(id -> DELETE.add(id.getAsString().toLowerCase()));
            }
            loaded = true;
            return true;
        } catch (Exception error) {
            Cs2Shop.LOGGER.warn("[cs2shop] 读取地图白名单失败: {}", error.getMessage());
            return false;
        }
    }

    static boolean canEdit(net.minecraft.server.level.ServerPlayer player) {
        ensureLoaded();
        return EDITOR.contains(player.getUUID().toString().toLowerCase());
    }

    static boolean canDelete(net.minecraft.server.level.ServerPlayer player) {
        ensureLoaded();
        return DELETE.contains(player.getUUID().toString().toLowerCase());
    }

    static Path file() { return FILE; }
}
