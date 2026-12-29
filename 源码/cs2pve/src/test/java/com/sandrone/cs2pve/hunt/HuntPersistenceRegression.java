package com.sandrone.cs2pve.hunt;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

/** Real file round trips, interrupted commits and retry in a fresh store. */
final class HuntPersistenceRegression {
    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    private static void blocked(HuntRecords.Store store) {
        try {
            store.flush();
            throw new AssertionError("overwrote unavailable records");
        } catch (IOException | RuntimeException expected) {}
    }

    private static void gateOrder() {
        var journal = new HuntGates.Journal();
        var pos = new net.minecraft.core.BlockPos(16, 70, 16);
        var chunk = new net.minecraft.world.level.ChunkPos(pos);
        // Two distinct generations, even when the original and temporary blocks are identical.
        var old = new HuntGates.Change(null, null);
        var next = new HuntGates.Change(null, null);
        journal.prepare(java.util.Map.of(pos, old), () -> {});
        journal.restored(pos);
        var write = new java.util.concurrent.CompletableFuture<Void>();
        journal.saving(chunk, write, Runnable::run);
        check(journal.pending.get(pos) == old, "deferred region write");
        write.completeExceptionally(new IOException("injected"));
        check(journal.pending.get(pos) == old, "failed region write");
        try {
            journal.prepare(java.util.Map.of(pos, next), () -> { throw new IllegalStateException("injected"); });
            throw new AssertionError("expected gate journal failure");
        } catch (IllegalStateException expected) {
            check(journal.pending.get(pos) == old, "failed gate prepare rollback");
        }
        var late = new java.util.concurrent.CompletableFuture<Void>();
        journal.saving(chunk, late, Runnable::run);
        journal.prepare(java.util.Map.of(pos, next), () -> {});
        journal.restored(pos);
        late.complete(null);
        check(journal.pending.get(pos) == next, "late write cannot retire reinstalled gate");
        journal.saving(chunk, java.util.concurrent.CompletableFuture.completedFuture(null), Runnable::run);
        check(journal.pending.isEmpty() && journal.compact, "successful region write authorizes compaction");
    }

    static void verify() throws Exception {
        gateOrder();
        var dir = Files.createTempDirectory("hunt-records-");
        try {
            var path = dir.resolve("hunt-records.json");
            var store = new HuntRecords.Store(path);
            var id = UUID.randomUUID();
            var result = new HuntRecords.Clear("metro_zero", "normal", "B", 860, 1550, "second");
            String initial = """
                    {"metro_zero:normal":{"mapId":"metro_zero","difficulty":"normal","rank":"S",
                    "bestScore":1620,"bestTimeSeconds":1491,"clears":53,"bestMvp":"first"}}
                    """.strip();
            var damaged = initial.substring(0, initial.length() - 1);
            Files.writeString(path, damaged);
            store.stage(id, result);
            blocked(store);
            check(Files.readString(path).equals(damaged), "keep original");
            var journal = Files.readString(store.pending);
            Files.writeString(path, initial);
            store = new HuntRecords.Store(path);
            store.flush();
            var row = store.rows().get(result.key());
            check(row.clears() == 54 && row.bestScore() == 1620 && row.bestMvp().equals("first")
                    && row.bestTimeSeconds() == 1491, "merge repaired record");
            check(new HuntRecords.Store(store.backup).rows().get(result.key()).clears() == 53, "healthy backup");
            // Simulate process death between committing the new stats and retiring the journal.
            Files.writeString(store.pending, journal);
            store = new HuntRecords.Store(path);
            store.flush();
            store.stage(id, result);
            store.flush();
            check(store.rows().get(result.key()).clears() == 54 && !Files.exists(store.pending), "once only");
            var good = Files.readString(path);
            Files.writeString(path, "null");
            store.stage(UUID.randomUUID(), result);
            blocked(store);
            store.stage(UUID.randomUUID(), result);
            blocked(store);
            check(Files.readString(path).equals("null"), "null data is not empty");
            Files.writeString(path, good);
            store.flush();
            check(store.rows().get(result.key()).clears() == 56, "two queued victories");
            var next = new HuntRecords.Store(dir.resolve("fresh.json"));
            Files.writeString(next.file, "{}");
            next.stage(UUID.randomUUID(), result);
            next.flush();
            check(next.rows().get(result.key()).clears() == 1, "new installation");
            Files.delete(next.backup);
            Files.createDirectory(next.backup);
            next.stage(UUID.randomUUID(), result);
            blocked(next);
            check(next.rows().get(result.key()).clears() == 1, "failed replacement preserves current records");
            Files.delete(next.backup);
            next.flush();
            check(next.rows().get(result.key()).clears() == 2, "write retry");
            System.out.println("HuntPersistenceRegression passed (53 -> 54, 1620, queue, backup, retry)");
        } finally {
            try (var files = Files.list(dir)) {
                for (Path f : files.toList()) Files.delete(f);
            }
            Files.delete(dir);
        }
    }
}
