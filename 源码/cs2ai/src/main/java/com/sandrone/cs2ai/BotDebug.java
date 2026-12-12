package com.sandrone.cs2ai;

import com.google.gson.JsonObject;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

final class BotDebug {
    private static final int MAX_FILE_BYTES = 512 * 1024;
    private static final int MAX_FILES = 12;
    private static final long RETENTION_MS = Duration.ofDays(7).toMillis();
    private static final ResourceLocation MAP = ResourceLocation.fromNamespaceAndPath("cs2", "map");
    private final Set<UUID> viewers = new HashSet<>();
    private BufferedWriter record;
    private int bytes;
    private int startedTick;

    boolean recording() { return record != null; }

    int overlay(ServerPlayer viewer, boolean show) {
        if (!show) {
            viewers.remove(viewer.getUUID());
            send(viewer, "");
            return 1;
        }
        if (!supports(viewer)) {
            viewer.sendSystemMessage(Component.literal("请先更新客户端 CS2 AI 模组。"));
            return 0;
        }
        viewers.add(viewer.getUUID());
        viewer.sendSystemMessage(Component.literal("Bot 调试已开启，按 F3 查看。"));
        return 1;
    }

    void tick(MinecraftServer server, List<TrainingBot> bots) {
        if (viewers.isEmpty() || server.getTickCount() % 10 != 0) return;
        viewers.removeIf(id -> {
            var viewer = server.getPlayerList().getPlayer(id);
            if (viewer == null) return true;
            if (!viewer.hasPermissions(2)) {
                send(viewer, "");
                return true;
            }
            var lines = new StringBuilder("CS2 Bot 调试");
            for (var bot : bots) {
                if (bot.isAlive() && bot.level() == viewer.level()) lines.append('\n').append(bot.brain.overlay(server.getTickCount()));
            }
            send(viewer, lines.toString());
            return false;
        });
    }

    private static boolean supports(ServerPlayer viewer) {
        return viewer.connection != null && NetworkRegistry.hasChannel(viewer.connection, BotDebugWire.TYPE.id());
    }

    private static void send(ServerPlayer viewer, String text) {
        if (!supports(viewer)) return;
        int end = Math.min(8192, text.length());
        if (end > 0 && Character.isHighSurrogate(text.charAt(end - 1))) end--;
        PacketDistributor.sendToPlayer(viewer, new BotDebugWire(text.substring(0, end)));
    }

    int start(CommandSourceStack source, String scenario, List<TrainingBot> bots) {
        if (recording()) {
            source.sendFailure(Component.literal("已有 Bot 决策记录正在写入。"));
            return 0;
        }
        if (!scenario.matches("[a-zA-Z0-9_-]{1,48}")) {
            source.sendFailure(Component.literal("场景编号请使用 1 到 48 个英文字母、数字、下划线或连字符。"));
            return 0;
        }
        var server = source.getServer();
        var folder = server.getWorldPath(LevelResource.ROOT).resolve("cs2-bot-decisions");
        try {
            Files.createDirectories(folder);
            prune(folder);
            var path = folder.resolve(System.currentTimeMillis() + "-" + scenario + ".jsonl");
            record = Files.newBufferedWriter(path, StandardCharsets.UTF_8, java.nio.file.StandardOpenOption.CREATE_NEW);
            bytes = 0;
            startedTick = server.getTickCount();
            var start = new JsonObject();
            start.addProperty("event", "start");
            start.addProperty("scenario", scenario);
            start.addProperty("map", map(server));
            write(start);
            for (var bot : bots) bot.brain.recordSetup(startedTick);
            source.sendSuccess(() -> Component.literal("Bot 决策记录已开启 · " + path.getFileName()), false);
            return 1;
        } catch (IOException error) {
            close();
            source.sendFailure(Component.literal("无法打开 Bot 决策记录 · " + error.getMessage()));
            return 0;
        }
    }

    private static void prune(Path folder) throws IOException {
        try (var paths = Files.list(folder)) {
            long expires = System.currentTimeMillis() - RETENTION_MS;
            var files = paths.filter(path -> path.getFileName().toString().matches("[0-9]+-[a-zA-Z0-9_-]+\\.jsonl"))
                    .sorted(Comparator.reverseOrder()).toList();
            for (int i = 0; i < files.size(); i++) {
                var file = files.get(i);
                if (i >= MAX_FILES - 1 || Files.getLastModifiedTime(file).toMillis() < expires) Files.deleteIfExists(file);
            }
        }
    }

    void event(TrainingBot bot, BotProfile profile, int now, String event, String reason, Vec3 point, String target) {
        if (!recording()) return;
        var line = new JsonObject();
        line.addProperty("tick", now - startedTick);
        line.addProperty("event", event);
        line.addProperty("reason", reason);
        line.addProperty("bot", bot.getName().getString());
        line.addProperty("id", bot.getId());
        line.addProperty("difficulty", profile.name());
        line.addProperty("map", map(bot.level().getServer()));
        line.addProperty("dimension", bot.level().dimension().location().toString());
        addPosition(line, "botPosition", bot.position());
        if (point != null) addPosition(line, "point", point);
        if (!target.isEmpty()) line.addProperty("target", target);
        write(line);
    }

    private static String map(MinecraftServer server) {
        return server == null ? "" : server.getCommandStorage().get(MAP).getString("active");
    }

    private static void addPosition(JsonObject line, String key, Vec3 position) {
        var coordinates = new com.google.gson.JsonArray(3);
        coordinates.add(position.x);
        coordinates.add(position.y);
        coordinates.add(position.z);
        line.add(key, coordinates);
    }

    private void write(JsonObject entry) {
        if (!recording()) return;
        String line = entry + "\n";
        int size = line.getBytes(StandardCharsets.UTF_8).length;
        if (bytes + size > MAX_FILE_BYTES) {
            close();
            return;
        }
        try {
            record.write(line);
            bytes += size;
        } catch (IOException error) {
            com.mojang.logging.LogUtils.getLogger().warn("Could not write CS2 AI decision log", error);
            close();
        }
    }

    void close() {
        if (!recording()) return;
        try {
            record.close();
        } catch (IOException error) {
            com.mojang.logging.LogUtils.getLogger().warn("Could not close CS2 AI decision log", error);
        } finally {
            record = null;
        }
    }
}
