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
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.minecraft.Util;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

final class MatchReview {
    static final String FILE = "suspect-review.json";
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().create();
    static final Config DEFAULTS = new Config(true, 25, 5.0, 2, 32.0, 45.0, 2, 40, 40);

    record Config(boolean enabled, int minTrackingTicks, double minTurnDegrees,
                  int minEpisodes, double maxRange,
                  Double snapTurnDegrees, Integer minSnapEvents,
                  Integer maxSnippetsPerMatch, Integer contextWindowTicks) {
        boolean valid() {
            double snap = effectiveSnapTurnDegrees();
            int snaps = effectiveMinSnapEvents();
            int maxSnip = effectiveMaxSnippets();
            int win = effectiveContextWindowTicks();
            return minTrackingTicks >= OccludedTracking.INTERVAL && minTrackingTicks <= 200
                    && minTurnDegrees > 0 && minTurnDegrees <= 90
                    && minEpisodes >= 1 && minEpisodes <= OccludedTracking.MAX_EVIDENCE
                    && maxRange >= 4 && maxRange <= 64
                    && snap >= 15.0 && snap <= 180.0
                    && snaps >= 1 && snaps <= 20
                    && maxSnip >= 5 && maxSnip <= 200
                    && win >= 10 && win <= 200;
        }

        double effectiveSnapTurnDegrees() {
            return snapTurnDegrees == null ? 45.0 : snapTurnDegrees;
        }

        int effectiveMinSnapEvents() {
            return minSnapEvents == null ? 2 : minSnapEvents;
        }

        int effectiveMaxSnippets() {
            return maxSnippetsPerMatch == null ? 40 : maxSnippetsPerMatch;
        }

        int effectiveContextWindowTicks() {
            return contextWindowTicks == null ? 40 : contextWindowTicks;
        }
    }

    record Subject(UUID uuid, String playerId, String metric, List<OccludedTracking.Episode> evidence,
                   List<String> auditFiles) {}
    record Report(int schema, String use, String match, int auditStartGameTick, Config config,
                  List<Subject> subjects, List<String> clientEvidenceFiles) {}

    private enum ViewMode { VERIFY_ONLY, SHOW, CASES, TIMELINE }

    private MatchReview() {}
    private static final Path CONFIG_PATH = Cs2ConfigLayout.prepare("cs2fairplay-match-review.json");

