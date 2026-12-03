package com.sandrone.cs2fairplay;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.minecraft.Util;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

final class MatchReview {
    static final String FILE = "suspect-review.json";
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().create();
    static final Config DEFAULTS = new Config(true, 25, 5.0, 2, 32.0);

    record Config(boolean enabled, int minTrackingTicks, double minTurnDegrees,
                  int minEpisodes, double maxRange) {
        boolean valid() {
            return minTrackingTicks >= OccludedTracking.INTERVAL && minTrackingTicks <= 200
                    && minTurnDegrees > 0 && minTurnDegrees <= 90
                    && minEpisodes >= 1 && minEpisodes <= OccludedTracking.MAX_EVIDENCE
                    && maxRange >= 4 && maxRange <= 64;
        }
    }

    record Subject(UUID uuid, String playerId, String metric, List<OccludedTracking.Episode> evidence,
                   List<String> auditFiles) {}
    record Report(int schema, String use, String match, int auditStartGameTick, Config config,
                  List<Subject> subjects, List<String> clientEvidenceFiles) {}

    private MatchReview() {}

    static Config loadConfig() {
        Path file = FMLPaths.CONFIGDIR.get().resolve("cs2fairplay-match-review.json");
        try {
            if (Files.notExists(file)) {
                Files.writeString(file, JSON.toJson(DEFAULTS), StandardOpenOption.CREATE_NEW);
                return DEFAULTS;
            }
            var config = JSON.fromJson(Files.readString(file), Config.class);
            if (config != null && config.valid()) return config;
            Cs2FairPlay.LOGGER.warn("Invalid CS2 match review config; using defaults: {}", file);
        } catch (IOException | RuntimeException error) {
            Cs2FairPlay.LOGGER.warn("Could not read CS2 match review config; using defaults", error);
        }
        return DEFAULTS;
    }

    static void write(Path directory, int auditStartGameTick, Config config, List<Subject> subjects, List<String> clientEvidenceFiles) {
        try {
            Files.writeString(directory.resolve(FILE),
                    JSON.toJson(new Report(1, "manual_review_only", directory.getFileName().toString(), auditStartGameTick,
                            config, subjects, clientEvidenceFiles)),
                    StandardOpenOption.CREATE_NEW);
        } catch (java.nio.file.FileAlreadyExistsException ignored) {
            // A second settlement must not overwrite the first report.
        } catch (IOException error) {
            Cs2FairPlay.LOGGER.warn("Could not write CS2 match review {}", directory, error);
        }
    }

