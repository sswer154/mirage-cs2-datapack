package com.sandrone.cs2fairplay;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import net.minecraft.client.Minecraft;
import net.neoforged.neoforge.network.PacketDistributor;

final class ClientEvidence {
    private static final int MAX_EVENTS = EvidenceReceipt.MAX_ROWS - 3;
    private static final long MAX_LOCAL_BYTES = 16L * 1024 * 1024;
    private final ArrayList<String> rows = new ArrayList<>(EvidenceReceipt.MAX_ROWS);
    private AuditJournal journal;
    private AuditWire.EvidenceSession session;
    private int sequence;
    private int lastSync;
    private int lastBatch;
    private int overflow;
    private OccludedTracking tracking;

    boolean active() { return session != null; }

    void sync(AuditWire.EvidenceSession next, Path file, int tick) {
        if (session == null || !next.connection().equals(session.connection())) {
            close();
            try {
                journal = new AuditJournal(file, MAX_LOCAL_BYTES);
                journal.write(next.tick(), next.round(), "session", "enter");
            } catch (IOException error) {
                Cs2FairPlay.LOGGER.warn("Could not open local CS2 evidence journal", error);
            }
            tracking = new OccludedTracking();
            lastBatch = tick;
        } else if (next.combat() != session.combat() || next.round() != session.round()) {
            tracking = new OccludedTracking();
        }
        session = next;
        lastSync = tick;
    }

    void end(AuditWire.EvidenceEnd end) {
        if (session != null && session.connection().equals(end.connection())) close();
    }

    void tick(Minecraft mc, int tick) {
        if (session == null || mc.player == null || mc.level == null || mc.getConnection() == null) return;
        if (tick - lastSync > 100) {
            close();
            return;
        }
        if (tick % OccludedTracking.INTERVAL == 0) {
            append(tick, "view", InputAuditServer.sample(mc.player));
            if (session.combat() && mc.player.isAlive() && !mc.player.isSpectator()) {
                var episode = tracking.sample(mc.player, mc.level.players(), tick, MatchReview.DEFAULTS);
                if (episode != null) {
                    record(tick, "occluded_tracking", episode.target() + "," + serverTick(episode.startTick()) + ","
                            + serverTick(episode.endTick()) + "," + episode.bearingTurnDegrees() + "," + episode.viewTurnDegrees());
                }
            }
        }
        if (tick - lastBatch < EvidenceReceipt.BATCH_TICKS) return;
        if (overflow > 0) append(tick, "client_overflow", Integer.toString(overflow));
        PacketDistributor.sendToServer(new AuditWire.EvidenceBatch(session.connection(), sequence, String.join("\n", rows)));
        sequence += rows.size();
        rows.clear();
        overflow = 0;
        lastBatch = tick;
        if (journal != null) journal.flush();
    }

    void record(int tick, String kind, String data) {
        if (session == null) return;
        if (rows.size() >= MAX_EVENTS) {
            overflow++;
            return;
        }
        append(tick, kind, data);
    }

    private int serverTick(int tick) {
        return session.tick() + tick - lastSync;
    }

    private void append(int tick, String kind, String data) {
        int stamped = serverTick(tick);
        rows.add(stamped + " " + session.round() + " " + kind + " " + data);
        if (journal != null) journal.write(stamped, session.round(), kind, data);
    }

    void close() {
        if (journal != null) journal.close();
        journal = null;
        session = null;
        rows.clear();
        overflow = 0;
        sequence = 0;
    }
}
