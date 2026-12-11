package com.sandrone.cs2fairplay;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/**
 * Server-side anti-cheat screening and manual review case collector (#591).
 * Correlates per match/round/server-tick view traces, visibility/occlusion, fire/hit timelines,
 * RTT, tick duration, audible footsteps/gunshots, and teammate line-of-sight cues.
 * Strictly screening & manual_review_only: NEVER triggers automated punishments.
 */
final class ReviewScreening {
    static final String FILE = "screening-review.json";
    private static final int SCHEMA = 1;
    private static final int MAX_REPORTS_PER_MATCH = 16;
    private static final int AUDIBLE_GUNSHOT_TICKS = 40;
    private static final double AUDIBLE_GUNSHOT_RANGE = 64.0;
    private static final int AUDIBLE_FOOTSTEP_TICKS = 30;
    private static final double AUDIBLE_FOOTSTEP_RANGE = 16.0;
    private static final int HIGH_RTT_MILLIS = 120;
    private static final double TICK_SPIKE_MS = 50.0;
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().create();

    record ContextCues(
            String visibilityState,
            String audibleGunshot,
            String audibleFootstep,
            String teammateVisibility,
            int subjectRttMs,
            int targetRttMs,
            double tickDurationMs,
            double avgMsptMs,
            List<String> corroboratingCues,
            List<String> missingContext) {}

    record ReviewCase(
            int caseId,
            String source,
            String rule,
            String reason,
            UUID subjectUuid,
            String subjectId,
            String targetId,
            String reporterId,
            int round,
            int startAuditTick,
            int endAuditTick,
            String weapon,
            double peakTurnDegrees,
            ContextCues context,
            List<AimTrace.Frame> aimWindow,
            String shootTimelineSummary) {}

    record FlaggedPlayer(
            UUID uuid,
            String playerId,
            List<String> triggeredRules,
            int caseCount,
            int reportCount,
            String action) {}

    record Report(
            int schema,
            String use,
            boolean autoPunish,
            String match,
            int auditStartGameTick,
            MatchReview.Config config,
            List<FlaggedPlayer> flaggedPlayers,
            List<ReviewCase> cases,
            int droppedCases) {}

    private record SoundCue(int gameTick, Vec3 pos) {}

    private final Map<UUID, SoundCue> lastGunshots = new HashMap<>();
    private final Map<UUID, SoundCue> lastLoudSteps = new HashMap<>();
    private final Map<UUID, Integer> snapHitCounts = new HashMap<>();
    private final Map<UUID, List<ReviewCase>> pendingSnapCases = new HashMap<>();
    private final List<ReviewCase> cases = new ArrayList<>();
    private int nextCaseId;
    private int reportCount;
    private int droppedCases;
    private boolean written;

    void recordGunshot(ServerPlayer shooter, int gameTick) {
        lastGunshots.put(shooter.getUUID(), new SoundCue(gameTick, shooter.position()));
    }

    void sampleMovement(ServerPlayer player, int gameTick) {
        if (!player.isAlive() || player.isSpectator() || player.isCrouching()) return;
        if (player.onGround() && player.getDeltaMovement().horizontalDistanceSqr() > 0.008) {
            lastLoudSteps.put(player.getUUID(), new SoundCue(gameTick, player.position()));
        }
    }

    void recordOccludedEpisode(MinecraftServer server, ServerPlayer viewer, ServerPlayer target,
                               OccludedTracking.Episode episode, int auditStartTick, int round,
                               double tickDurationMs, double avgMsptMs,
                               List<AimTrace.Frame> aimWindow, String shootSummary, MatchReview.Config config) {
        ContextCues cues = buildCues(server, viewer, target, episode.endTick(), tickDurationMs, avgMsptMs,
                episode.endContext() == null ? "unknown" : episode.endContext().tracking(), false);
        String reason = String.format(Locale.ROOT,
                "隔实墙连续跟踪 %d tick（朝向 %.1f° / 目标方位 %.1f°）",
                episode.endTick() - episode.startTick(), episode.viewTurnDegrees(), episode.bearingTurnDegrees());
        addCase(config, new ReviewCase(
                ++nextCaseId,
                "auto_screening",
                "occluded_target_tracking",
                reason,
                viewer.getUUID(),
                viewer.getScoreboardName(),
                episode.targetId(),
                "system",
                round,
                Math.max(0, episode.startTick() - auditStartTick),
                Math.max(0, episode.endTick() - auditStartTick),
                "unknown",
                round2(episode.viewTurnDegrees()),
                cues,
                aimWindow,
                shootSummary));
    }