    static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("cs2review").requires(s -> s.hasPermission(2))
                .then(VisibilityStudy.command())
                .then(Commands.literal("recent").executes(c -> recent(c.getSource(), 5))
                        .then(Commands.argument("limit", IntegerArgumentType.integer(1, 20))
                                .executes(c -> recent(c.getSource(), IntegerArgumentType.getInteger(c, "limit")))))
                .then(Commands.literal("verify").then(Commands.argument("match", StringArgumentType.string())
                        .executes(c -> verify(c.getSource(), StringArgumentType.getString(c, "match"), false))))
                .then(Commands.literal("show").then(Commands.argument("match", StringArgumentType.string())
                        .executes(c -> show(c.getSource(), StringArgumentType.getString(c, "match"))))));
    }

    private static Path root(CommandSourceStack source) {
        return InputAuditServer.directory(source.getServer());
    }

    private static int recent(CommandSourceStack source, int limit) {
        if (Files.notExists(root(source))) {
            source.sendSuccess(() -> Component.literal("暂无比赛复核报告。"), false);
            return 0;
        }
        try (var directories = Files.list(root(source))) {
            var reports = directories.filter(p -> AuditWire.validName(p.getFileName().toString()))
                    .filter(p -> Files.isRegularFile(p.resolve(FILE)) || Files.isRegularFile(p.resolve(VisibilityStudy.FILE)))
                    .sorted(Comparator.reverseOrder()).limit(limit).toList();
            int shown = 0;
            for (var path : reports) {
                var report = read(path);
                if (report == null && !Files.isRegularFile(path.resolve(VisibilityStudy.FILE))) continue;
                String match = path.getFileName().toString();
                String summary = report == null ? "可见性试验记录" : report.subjects().size() + " 人待人工复核";
                deliver(source, match + " · " + summary + " · /cs2review show \"" + match + "\"");
                shown++;
            }
            if (shown == 0) deliver(source, "暂无比赛复核报告。");
            return shown;
        } catch (IOException error) {
            source.sendFailure(Component.literal("无法读取比赛复核报告。"));
            return 0;
        }
    }

    private static int show(CommandSourceStack source, String match) {
        return verify(source, match, true);
    }

    private static int verify(CommandSourceStack source, String match, boolean show) {
        if (!AuditWire.validName(match)) {
            source.sendFailure(Component.literal("场次名称无效。请使用 /cs2review recent 查询。"));
            return 0;
        }
        var server = source.getServer();
        Path directory = root(source).resolve(match);
        Path anchors = AuditIntegrity.anchors(server);
        CompletableFuture.supplyAsync(() -> AuditIntegrity.verify(anchors, directory), Util.ioPool())
                .thenAccept(result -> server.execute(() -> {
                    String message = match + " · " + result.detail();
                    if (result.state() == AuditIntegrity.State.INVALID
                            || result.state() == AuditIntegrity.State.UNSEALED) {
                        source.sendFailure(Component.literal(message));
                        return;
                    }
                    deliver(source, message);
                    if (show) {
                        boolean hasAim = result.state() == AuditIntegrity.State.VERIFIED && showAimFiles(source, directory);
                        showReport(source, directory, match, hasAim);
                    }
                }));
        return 1;
    }

    private static boolean showAimFiles(CommandSourceStack source, Path directory) {
        try (var files = Files.list(directory)) {
            var traces = files.filter(path -> path.getFileName().toString().endsWith(AimTrace.FILE_SUFFIX))
                    .sorted().toList();
            for (var trace : traces) deliver(source, "服务端瞄准与命中复核 " + trace.getFileName());
            return !traces.isEmpty();
        } catch (IOException error) {
            source.sendFailure(Component.literal("无法列出服务端瞄准记录。"));
            return false;
        }
    }

    private static int showReport(CommandSourceStack source, Path directory, String match, boolean hasAim) {
        var report = read(directory);
        boolean hasVisibility = Files.isRegularFile(directory.resolve(VisibilityStudy.FILE));
        if (report == null) {
            if (hasVisibility) {
                deliver(source, match + " · 可见性试验记录 " + VisibilityStudy.FILE);
                return 1;
            }
            if (hasAim) return 1;
            source.sendFailure(Component.literal("找不到这场比赛的复核报告。"));
            return 0;
        }
        deliver(source, report.match() + " · 线索仅供人工复核");
        if (Files.isRegularFile(directory.resolve(ModAdmission.FILE))) deliver(source, "参赛模组准入记录 " + ModAdmission.FILE);
        if (hasVisibility) deliver(source, "可见性试验记录 " + VisibilityStudy.FILE + " · tick 与本场操作日志一致");
        if (!report.config().enabled()) deliver(source, "本场未启用隔墙跟踪采样。");
        else if (report.subjects().isEmpty()) deliver(source, "本场未触发已配置指标。");
        if (report.clientEvidenceFiles() != null) {
            for (var file : report.clientEvidenceFiles()) deliver(source, "  客户端反作弊记录与覆盖情况 " + file);
        }
        for (var subject : report.subjects()) {
            deliver(source, subject.playerId() + " (" + subject.uuid() + ")");
            for (var file : subject.auditFiles()) deliver(source, "  关联操作日志 " + file);
            for (var episode : subject.evidence()) {
                deliver(source, "  隔实墙跟踪 " + episode.targetId() + " · 服务端 tick "
                        + episode.startTick() + "–" + episode.endTick()
                        + String.format(java.util.Locale.ROOT, " · 朝向变化 %.1f° · 目标方位变化 %.1f°",
                                episode.viewTurnDegrees(), episode.bearingTurnDegrees()));
                showContext(source, report.auditStartGameTick(), "起点", episode.startContext());
                showContext(source, report.auditStartGameTick(), "终点", episode.endContext());
            }
        }
        return 1;
    }

    private static void showContext(CommandSourceStack source, int matchStart, String label,
                                    OccludedTracking.Context context) {
        if (context == null) return;
        String tracking = switch (context.tracking()) {
            case "filtered" -> "服务端过滤";
            case "tracked" -> "服务端正在跟踪";
            default -> "服务端未跟踪";
        };
        String fire = context.targetFireTick() == null ? ""
                : " · 目标最近开火审计 tick " + (context.targetFireTick() - matchStart);
        deliver(source, String.format(java.util.Locale.ROOT,
                "    %s · 第 %d 回合 · 审计 tick %d · %s · 视角 %.1f° / %.1f°%s%s",
                label, context.round(), context.serverTick() - matchStart, tracking, context.yaw(), context.pitch(),
                context.rttMillis() < 0 ? "" : " · RTT " + context.rttMillis() + " ms", fire));
    }

    private static Report read(Path path) {
        if (!Files.isRegularFile(path.resolve(FILE))) return null;
        try {
            var report = JSON.fromJson(Files.readString(path.resolve(FILE)), Report.class);
            return report != null && report.schema() == 1 && report.config() != null && report.subjects() != null ? report : null;
        } catch (IOException | RuntimeException error) {
            Cs2FairPlay.LOGGER.warn("Could not read CS2 match review {}", path, error);
            return null;
        }
    }

    private static void deliver(CommandSourceStack source, String message) {
        source.sendSuccess(() -> Component.literal(message), false);
    }
}
