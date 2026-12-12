package com.sandrone.cs2fairplay;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Server-side TaCZ shoot decision timeline per match and player (#590).
 * Tracks bounded counts for normal traffic and bounded context entries for anomalies
 * across: request_received -> validation(accepted/rejected+reason) -> projectile_spawned -> hit_observed -> damage_settled.
 * Does not modify TaCZ fire rate, damage, or lag-compensation behavior.
 */
final class ShootTimeline {
    static final String FILE = "shoot-timeline.json";
    private static final int SCHEMA = 1;
    private static final int MAX_ANOMALIES_PER_PLAYER = 64;
    private static final int MAX_RECENT_CONTEXT = 8;
    private static final int MAX_PENDING_SHOTS = 32;
    private static final int MAX_BULLET_MAP = 256;
    private static final int MAX_REASON_KEYS = 24;
    private static final int REQUEST_GRACE_TICKS = 2;
    private static final int PROJECTILE_GRACE_TICKS = 2;
    private static final int HIT_GRACE_TICKS = 3;
    private static final int HIGH_RTT_MILLIS = 120;
    private static final double TICK_SPIKE_MS = 50.0;
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().create();

    record ContextNote(int tick, int round, String stage, String detail) {}

    record AnomalyEntry(
            long seq,
            int round,
            int auditTick,
            String weapon,
            int rttMillis,
            double tickDurationMs,
            double avgMsptMs,
            String requestStage,
            String validationStage,
            String rejectionReason,
            String projectileStage,
            String hitStage,
            String damageStage,
            String lastObservedStage,
            String anomalyKind,
            double aimPeakTurnDegrees,
            String lagCompStatus,
            int lagCompActualTick,
            int lagCompRewoundTick,
            int lagCompRewindTicks,
            List<ContextNote> surroundingContext) {}

    record PlayerSummary(
            UUID uuid,
            String playerId,
            long requestsReceived,
            long validatedAccepted,
            long validatedRejected,
            Map<String, Long> rejectionReasons,
            long projectilesSpawned,
            long acceptedWithoutProjectile,
            long hitsObserved,
            long hitsWithoutDamage,
            long damagesSettled,
            long highRttShots,
            long tickSpikeShots,
            long aimTraceLinkedShots,
            long lagCompHits,
            long lagCompCappedFallbacks,
            int recordedAnomalies,
            int droppedAnomalies,
            List<AnomalyEntry> anomalies) {}

    record Report(
            int schema,
            String use,
            String match,
            int auditStartGameTick,
            int maxAnomaliesPerPlayer,
            List<PlayerSummary> players) {}

    private static final class PendingShot {
        final long seq;
        final int round;
        final int auditTick;
        final int createdGameTick;
        String weapon;
        final int rttMillis;
        final double tickDurationMs;
        final double avgMsptMs;
        boolean requestObserved;
        boolean validatedObserved;
        boolean accepted;
        String rejectionReason = "none";
        int projectilesSpawned;
        boolean hitObserved;
        String hitTarget = "none";
        boolean hitHeadshot;
        int hitGameTick = -1;
        boolean damageSettled;
        float settledDamage;
        double aimPeakTurnDegrees = -1.0;
        String lagCompStatus = "none";
        int lagCompActualTick = -1;
        int lagCompRewoundTick = -1;
        int lagCompRewindTicks;
        boolean finalized;

        PendingShot(long seq, int round, int auditTick, int createdGameTick, String weapon,
                    int rttMillis, double tickDurationMs, double avgMsptMs) {
            this.seq = seq;
            this.round = round;
            this.auditTick = auditTick;
            this.createdGameTick = createdGameTick;
            this.weapon = weapon == null || weapon.isEmpty() ? "unknown" : weapon;
            this.rttMillis = rttMillis;
            this.tickDurationMs = tickDurationMs;
            this.avgMsptMs = avgMsptMs;
        }

        String lastObservedStage() {
            if (damageSettled) return "damage_settled";
            if (hitObserved) return "hit_observed";
            if (projectilesSpawned > 0) return "projectile_spawned";
            if (validatedObserved) return accepted ? "validated_accepted" : "validated_rejected";
            if (requestObserved) return "request_received";
            return "unknown";
        }
    }

    private static final class PlayerState {
        final UUID uuid;
        String playerId;
        long nextSeq;
        long requestsReceived;
        long validatedAccepted;
        long validatedRejected;
        final Map<String, Long> rejectionReasons = new LinkedHashMap<>();
        long projectilesSpawned;
        long acceptedWithoutProjectile;
        long hitsObserved;
        long hitsWithoutDamage;
        long damagesSettled;
        long highRttShots;
        long tickSpikeShots;
        long aimTraceLinkedShots;
        long lagCompHits;
        long lagCompCappedFallbacks;
        int droppedAnomalies;
        final ArrayDeque<PendingShot> pending = new ArrayDeque<>();
        final ArrayDeque<ContextNote> recentContext = new ArrayDeque<>(MAX_RECENT_CONTEXT);
        final List<AnomalyEntry> anomalies = new ArrayList<>();

        PlayerState(UUID uuid, String playerId) {
            this.uuid = uuid;
            this.playerId = playerId;
        }

        void noteContext(int auditTick, int round, String stage, String detail) {
            if (recentContext.size() == MAX_RECENT_CONTEXT) recentContext.removeFirst();
            recentContext.addLast(new ContextNote(auditTick, round, stage, detail));
        }

        void countReason(String reason) {
            String key = (reason == null || reason.isBlank()) ? "unknown" : reason;
            if (!rejectionReasons.containsKey(key) && rejectionReasons.size() >= MAX_REASON_KEYS) {
                key = "other";
            }
            rejectionReasons.merge(key, 1L, Long::sum);
        }

        void recordAnomaly(PendingShot shot, String anomalyKind) {
            if (anomalies.size() >= MAX_ANOMALIES_PER_PLAYER) {
                droppedAnomalies++;
                return;
            }
            String reqStage = shot.requestObserved ? "observed" : "unknown";
            String valStage = !shot.validatedObserved ? "unknown" : (shot.accepted ? "accepted" : "rejected");
            String rejReason = shot.validatedObserved && !shot.accepted ? shot.rejectionReason : "none";
            String projStage = shot.projectilesSpawned > 0
                    ? "spawned(" + shot.projectilesSpawned + ")"
                    : (shot.accepted ? "none" : (shot.validatedObserved ? "not_applicable" : "unknown"));
            String hitStage = shot.hitObserved
                    ? "hit(" + shot.hitTarget + (shot.hitHeadshot ? ",hs" : "") + ")"
                    : (shot.projectilesSpawned > 0 ? "miss_or_unobserved" : "none");
            String dmgStage = shot.damageSettled
                    ? String.format(Locale.ROOT, "settled(%.2f)", shot.settledDamage)
                    : (shot.hitObserved ? "zero_or_blocked" : "none");
            anomalies.add(new AnomalyEntry(
                    shot.seq,
                    shot.round,
                    shot.auditTick,
                    shot.weapon,
                    shot.rttMillis,
                    round3(shot.tickDurationMs),
                    round3(shot.avgMsptMs),
                    reqStage,
                    valStage,
                    rejReason,
                    projStage,
                    hitStage,
                    dmgStage,
                    shot.lastObservedStage(),
                    anomalyKind,
                    shot.aimPeakTurnDegrees < 0 ? -1.0 : round2(shot.aimPeakTurnDegrees),
                    shot.lagCompStatus,
                    shot.lagCompActualTick,
                    shot.lagCompRewoundTick,
                    shot.lagCompRewindTicks,
                    List.copyOf(recentContext)));
        }
    }

    private record BulletRef(UUID shooter, PendingShot shot) {}

    private final Map<UUID, PlayerState> players = new LinkedHashMap<>();
    private final Map<Integer, BulletRef> bullets = new LinkedHashMap<>();
    private boolean written;

    private PlayerState state(UUID uuid, String playerId) {
        return players.compute(uuid, (id, existing) -> {
            if (existing == null) return new PlayerState(id, playerId);
            existing.playerId = playerId;
            return existing;
        });
    }

    void onShootRequest(UUID uuid, String playerId, int round, int auditTick, int gameTick,
                        String weapon, int rttMillis, double tickDurationMs, double avgMsptMs) {
        var st = state(uuid, playerId);
        st.requestsReceived++;
        var shot = new PendingShot(++st.nextSeq, round, auditTick, gameTick, weapon, rttMillis, tickDurationMs, avgMsptMs);
        shot.requestObserved = true;
        enqueuePending(st, shot);
        st.noteContext(auditTick, round, "request_received", shot.weapon);
    }

    void onShootValidation(UUID uuid, String playerId, int round, int auditTick, int gameTick,
                           String weapon, boolean accepted, String reason,
                           int rttMillis, double tickDurationMs, double avgMsptMs) {
        var st = state(uuid, playerId);
        PendingShot shot = findMatchingRequest(st, gameTick);
        if (shot == null) {
            shot = new PendingShot(++st.nextSeq, round, auditTick, gameTick, weapon, rttMillis, tickDurationMs, avgMsptMs);
            shot.requestObserved = false;
            enqueuePending(st, shot);
        } else if ("unknown".equals(shot.weapon) && weapon != null && !weapon.isEmpty()) {
            shot.weapon = weapon;
        }
        shot.validatedObserved = true;
        shot.accepted = accepted;
        if (accepted) {
            st.validatedAccepted++;
            if (shot.rttMillis >= HIGH_RTT_MILLIS) st.highRttShots++;
            if (shot.tickDurationMs >= TICK_SPIKE_MS) st.tickSpikeShots++;
            st.noteContext(auditTick, round, "validated_accepted", shot.weapon);
        } else {
            st.validatedRejected++;
            shot.rejectionReason = (reason == null || reason.isBlank()) ? "unknown" : reason;
            st.countReason(shot.rejectionReason);
            st.noteContext(auditTick, round, "validated_rejected", shot.rejectionReason);
            shot.finalized = true;
            st.recordAnomaly(shot, "request_rejected");
            st.pending.remove(shot);
        }
    }

    void onAcceptedShotLink(UUID uuid, String playerId, int round, int auditTick, int gameTick,
                            String weapon, double aimPeakTurnDegrees,
                            int rttMillis, double tickDurationMs, double avgMsptMs) {
        var st = state(uuid, playerId);
        PendingShot shot = findLatestAccepted(st, gameTick);
        if (shot == null) {
            shot = findMatchingRequest(st, gameTick);
            if (shot == null) {
                shot = new PendingShot(++st.nextSeq, round, auditTick, gameTick, weapon, rttMillis, tickDurationMs, avgMsptMs);
                enqueuePending(st, shot);
            }
            if (!shot.validatedObserved) {
                shot.validatedObserved = true;
                shot.accepted = true;
                st.validatedAccepted++;
                if (shot.rttMillis >= HIGH_RTT_MILLIS) st.highRttShots++;
                if (shot.tickDurationMs >= TICK_SPIKE_MS) st.tickSpikeShots++;
            }
        }
        if (weapon != null && !weapon.isEmpty()) shot.weapon = weapon;
        if (aimPeakTurnDegrees >= 0.0) {
            shot.aimPeakTurnDegrees = aimPeakTurnDegrees;
            st.aimTraceLinkedShots++;
        }
    }

    void onProjectileSpawned(UUID uuid, String playerId, int bulletEntityId, int round, int auditTick, int gameTick,
                             String weapon, int rttMillis, double tickDurationMs, double avgMsptMs) {
        var st = state(uuid, playerId);
        st.projectilesSpawned++;
        PendingShot shot = findLatestAccepted(st, gameTick);
        if (shot == null) {
            shot = findMatchingRequest(st, gameTick);
        }
        if (shot == null) {
            shot = new PendingShot(++st.nextSeq, round, auditTick, gameTick, weapon, rttMillis, tickDurationMs, avgMsptMs);
            enqueuePending(st, shot);
        }
        if (weapon != null && !weapon.isEmpty() && "unknown".equals(shot.weapon)) {
            shot.weapon = weapon;
        }
        shot.projectilesSpawned++;
        st.noteContext(auditTick, round, "projectile_spawned", "entity=" + bulletEntityId);
        if (bullets.size() >= MAX_BULLET_MAP) {
            Iterator<Integer> it = bullets.keySet().iterator();
            if (it.hasNext()) {
                it.next();
                it.remove();
            }
        }
        bullets.put(bulletEntityId, new BulletRef(uuid, shot));
    }

    void onHitObserved(UUID shooterUuid, String shooterId, String victimId, int bulletEntityId, boolean headshot,
                       int round, int auditTick, int gameTick, String weapon,
                       int rttMillis, double tickDurationMs, double avgMsptMs,
                       LagCompensation.RewindDecision lagComp) {
        var st = state(shooterUuid, shooterId);
        st.hitsObserved++;
        BulletRef ref = bullets.get(bulletEntityId);
        PendingShot shot = (ref != null && ref.shooter().equals(shooterUuid)) ? ref.shot() : null;
        if (shot == null) {
            shot = new PendingShot(++st.nextSeq, round, auditTick, gameTick, weapon, rttMillis, tickDurationMs, avgMsptMs);
            enqueuePending(st, shot);
            bullets.put(bulletEntityId, new BulletRef(shooterUuid, shot));
        }
        shot.hitObserved = true;
        shot.hitTarget = victimId;
        shot.hitHeadshot = headshot;
        shot.hitGameTick = gameTick;
        if (lagComp != null) {
            shot.lagCompStatus = lagComp.status();
            shot.lagCompActualTick = lagComp.actualTick();
            shot.lagCompRewoundTick = lagComp.rewoundTick();
            shot.lagCompRewindTicks = lagComp.rewindTicks();
            if ("rewound".equals(lagComp.status()) || "client_verified".equals(lagComp.status())) {
                st.lagCompHits++;
                st.noteContext(auditTick, round,
                        "client_verified".equals(lagComp.status()) ? "client_claim_hit" : "lag_comp_hit",
                        "rewind=" + lagComp.rewindTicks() + "t(" + lagComp.rewoundTick() + "<-" + lagComp.actualTick() + ")");
            } else if ("capped_fallback".equals(lagComp.status())) {
                st.lagCompCappedFallbacks++;
                st.noteContext(auditTick, round, "lag_comp_capped", "rtt=" + lagComp.rttMillis() + "ms");
            }
        }
        st.noteContext(auditTick, round, "hit_observed", victimId + (headshot ? "(hs)" : ""));
    }

    void onDamageSettled(UUID shooterUuid, String shooterId, String victimId, int bulletEntityId, float damage,
                         boolean headshot, int round, int auditTick, int gameTick, String weapon,
                         int rttMillis, double tickDurationMs, double avgMsptMs) {
        var st = state(shooterUuid, shooterId);
        st.damagesSettled++;
        BulletRef ref = bullets.get(bulletEntityId);
        PendingShot shot = (ref != null && ref.shooter().equals(shooterUuid)) ? ref.shot() : null;
        if (shot == null) {
            shot = new PendingShot(++st.nextSeq, round, auditTick, gameTick, weapon, rttMillis, tickDurationMs, avgMsptMs);
        }
        shot.hitObserved = true;
        shot.hitTarget = victimId;
        shot.hitHeadshot = headshot;
        shot.damageSettled = true;
        shot.settledDamage += damage;
        st.noteContext(auditTick, round, "damage_settled",
                victimId + ":" + String.format(Locale.ROOT, "%.1f", damage));
        if (!shot.finalized && (shot.rttMillis >= HIGH_RTT_MILLIS || shot.tickDurationMs >= TICK_SPIKE_MS
                || "rewound".equals(shot.lagCompStatus) || "client_verified".equals(shot.lagCompStatus)
                || "capped_fallback".equals(shot.lagCompStatus))) {
            String kind = "client_verified".equals(shot.lagCompStatus) ? "client_claim_hit"
                    : "rewound".equals(shot.lagCompStatus) ? "lag_comp_hit"
                    : "capped_fallback".equals(shot.lagCompStatus) ? "lag_comp_capped_hit"
                    : shot.tickDurationMs >= TICK_SPIKE_MS ? "tick_spike_hit" : "high_rtt_hit";
            st.recordAnomaly(shot, kind);
            shot.finalized = true;
        }
    }

    void tick(int gameTick) {
        for (PlayerState st : players.values()) {
            Iterator<PendingShot> it = st.pending.iterator();
            while (it.hasNext()) {
                PendingShot shot = it.next();
                int age = gameTick - shot.createdGameTick;
                if (shot.finalized) {
                    if (age > 40) it.remove();
                    continue;
                }
                if (shot.requestObserved && !shot.validatedObserved && age >= REQUEST_GRACE_TICKS) {
                    shot.finalized = true;
                    shot.rejectionReason = "unobserved_validation";
                    st.validatedRejected++;
                    st.countReason(shot.rejectionReason);
                    st.recordAnomaly(shot, "request_without_validation");
                    it.remove();
                    continue;
                }
                if (shot.validatedObserved && shot.accepted && shot.projectilesSpawned == 0 && age >= PROJECTILE_GRACE_TICKS) {
                    shot.finalized = true;
                    st.acceptedWithoutProjectile++;
                    st.recordAnomaly(shot, "accepted_without_projectile");
                    it.remove();
                    continue;
                }
                if (shot.hitObserved && !shot.damageSettled && shot.hitGameTick >= 0
                        && gameTick - shot.hitGameTick >= HIT_GRACE_TICKS) {
                    shot.finalized = true;
                    st.hitsWithoutDamage++;
                    st.recordAnomaly(shot, "hit_without_damage");
                    it.remove();
                    continue;
                }
                if (age >= 40) {
                    if (!shot.requestObserved && (shot.projectilesSpawned > 0 || shot.hitObserved)) {
                        st.recordAnomaly(shot, "orphan_stage_unknown");
                    } else if (shot.accepted && (shot.rttMillis >= HIGH_RTT_MILLIS || shot.tickDurationMs >= TICK_SPIKE_MS)) {
                        st.recordAnomaly(shot, shot.tickDurationMs >= TICK_SPIKE_MS ? "tick_spike_shot" : "high_rtt_shot");
                    }
                    shot.finalized = true;
                    it.remove();
                }
            }
        }
    }

    /** Compact summary of recent player shoot events for #591 manual review snippets. */
    String recentSummary(UUID uuid) {
        var st = players.get(uuid);
        if (st == null) return "unknown";
        return String.format(Locale.ROOT,
                "req=%d accepted=%d rejected=%d proj=%d no_proj=%d hits=%d no_dmg=%d dmg=%d",
                st.requestsReceived, st.validatedAccepted, st.validatedRejected,
                st.projectilesSpawned, st.acceptedWithoutProjectile,
                st.hitsObserved, st.hitsWithoutDamage, st.damagesSettled);
    }

    void write(Path directory, int auditStartGameTick) {
        if (written) return;
        written = true;
        List<PlayerSummary> summaries = new ArrayList<>(players.size());
        for (PlayerState st : players.values()) {
            summaries.add(new PlayerSummary(
                    st.uuid,
                    st.playerId,
                    st.requestsReceived,
                    st.validatedAccepted,
                    st.validatedRejected,
                    Map.copyOf(st.rejectionReasons),
                    st.projectilesSpawned,
                    st.acceptedWithoutProjectile,
                    st.hitsObserved,
                    st.hitsWithoutDamage,
                    st.damagesSettled,
                    st.highRttShots,
                    st.tickSpikeShots,
                    st.aimTraceLinkedShots,
                    st.lagCompHits,
                    st.lagCompCappedFallbacks,
                    st.anomalies.size(),
                    st.droppedAnomalies,
                    List.copyOf(st.anomalies)));
        }
        Report report = new Report(SCHEMA, "server_shoot_diagnostics",
                directory.getFileName().toString(), auditStartGameTick, MAX_ANOMALIES_PER_PLAYER, summaries);
        try {
            Files.writeString(directory.resolve(FILE), JSON.toJson(report) + "\n",
                    StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
        } catch (java.nio.file.FileAlreadyExistsException ignored) {
            // Keep first finalized timeline immutable for AuditIntegrity sealing.
        } catch (IOException error) {
            Cs2FairPlay.LOGGER.warn("Could not write CS2 shoot timeline {}", directory, error);
        }
    }

    static Report read(Path directory) {
        Path file = directory.resolve(FILE);
        if (!Files.isRegularFile(file)) return null;
        try {
            Report report = JSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), Report.class);
            return report != null && report.schema() == SCHEMA && report.players() != null ? report : null;
        } catch (IOException | RuntimeException error) {
            Cs2FairPlay.LOGGER.warn("Could not read CS2 shoot timeline {}", file, error);
            return null;
        }
    }

    private static void enqueuePending(PlayerState st, PendingShot shot) {
        while (st.pending.size() >= MAX_PENDING_SHOTS) {
            st.pending.removeFirst();
        }
        st.pending.addLast(shot);
    }

    private static PendingShot findMatchingRequest(PlayerState st, int gameTick) {
        Iterator<PendingShot> it = st.pending.descendingIterator();
        while (it.hasNext()) {
            PendingShot candidate = it.next();
            if (!candidate.finalized && candidate.requestObserved && !candidate.validatedObserved
                    && gameTick - candidate.createdGameTick <= REQUEST_GRACE_TICKS) {
                return candidate;
            }
        }
        return null;
    }

    private static PendingShot findLatestAccepted(PlayerState st, int gameTick) {
        Iterator<PendingShot> it = st.pending.descendingIterator();
        while (it.hasNext()) {
            PendingShot candidate = it.next();
            if (!candidate.finalized && candidate.validatedObserved && candidate.accepted
                    && gameTick - candidate.createdGameTick <= PROJECTILE_GRACE_TICKS) {
                return candidate;
            }
        }
        return null;
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    private static double round3(double v) {
        return Math.round(v * 1000.0) / 1000.0;
    }
}