    void recordGunHit(MinecraftServer server, ServerPlayer shooter, ServerPlayer victim,
                      int auditTick, int gameTick, int round, String weapon, float damage,
                      boolean headshot, double peakTurnDegrees, List<AimTrace.Frame> aimWindow,
                      double tickDurationMs, double avgMsptMs, String shootSummary, MatchReview.Config config) {
        if (!config.enabled()) return;
        boolean wallOccluded = OccludedTracking.solidWallBetween(shooter, shooter.getEyePosition(), victim.getEyePosition(), true);
        boolean smokeOccluded = !wallOccluded && SmokeOcclusion.occluded(shooter.serverLevel(), shooter.getEyePosition(), victim.getEyePosition());
        String visibility = wallOccluded ? "solid_wall_occluded"
                : smokeOccluded ? "smoke_occluded"
                : (InputAuditServer.blockVisibility(shooter, victim) ? "filtered" : "clear_los");

        if (wallOccluded || smokeOccluded) {
            ContextCues cues = buildCues(server, shooter, victim, gameTick, tickDurationMs, avgMsptMs, visibility, false);
            String reason = (wallOccluded ? "实墙遮挡状态下命中目标" : "烟幕遮挡状态下命中目标")
                    + String.format(Locale.ROOT, "（武器=%s, 伤害=%.1f%s）", weapon, damage, headshot ? ", 爆头" : "");
            addCase(config, new ReviewCase(
                    ++nextCaseId,
                    "auto_screening",
                    "occluded_engagement_hit",
                    reason,
                    shooter.getUUID(),
                    shooter.getScoreboardName(),
                    victim.getScoreboardName(),
                    "system",
                    round,
                    Math.max(0, auditTick - 8),
                    auditTick,
                    weapon,
                    peakTurnDegrees < 0 ? -1.0 : round2(peakTurnDegrees),
                    cues,
                    aimWindow,
                    shootSummary));
        }

        if (peakTurnDegrees >= config.effectiveSnapTurnDegrees()) {
            ContextCues cues = buildCues(server, shooter, victim, gameTick, tickDurationMs, avgMsptMs, visibility, false);
            String reason = String.format(Locale.ROOT,
                    "开火命中前单 tick 转向峰值 %.1f°（阈值 %.1f°，武器=%s，伤害=%.1f%s）",
                    peakTurnDegrees, config.effectiveSnapTurnDegrees(), weapon, damage, headshot ? "，爆头" : "");
            ReviewCase candidate = new ReviewCase(
                    ++nextCaseId,
                    "auto_screening",
                    "high_turn_snap_hit",
                    reason,
                    shooter.getUUID(),
                    shooter.getScoreboardName(),
                    victim.getScoreboardName(),
                    "system",
                    round,
                    Math.max(0, auditTick - 8),
                    auditTick,
                    weapon,
                    round2(peakTurnDegrees),
                    cues,
                    aimWindow,
                    shootSummary);
            int count = snapHitCounts.merge(shooter.getUUID(), 1, Integer::sum);
            List<ReviewCase> bucket = pendingSnapCases.computeIfAbsent(shooter.getUUID(), ignored -> new ArrayList<>());
            bucket.add(candidate);
            // Require >= minSnapEvents to avoid flagging on a single normal flick/anomaly.
            if (count == config.effectiveMinSnapEvents()) {
                for (ReviewCase item : bucket) addCase(config, item);
                bucket.clear();
            } else if (count > config.effectiveMinSnapEvents()) {
                addCase(config, candidate);
                bucket.clear();
            }
        }
    }

