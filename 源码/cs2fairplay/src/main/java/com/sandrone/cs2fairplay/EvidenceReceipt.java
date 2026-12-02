package com.sandrone.cs2fairplay;

import java.util.UUID;

/** Server receipt of an untrusted client stream, kept separately from server-observed actions. */
final class EvidenceReceipt {
    static final int BATCH_TICKS = 10;
    static final int MAX_ROWS = 32;
    private static final int SILENCE_TICKS = 60;

    final UUID token = UUID.randomUUID();
    private final AuditJournal journal;
    private int nextSequence;
    private int lastBatch;
    private int windowStart;
    private int windowCount;
    private boolean silent;

    EvidenceReceipt(AuditJournal journal, int tick, int round, boolean channel) {
        this.journal = journal;
        lastBatch = windowStart = tick;
        journal.write(tick, round, "coverage", channel ? "joined" : "channel_unavailable");
    }

    void receive(AuditWire.EvidenceBatch batch, int tick, int round, String serverView) {
        if (!token.equals(batch.connection()) || batch.sequence() < nextSequence || batch.sequence() > Integer.MAX_VALUE - MAX_ROWS) return;
        if (tick - windowStart >= 20) {
            windowStart = tick;
            windowCount = 0;
        }
        if (++windowCount > 5) return;
        String[] rows = batch.entries().split("\\n", -1);
        if (rows.length > MAX_ROWS) return;
        for (String row : rows) {
            if (row.isEmpty() || row.length() > 180 || row.chars().anyMatch(c -> c < 32 || c > 126)) return;
        }
        check(tick, round);
        if (silent) {
            journal.write(tick, round, "coverage", "resumed");
            silent = false;
        }
        if (batch.sequence() > nextSequence) {
            journal.write(tick, round, "coverage", "sequence_gap " + nextSequence + "-" + (batch.sequence() - 1));
        }
        nextSequence = batch.sequence();
        for (String row : rows) journal.write(tick, round, "client_reported", nextSequence++ + " " + row);
        journal.write(tick, round, "server_view", serverView);
        lastBatch = tick;
    }

    void check(int tick, int round) {
        if (!silent && tick - lastBatch >= SILENCE_TICKS) {
            silent = true;
            journal.write(tick, round, "coverage", "missing_since " + lastBatch);
        }
    }

    void flush() {
        journal.flush();
    }

    void close(int tick, int round) {
        check(tick, round);
        journal.write(tick, round, "coverage", nextSequence == 0 ? "left_without_batches" : "left last_sequence " + (nextSequence - 1));
        journal.close();
    }
}