    static Config loadConfig() {
        Path file = CONFIG_PATH;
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
                .then(LagCompensation.command())
                .then(Commands.literal("recent").executes(c -> recent(c.getSource(), 5))
                        .then(Commands.argument("limit", IntegerArgumentType.integer(1, 20))
                                .executes(c -> recent(c.getSource(), IntegerArgumentType.getInteger(c, "limit")))))
                .then(Commands.literal("verify").then(Commands.argument("match", StringArgumentType.string())
                        .executes(c -> inspect(c.getSource(), StringArgumentType.getString(c, "match"), ViewMode.VERIFY_ONLY, null))))
                .then(Commands.literal("show").then(Commands.argument("match", StringArgumentType.string())
                        .executes(c -> inspect(c.getSource(), StringArgumentType.getString(c, "match"), ViewMode.SHOW, null))))
                .then(Commands.literal("cases").then(Commands.argument("match", StringArgumentType.string())
                        .executes(c -> inspect(c.getSource(), StringArgumentType.getString(c, "match"), ViewMode.CASES, null))
                        .then(Commands.argument("player", StringArgumentType.word())
                                .executes(c -> inspect(c.getSource(), StringArgumentType.getString(c, "match"),
                                        ViewMode.CASES, StringArgumentType.getString(c, "player"))))))
                .then(Commands.literal("timeline").then(Commands.argument("match", StringArgumentType.string())
                        .executes(c -> inspect(c.getSource(), StringArgumentType.getString(c, "match"), ViewMode.TIMELINE, null))
                        .then(Commands.argument("player", StringArgumentType.word())
                                .executes(c -> inspect(c.getSource(), StringArgumentType.getString(c, "match"),
                                        ViewMode.TIMELINE, StringArgumentType.getString(c, "player"))))))
                .then(Commands.literal("report").then(Commands.argument("target", EntityArgument.player())
                        .executes(c -> InputAuditServer.submitReport(c.getSource(), EntityArgument.getPlayer(c, "target"), "", true))
                        .then(Commands.argument("reason", StringArgumentType.greedyString())
                                .executes(c -> InputAuditServer.submitReport(c.getSource(), EntityArgument.getPlayer(c, "target"),
                                        StringArgumentType.getString(c, "reason"), true))))));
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
                    .filter(p -> Files.isRegularFile(p.resolve(FILE))
                            || Files.isRegularFile(p.resolve(VisibilityStudy.FILE))
                            || Files.isRegularFile(p.resolve(ReviewScreening.FILE))
                            || Files.isRegularFile(p.resolve(ShootTimeline.FILE)))
                    .sorted(Comparator.reverseOrder()).limit(limit).toList();
            int shown = 0;
            for (var path : reports) {
                var report = read(path);
                var screening = ReviewScreening.read(path);
                var timeline = ShootTimeline.read(path);
                boolean hasVis = Files.isRegularFile(path.resolve(VisibilityStudy.FILE));
                if (report == null && screening == null && timeline == null && !hasVis) continue;
                String match = path.getFileName().toString();
                StringBuilder summary = new StringBuilder();
                if (report != null) summary.append(report.subjects().size()).append(" 人隔墙线索");
                if (screening != null) {
                    if (!summary.isEmpty()) summary.append(" / ");
                    summary.append(screening.flaggedPlayers().size()).append(" 人筛查待复核(")
                            .append(screening.cases().size()).append(" 片段)");
                }
                if (timeline != null) {
                    int anomalies = timeline.players().stream().mapToInt(ShootTimeline.PlayerSummary::recordedAnomalies).sum();
                    if (!summary.isEmpty()) summary.append(" / ");
                    summary.append("射击异常 ").append(anomalies).append(" 条");
                }
                if (summary.isEmpty()) summary.append("可见性试验记录");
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

    private static int inspect(CommandSourceStack source, String match, ViewMode mode, String playerFilter) {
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
                    switch (mode) {
                        case VERIFY_ONLY -> {}
                        case SHOW -> {
                            boolean hasAim = result.state() == AuditIntegrity.State.VERIFIED && showAimFiles(source, directory);
                            showReport(source, directory, match, hasAim);
                        }
                        case CASES -> showScreeningCases(source, directory, match, playerFilter);
                        case TIMELINE -> showShootTimeline(source, directory, match, playerFilter);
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
        var screening = ReviewScreening.read(directory);
        var timeline = ShootTimeline.read(directory);
        boolean hasVisibility = Files.isRegularFile(directory.resolve(VisibilityStudy.FILE));
        if (report == null && screening == null && timeline == null) {
            if (hasVisibility) {
                deliver(source, match + " · 可见性试验记录 " + VisibilityStudy.FILE);
                return 1;
            }
            if (hasAim) return 1;
            source.sendFailure(Component.literal("找不到这场比赛的复核报告。"));
            return 0;
        }
        deliver(source, match + " · 线索仅供授权维护者人工复核（不自动处罚）");
        if (Files.isRegularFile(directory.resolve(ModAdmission.FILE))) deliver(source, "参赛模组准入记录 " + ModAdmission.FILE);
        if (hasVisibility) deliver(source, "可见性试验记录 " + VisibilityStudy.FILE + " · tick 与本场操作日志一致");
        if (screening != null) {
            deliver(source, String.format(Locale.ROOT,
                    "反作弊筛查与举报归档 %s · 待复核 %d 人 · 片段 %d 条（溢出 %d）· /cs2review cases \"%s\"",
                    ReviewScreening.FILE, screening.flaggedPlayers().size(), screening.cases().size(),
                    screening.droppedCases(), match));
            for (var fp : screening.flaggedPlayers()) {
                deliver(source, "  筛查对象 " + fp.playerId() + " · 规则=" + String.join(",", fp.triggeredRules())
                        + " · 片段=" + fp.caseCount() + " · 举报=" + fp.reportCount() + " · 仅人工复核");
            }
        }
        if (timeline != null) {
            int anomalies = timeline.players().stream().mapToInt(ShootTimeline.PlayerSummary::recordedAnomalies).sum();
            deliver(source, String.format(Locale.ROOT,
                    "TaCZ 射击判定时间线 %s · 玩家 %d 人 · 异常 %d 条 · /cs2review timeline \"%s\"",
                    ShootTimeline.FILE, timeline.players().size(), anomalies, match));
        }
        if (report == null) return 1;
        if (!report.config().enabled()) deliver(source, "本场未启用隔墙跟踪采样。");
        else if (report.subjects().isEmpty()) deliver(source, "本场未触发隔墙跟踪阈值。");
        if (report.clientEvidenceFiles() != null) {
            for (var file : report.clientEvidenceFiles()) deliver(source, "  客户端反作弊记录与覆盖情况 " + file);
        }
        for (var subject : report.subjects()) {
            deliver(source, subject.playerId() + " (" + subject.uuid() + ")");
            for (var file : subject.auditFiles()) deliver(source, "  关联操作日志 " + file);
            for (var episode : subject.evidence()) {
                deliver(source, "  隔实墙跟踪 " + episode.targetId() + " · 服务端 tick "
                        + episode.startTick() + "–" + episode.endTick()
                        + String.format(Locale.ROOT, " · 朝向变化 %.1f° · 目标方位变化 %.1f°",
                                episode.viewTurnDegrees(), episode.bearingTurnDegrees()));
                showContext(source, report.auditStartGameTick(), "起点", episode.startContext());
                showContext(source, report.auditStartGameTick(), "终点", episode.endContext());
            }
        }
        return 1;
    }

    private static void showScreeningCases(CommandSourceStack source, Path directory, String match, String playerFilter) {
        var screening = ReviewScreening.read(directory);
        if (screening == null) {
            source.sendFailure(Component.literal("找不到场次 " + match + " 的筛查复核档案（" + ReviewScreening.FILE + "）。"));
            return;
        }
        deliver(source, match + " · 反作弊筛查与举报片段（manual_review_only · auto_punish=false）");
        int shown = 0;
        for (var item : screening.cases()) {
            if (playerFilter != null && !item.subjectId().equalsIgnoreCase(playerFilter)) continue;
            shown++;
            if (shown > 15) continue;
            var ctx = item.context();
            String corr = ctx == null || ctx.corroboratingCues().isEmpty() ? "无佐证线索"
                    : String.join("; ", ctx.corroboratingCues());
            String miss = ctx == null || ctx.missingContext().isEmpty() ? "无"
                    : String.join(", ", ctx.missingContext());
            deliver(source, String.format(Locale.ROOT,
                    "#%d [%s/%s] %s -> %s · 第 %d 回合 · 审计 tick %d–%d · 触发=%s",
                    item.caseId(), item.source(), item.rule(), item.subjectId(), item.targetId(),
                    item.round(), item.startAuditTick(), item.endAuditTick(), item.reason()));
            if (ctx != null) {
                deliver(source, String.format(Locale.ROOT,
                        "  可见性=%s · 枪声=%s · 脚步=%s · 队友视野=%s · RTT=%d/%dms · tick=%.1fms(均值%.1fms)",
                        ctx.visibilityState(), ctx.audibleGunshot(), ctx.audibleFootstep(), ctx.teammateVisibility(),
                        ctx.subjectRttMs(), ctx.targetRttMs(), ctx.tickDurationMs(), ctx.avgMsptMs()));
                deliver(source, "  佐证=" + corr + " · 缺失=" + miss
                        + " · 瞄准帧=" + (item.aimWindow() == null ? 0 : item.aimWindow().size())
                        + " · 射击时间线(" + item.shootTimelineSummary() + ")");
            }
        }
        if (shown == 0) deliver(source, "没有匹配条件的复核片段。");
        else if (shown > 15) deliver(source, "共 " + shown + " 条片段，仅显示前 15 条；完整内容见 " + ReviewScreening.FILE);
    }

    private static void showShootTimeline(CommandSourceStack source, Path directory, String match, String playerFilter) {
        var timeline = ShootTimeline.read(directory);
        if (timeline == null) {
            source.sendFailure(Component.literal("找不到场次 " + match + " 的 TaCZ 射击判定时间线（" + ShootTimeline.FILE + "）。"));
            return;
        }
        deliver(source, match + " · TaCZ 服务端射击判定时间线（#590）");
        int matchedPlayers = 0;
        for (var summary : timeline.players()) {
            if (playerFilter != null && !summary.playerId().equalsIgnoreCase(playerFilter)) continue;
            matchedPlayers++;
            deliver(source, String.format(Locale.ROOT,
                    "%s · 请求=%d 放行=%d 拒绝=%d 弹丸=%d 无弹=%d 命中=%d 未结算=%d 结算=%d 补偿命中=%d 超限回退=%d 高延迟=%d 抖动=%d 异常=%d(丢弃%d)",
                    summary.playerId(), summary.requestsReceived(), summary.validatedAccepted(),
                    summary.validatedRejected(), summary.projectilesSpawned(), summary.acceptedWithoutProjectile(),
                    summary.hitsObserved(), summary.hitsWithoutDamage(), summary.damagesSettled(),
                    summary.lagCompHits(), summary.lagCompCappedFallbacks(),
                    summary.highRttShots(), summary.tickSpikeShots(),
                    summary.recordedAnomalies(), summary.droppedAnomalies()));
            if (!summary.rejectionReasons().isEmpty()) {
                deliver(source, "  拒绝原因汇总: " + summary.rejectionReasons());
            }
            int limit = playerFilter != null ? 12 : 4;
            int count = 0;
            for (var anomaly : summary.anomalies()) {
                if (++count > limit) break;
                String lc = anomaly.lagCompStatus() == null || "none".equals(anomaly.lagCompStatus()) ? ""
                        : String.format(Locale.ROOT, " · 延迟补偿=%s(回滚tick=%d/实际tick=%d/-%dt)",
                        anomaly.lagCompStatus(), anomaly.lagCompRewoundTick(), anomaly.lagCompActualTick(),
                        anomaly.lagCompRewindTicks());
                deliver(source, String.format(Locale.ROOT,
                        "  [seq=%d %s] 第 %d 回合 tick %d · %s · 最后阶段=%s · req=%s val=%s(%s) proj=%s hit=%s dmg=%s · RTT=%dms tick=%.1fms%s",
                        anomaly.seq(), anomaly.anomalyKind(), anomaly.round(), anomaly.auditTick(), anomaly.weapon(),
                        anomaly.lastObservedStage(), anomaly.requestStage(), anomaly.validationStage(),
                        anomaly.rejectionReason(), anomaly.projectileStage(), anomaly.hitStage(),
                        anomaly.damageStage(), anomaly.rttMillis(), anomaly.tickDurationMs(), lc));
            }
        }
        if (matchedPlayers == 0) deliver(source, "没有匹配玩家的射击判定时间线记录。");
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
        deliver(source, String.format(Locale.ROOT,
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