    boolean recordManualReport(MinecraftServer server, ServerPlayer subject, String reporterId,
                               String note, int auditTick, int gameTick, int round,
                               double tickDurationMs, double avgMsptMs,
                               List<AimTrace.Frame> aimWindow, String shootSummary, MatchReview.Config config) {
        if (reportCount >= MAX_REPORTS_PER_MATCH) return false;
        reportCount++;
        ServerPlayer nearestEnemy = findNearestOpponent(server, subject);
        String targetName = nearestEnemy == null ? "unknown" : nearestEnemy.getScoreboardName();
        String vis = nearestEnemy == null ? "unknown"
                : (InputAuditServer.blockVisibility(subject, nearestEnemy) ? "filtered"
                : OccludedTracking.solidWallBetween(subject, subject.getEyePosition(), nearestEnemy.getEyePosition(), true) ? "solid_wall_occluded"
                : SmokeOcclusion.occluded(subject.serverLevel(), subject.getEyePosition(), nearestEnemy.getEyePosition()) ? "smoke_occluded"
                : "clear_los");
        ContextCues cues = buildCues(server, subject, nearestEnemy, gameTick, tickDurationMs, avgMsptMs, vis, true);
        String cleanNote = (note == null || note.isBlank()) ? "人工举报待复核" : note.strip();
        if (cleanNote.length() > 120) cleanNote = cleanNote.substring(0, 120);
        int window = config.effectiveContextWindowTicks();
        addCase(config, new ReviewCase(
                ++nextCaseId,
                "manual_report",
                "player_report",
                cleanNote,
                subject.getUUID(),
                subject.getScoreboardName(),
                targetName,
                reporterId,
                round,
                Math.max(0, auditTick - window),
                auditTick,
                "unknown",
                -1.0,
                cues,
                aimWindow,
                shootSummary));
        return true;
    }

    private ContextCues buildCues(MinecraftServer server, ServerPlayer subject, ServerPlayer target,
                                  int gameTick, double tickDurationMs, double avgMsptMs,
                                  String visibilityState, boolean reportContext) {
        List<String> corroborating = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        int subjectRtt = subject.connection == null ? -1 : subject.connection.latency();
        int targetRtt = target == null || target.connection == null ? -1 : target.connection.latency();

        if (subjectRtt < 0) missing.add("subject_rtt:unknown");
        if (target == null) missing.add("opponent_target:unknown");
        else if (targetRtt < 0) missing.add("target_rtt:unknown");

        if (subjectRtt >= HIGH_RTT_MILLIS || targetRtt >= HIGH_RTT_MILLIS || tickDurationMs >= TICK_SPIKE_MS) {
            corroborating.add(String.format(Locale.ROOT,
                    "network_or_tick_jitter(subject_rtt=%dms,target_rtt=%dms,tick=%.1fms)",
                    subjectRtt, targetRtt, tickDurationMs));
        }

        String gunshotCue = "unknown";
        String footstepCue = "unknown";
        String teammateVis = "unknown";

        if (target != null) {
            SoundCue gun = lastGunshots.get(target.getUUID());
            if (gun != null && gameTick - gun.gameTick() <= AUDIBLE_GUNSHOT_TICKS) {
                double dist = subject.position().distanceTo(gun.pos());
                if (dist <= AUDIBLE_GUNSHOT_RANGE) {
                    gunshotCue = String.format(Locale.ROOT, "enemy_gunshot(dt=%dt,dist=%.1fm)",
                            gameTick - gun.gameTick(), dist);
                    corroborating.add(gunshotCue);
                } else {
                    gunshotCue = "out_of_range";
                }
            } else {
                gunshotCue = "none";
            }

            SoundCue step = lastLoudSteps.get(target.getUUID());
            if (step != null && gameTick - step.gameTick() <= AUDIBLE_FOOTSTEP_TICKS) {
                double dist = subject.position().distanceTo(step.pos());
                if (dist <= AUDIBLE_FOOTSTEP_RANGE) {
                    footstepCue = String.format(Locale.ROOT, "server_movement_audible_est(dt=%dt,dist=%.1fm)",
                            gameTick - step.gameTick(), dist);
                    corroborating.add(footstepCue);
                } else {
                    footstepCue = "out_of_range";
                }
            } else {
                footstepCue = "none_observed";
            }
            missing.add("client_audio_playback:unknown");

            teammateVis = checkTeammateVisibility(server, subject, target);
            if (teammateVis.startsWith("teammate_los")) {
                corroborating.add(teammateVis);
            } else if ("unknown".equals(teammateVis)) {
                missing.add("teammate_visibility:unknown");
            }
        } else if (reportContext) {
            missing.add("audible_cues:unknown");
            missing.add("teammate_visibility:unknown");
        }

        return new ContextCues(
                visibilityState == null ? "unknown" : visibilityState,
                gunshotCue,
                footstepCue,
                teammateVis,
                subjectRtt,
                targetRtt,
                round3(tickDurationMs),
                round3(avgMsptMs),
                List.copyOf(corroborating),
                List.copyOf(missing));
    }

