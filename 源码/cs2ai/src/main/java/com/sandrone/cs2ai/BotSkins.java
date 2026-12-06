package com.sandrone.cs2ai;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import javax.imageio.ImageIO;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

final class BotSkins {
    static boolean valid(byte[] data) {
        if (data.length < 33 || data.length > BotSkinWire.MAX_BYTES) return false;
        var header = java.nio.ByteBuffer.wrap(data);
        if (header.getLong() != 0x89504e470d0a1a0aL || header.getInt() != 13 || header.getInt() != 0x49484452) return false;
        if (header.getInt() != 64) return false;
        int height = header.getInt();
        if (height != 64 && height != 32) return false;
        try {
            var image = ImageIO.read(new ByteArrayInputStream(data));
            return image != null && image.getWidth() == 64 && image.getHeight() == height;
        } catch (IOException | RuntimeException error) {
            return false;
        }
    }

    static String put(MinecraftServer server, byte[] data) throws IOException {
        Path folder = server.getWorldPath(LevelResource.ROOT).resolve("cs2ai/skins");
        Files.createDirectories(folder);
        String id = UUID.randomUUID().toString();
        Files.write(folder.resolve(id + ".png"), data, java.nio.file.StandardOpenOption.CREATE_NEW);
        return id;
    }

    private static Path path(MinecraftServer server, String id) {
        try {
            if (!UUID.fromString(id).toString().equals(id)) return null;
        } catch (IllegalArgumentException invalid) { return null; }
        return server.getWorldPath(LevelResource.ROOT).resolve("cs2ai/skins").resolve(id + ".png");
    }

    static void delete(MinecraftServer server, CompoundTag info) {
        var file = path(server, info.getString("file"));
        if (file == null) return;
        try { Files.deleteIfExists(file); }
        catch (IOException error) { com.mojang.logging.LogUtils.getLogger().warn("Could not remove stored Bot skin", error); }
    }

    static byte[] read(MinecraftServer server, CompoundTag info) {
        var file = path(server, info.getString("file"));
        if (file == null) return new byte[0];
        try (var input = Files.newInputStream(file)) {
            var data = input.readNBytes(BotSkinWire.MAX_BYTES + 1);
            return valid(data) ? data : new byte[0];
        } catch (IOException error) { return new byte[0]; }
    }
}
