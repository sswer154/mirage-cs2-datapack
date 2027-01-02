package com.sandrone.cs2fairplay;

import com.mojang.logging.LogUtils;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** One closed match. Only the server thread changes admission and receipt state. Worker
 * completion, budget release and sealing never depend on another server tick. */
final class AuditArchive {
    // A stock client waits up to 80 ticks and sends 4 KiB every four ticks (2048 ticks at cap).
    static final int WINDOW = 20 * 60 * 6;
    static final int MAX_ATTEMPTS = 3;
    static final int MATCH_BYTES = 32 * 1024 * 1024;
    static final int GLOBAL_BYTES = 64 * 1024 * 1024;
    private static final int MAX_BUFFERS = 48;
    private static final Executor COMPARE = worker("cs2-audit-compare", MAX_BUFFERS);
    private static final Executor SEAL = worker("cs2-audit-seal", 16);
    private static int globalBytes;
    private static int buffers;

    private static Executor worker(String name, int capacity) {
        var pool = new ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS, new ArrayBlockingQueue<>(capacity),
                Thread.ofPlatform().name(name).daemon().factory());
        pool.allowCoreThreadTimeOut(true);
        return pool;
    }

    private static final class Receipt {
        final String player;
        boolean expected;
        int attempts, violations, offset, lastStart, lastPart, rateStart, rate;
        byte[] bytes;
        boolean complete;
        CompletableFuture<Boolean> saving;

        Receipt(String player, boolean expected) {
            this.player = player;
            this.expected = expected;
        }

        boolean exhausted() {
            return violations >= MAX_ATTEMPTS || (bytes == null && attempts >= MAX_ATTEMPTS);
        }
    }

    final UUID id;
    final String name;
    private final Path path;
    private final Path anchors;
    private final boolean reserved;
    private final int start;
    private final Map<UUID, Receipt> receipts = new HashMap<>();
    private int localBytes;
    private final CompletableFuture<Void> ready = new CompletableFuture<>();
    private boolean draining;
    private CompletableFuture<Void> finalization;

    AuditArchive(UUID id, Path path, Path anchors, boolean reserved, int tick) {
        this.id = id;
        this.name = path.getFileName().toString();
        this.path = path;
        this.anchors = anchors;
        this.reserved = reserved;
        this.start = tick;
    }

    void expect(UUID id, String player, boolean online) {
        receipts.put(id, new Receipt(player, online));
    }

    boolean completed(UUID id) {
        var receipt = receipts.get(id);
        // advance() publishes completed saves on the server thread, including after cutoff.
        // A login between worker completion and that tick must not trigger a duplicate reply.
        return receipt != null && receipt.complete;
    }

    void sendReceipt(BiConsumer<UUID, String> finish, Consumer<UUID> ack) {
        // Logout and the client's request timeout both clear its local authorization.
        // Always renew it in order, on the current connection, immediately before Ack.
        finish.accept(id, name);
        ack.accept(id);
    }

    boolean closing() { return finalization != null; }

    boolean pendingReceipts() {
        // A done future is still pending until advance() has consumed its result.
        return receipts.values().stream().anyMatch(receipt -> receipt.saving != null);
    }

    void online(UUID id) { receipts.get(id).expected = true; }

    boolean mayResume(UUID id, int tick) {
        var receipt = receipts.get(id);
        return finalization == null && tick - start < WINDOW && receipt != null && !receipt.complete
                && !receipt.exhausted() && receipt.saving == null;
    }

    // Count an allocation until the comparison task has actually stopped using the byte array.
    private boolean acquire(int size) {
        synchronized (AuditArchive.class) {
            if (localBytes + size > MATCH_BYTES || globalBytes + size > GLOBAL_BYTES || buffers >= MAX_BUFFERS)
                return false;
            localBytes += size;
            globalBytes += size;
            buffers++;
            return true;
        }
    }

    private void release(int size) {
        synchronized (AuditArchive.class) {
            localBytes -= size;
            globalBytes -= size;
            buffers--;
        }
    }

    static synchronized int bufferedBytes() { return globalBytes; }

    private void discard(Receipt receipt) {
        if (receipt.bytes != null) release(receipt.bytes.length);
        receipt.bytes = null;
        receipt.offset = 0;
    }

    void disconnected(UUID id) {
        var receipt = receipts.get(id);
        if (receipt != null) discard(receipt);
    }

    private void invalid(Receipt receipt) {
        if (++receipt.violations >= MAX_ATTEMPTS) discard(receipt);
    }

    void accept(UUID player, int offset, int total, byte[] part, int tick) {
        if (!mayResume(player, tick)) return;
        var receipt = receipts.get(player);
        if (tick - receipt.rateStart >= 20) {
            receipt.rateStart = tick;
            receipt.rate = 0;
        }
        if (++receipt.rate > 20 || total <= 0 || total > AuditWire.MAX_FILE || offset < 0
                || part.length == 0 || part.length > AuditWire.CHUNK || part.length > total - offset) {
            invalid(receipt);
            return;
        }
        if (offset == 0) {
            if (receipt.attempts >= MAX_ATTEMPTS || receipt.attempts > 0 && tick - receipt.lastStart < 20) {
                invalid(receipt);
                return;
            }
            discard(receipt);
            receipt.attempts++;
            receipt.lastStart = tick;
            if (!acquire(total)) return;
            try {
                receipt.bytes = new byte[total];
            } catch (Throwable failure) {
                release(total);
                throw failure;
            }
        }
        if (receipt.bytes == null || receipt.bytes.length != total || receipt.offset != offset) {
            invalid(receipt);
            return;
        }
        System.arraycopy(part, 0, receipt.bytes, offset, part.length);
        receipt.lastPart = tick;
        receipt.offset += part.length;
        if (receipt.offset != total) return;
        byte[] bytes = receipt.bytes;
        receipt.bytes = null;
        receipt.offset = 0;
        receipt.saving = ready.thenApplyAsync(ignored -> AuditCompare.save(path, player, receipt.player, bytes), COMPARE)
                .handle((ok, error) -> {
                    release(total);
                    if (error != null) LogUtils.getLogger().warn("CS2 audit comparison failed for {}", player, error);
                    return Boolean.TRUE.equals(ok);
                });
    }

    // First tick after settlement. The review producer may still enqueue its final report
    // immediately after finish() returns (notably in deathmatch).
    private void drain() {
        if (draining) return;
        draining = true;
        AuditJournal.drainMatch(path).whenComplete((unused, error) -> {
            if (error == null) ready.complete(null);
            else ready.completeExceptionally(error);
        });
    }

    boolean advance(int tick, Consumer<UUID> acknowledge) {
        drain();
        boolean expected = false;
        boolean received = true;
        for (var entry : receipts.entrySet()) {
            var receipt = entry.getValue();
            if (receipt.saving != null && receipt.saving.isDone()) {
                receipt.complete = receipt.saving.getNow(false);
                receipt.saving = null;
                if (receipt.complete) acknowledge.accept(entry.getKey());
            }
            if (receipt.bytes != null && tick - receipt.lastPart >= 300) discard(receipt);
            if (receipt.expected) {
                expected = true;
                if (!receipt.complete) received = false;
            }
        }
        return closing() || receipts.isEmpty() || tick - start >= WINDOW || ready.isCompletedExceptionally()
                || expected && received || !expected && receipts.values().stream().allMatch(r -> r.complete);
    }

    CompletableFuture<Void> finish() {
        if (finalization != null) return finalization;
        drain();
        var writes = new ArrayList<CompletableFuture<?>>();
        writes.add(ready);
        for (var receipt : receipts.values()) {
            discard(receipt);
            if (receipt.saving != null) writes.add(receipt.saving);
        }
        var done = CompletableFuture.allOf(writes.toArray(CompletableFuture[]::new));
        finalization = !reserved ? done : done.thenRunAsync(() -> {
            try {
                AuditIntegrity.seal(anchors, path);
            } catch (Exception error) {
                throw new CompletionException(error);
            }
        }, SEAL);
        return finalization;
    }

    static boolean awaitShutdown(java.util.Collection<CompletableFuture<Void>> tasks, long timeoutMs) {
        try {
            CompletableFuture.allOf(tasks.toArray(CompletableFuture[]::new)).get(timeoutMs, TimeUnit.MILLISECONDS);
            return true;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            LogUtils.getLogger().warn("Interrupted while closing CS2 evidence");
        } catch (java.util.concurrent.TimeoutException timeout) {
            LogUtils.getLogger().warn("CS2 audit shutdown deadline reached, unfinished archives stay pending");
        } catch (java.util.concurrent.ExecutionException failure) {
            LogUtils.getLogger().warn("Failed to finalize CS2 evidence", failure);
        }
        return false;
    }
}