    private static String checkTeammateVisibility(MinecraftServer server, ServerPlayer subject, ServerPlayer target) {
        if (subject.getTeam() == null || subject.serverLevel() != target.serverLevel()) return "unknown";
        String teamName = subject.getTeam().getName();
        if (teamName.startsWith("cs2dm_s_")) return "no_teammate_los";
        for (ServerPlayer other : server.getPlayerList().getPlayers()) {
            if (other == subject || !other.isAlive() || other.isSpectator()
                    || other.serverLevel() != target.serverLevel()
                    || other.getTeam() == null || !teamName.equals(other.getTeam().getName())
                    || !InputAuditServer.auditParticipant(other)) {
                continue;
            }
            double dist = other.distanceTo(target);
            if (dist > 64.0) continue;
            if (!OccludedTracking.solidWallBetween(other, other.getEyePosition(), target.getEyePosition(), true)
                    && !SmokeOcclusion.occluded(other.serverLevel(), other.getEyePosition(), target.getEyePosition())) {
                return String.format(Locale.ROOT, "teammate_los(%s,dist=%.1fm)", other.getScoreboardName(), dist);
            }
        }
        return "no_teammate_los";
    }

    private static ServerPlayer findNearestOpponent(MinecraftServer server, ServerPlayer subject) {
        if (subject.getTeam() == null) return null;
        String team = subject.getTeam().getName();
        ServerPlayer nearest = null;
        double bestDist = Double.POSITIVE_INFINITY;
        for (ServerPlayer other : server.getPlayerList().getPlayers()) {
            if (other == subject || !other.isAlive() || other.isSpectator()
                    || other.serverLevel() != subject.serverLevel()
                    || !InputAuditServer.auditParticipant(other)
                    || other.getTeam() == null || team.equals(other.getTeam().getName())) {
                continue;
            }
            double d = subject.distanceToSqr(other);
            if (d < bestDist) {
                bestDist = d;
                nearest = other;
            }
        }
        return nearest;
    }

    private void addCase(MatchReview.Config config, ReviewCase reviewCase) {
        if (cases.size() >= config.effectiveMaxSnippets()) {
            droppedCases++;
            return;
        }
        cases.add(reviewCase);
    }

    void write(Path directory, int auditStartGameTick, MatchReview.Config config) {
        if (written) return;
        written = true;
        Map<UUID, List<ReviewCase>> byPlayer = new LinkedHashMap<>();
        for (ReviewCase c : cases) {
            byPlayer.computeIfAbsent(c.subjectUuid(), ignored -> new ArrayList<>()).add(c);
        }
        List<FlaggedPlayer> flagged = new ArrayList<>();
        for (var entry : byPlayer.entrySet()) {
            List<ReviewCase> list = entry.getValue();
            List<String> rules = list.stream().map(ReviewCase::rule).distinct().toList();
            int reports = (int) list.stream().filter(c -> "manual_report".equals(c.source())).count();
            int autoCount = list.size() - reports;
            // Require >= 2 auto cases OR >= 1 manual report before adding to flagged list (no single-anomaly auto-flag).
            if (reports > 0 || autoCount >= Math.max(1, config.minEpisodes())) {
                flagged.add(new FlaggedPlayer(
                        entry.getKey(),
                        list.getFirst().subjectId(),
                        rules,
                        list.size(),
                        reports,
                        "manual_review_only"));
            }
        }
        Report report = new Report(
                SCHEMA,
                "manual_review_only",
                false,
                directory.getFileName().toString(),
                auditStartGameTick,
                config,
                flagged,
                List.copyOf(cases),
                droppedCases);
        try {
            Files.writeString(directory.resolve(FILE), JSON.toJson(report) + "\n",
                    StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
        } catch (java.nio.file.FileAlreadyExistsException ignored) {
            // Preserve first sealed screening report.
        } catch (IOException error) {
            Cs2FairPlay.LOGGER.warn("Could not write CS2 screening review {}", directory, error);
        }
    }

    static Report read(Path directory) {
        Path file = directory.resolve(FILE);
        if (!Files.isRegularFile(file)) return null;
        try {
            Report report = JSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), Report.class);
            return report != null && report.schema() == SCHEMA && report.cases() != null ? report : null;
        } catch (IOException | RuntimeException error) {
            Cs2FairPlay.LOGGER.warn("Could not read CS2 screening review {}", file, error);
            return null;
        }
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    private static double round3(double v) {
        return Math.round(v * 1000.0) / 1000.0;
    }
}
